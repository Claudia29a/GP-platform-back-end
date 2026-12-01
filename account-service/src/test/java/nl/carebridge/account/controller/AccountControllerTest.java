package nl.carebridge.account.controller;

import static nl.carebridge.account.TestAccounts.account;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.account.dto.LoginRequest;
import nl.carebridge.account.service.AccountService;
import nl.carebridge.account.service.EmailChangeService;
import nl.carebridge.account.service.PasswordResetService;
import nl.carebridge.account.service.SigningKey;
import nl.carebridge.account.service.MailDomainChecker;
import nl.carebridge.account.service.OwnTokens;
import nl.carebridge.account.service.SignUpLimiter;
import nl.carebridge.account.service.TokenService;
import nl.carebridge.account.service.TooManyRequestsException;
import nl.carebridge.account.service.VerificationService;

@WebMvcTest({AccountController.class, JwksController.class})
@Tag("api")
class AccountControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private AccountService accountService;

	@MockitoBean
	private TokenService tokenService;

	@MockitoBean
	private SigningKey signingKey;

	@MockitoBean
	private VerificationService verificationService;

	@MockitoBean
	private SignUpLimiter signUpLimiter;

	@MockitoBean
	private OwnTokens ownTokens;

	@MockitoBean
	private MailDomainChecker mailDomainChecker;

	@MockitoBean
	private EmailChangeService emailChangeService;

	@MockitoBean
	private PasswordResetService passwordResetService;

	@Test
	void signUpReturnsTheAccountWithoutPasswordData() throws Exception {
		when(accountService.register(any())).thenReturn(account("anna@example.com", "$2a$10$hash"));

		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna de Vries\", \"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value("anna@example.com"))
				.andExpect(jsonPath("$.name").value("Anna de Vries"))
				.andExpect(jsonPath("$.passwordHash").doesNotExist())
				.andExpect(jsonPath("$.password").doesNotExist());
	}

	@Test
	void signUpWithAWeakPasswordIsRejectedBeforeAnythingIsStored() throws Exception {
		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna\", \"email\": \"anna@example.com\", \"password\": \"secret\"}"))
				.andExpect(status().isBadRequest());

		verify(accountService, never()).register(any());
	}

	@Test
	void signInReturnsABearerToken() throws Exception {
		when(accountService.authenticate(new LoginRequest("anna@example.com", "Secret12")))
				.thenReturn(account("anna@example.com", "$2a$10$hash"));
		when(tokenService.issue(any())).thenReturn("signed.jwt.token");
		when(tokenService.lifetimeSeconds()).thenReturn(3600L);

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("signed.jwt.token"))
				.andExpect(jsonPath("$.tokenType").value("Bearer"))
				.andExpect(jsonPath("$.expiresIn").value(3600));
	}

	@Test
	void wrongPasswordIsUnauthorized() throws Exception {
		when(accountService.authenticate(any()))
				.thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email or password is incorrect"));

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"password\": \"Wrong123\"}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void publishesThePublicKeys() throws Exception {
		when(signingKey.publicKeys()).thenReturn(new SigningKey(
				new nl.carebridge.account.config.TokenProperties("iss", "aud", java.time.Duration.ofHours(1), "")).publicKeys());

		mockMvc.perform(get("/.well-known/jwks.json"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.keys[0].kty").value("RSA"))
				.andExpect(jsonPath("$.keys[0].d").doesNotExist());
	}

	@Test
	void signUpChecksTheLimitForTheVisitorThenSendsACode() throws Exception {
		var created = account("anna@example.com", "$2a$10$hash");
		when(accountService.register(any())).thenReturn(created);

		mockMvc.perform(post("/accounts").header("X-Forwarded-For", "81.204.10.20, 172.18.0.5")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna\", \"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isCreated());

		var order = inOrder(signUpLimiter, accountService, verificationService);
		order.verify(signUpLimiter).check(Optional.of("81.204.10.20"));
		order.verify(accountService).register(any());
		order.verify(signUpLimiter).record(Optional.of("81.204.10.20"));
		order.verify(verificationService).sendNewCode(created);
	}

	@Test
	void tooManySignUpsAreRefusedWithTheWaitingTime() throws Exception {
		org.mockito.Mockito.doThrow(new TooManyRequestsException("Too many accounts", Duration.ofMinutes(15)))
				.when(signUpLimiter).check(any());

		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna\", \"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().string("Retry-After", "900"));
		verify(accountService, never()).register(any());
	}

	@Test
	void theRightCodeReturnsANewTokenThatSaysTheEmailIsVerified() throws Exception {
		var verified = account("anna@example.com", "$2a$10$hash");
		verified.setEmailVerified(true);
		when(verificationService.verify("anna@example.com", "482913")).thenReturn(verified);
		when(tokenService.issue(verified)).thenReturn("verified.jwt.token");
		when(tokenService.lifetimeSeconds()).thenReturn(3600L);

		mockMvc.perform(post("/accounts/verify").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"code\": \"482913\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("verified.jwt.token"));
	}

	@Test
	void aCodeMustBeSixDigits() throws Exception {
		mockMvc.perform(post("/accounts/verify").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"code\": \"48a9\"}"))
				.andExpect(status().isBadRequest());
		verify(verificationService, never()).verify(any(), any());
	}

	@Test
	void askingForANewCodeIsAccepted() throws Exception {
		mockMvc.perform(post("/accounts/verify/resend").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\"}"))
				.andExpect(status().isAccepted());
		verify(verificationService).resend("anna@example.com");
	}

	@Test
	void signingInToAnUnverifiedAccountSendsACodeWhenNeeded() throws Exception {
		var unverified = account("anna@example.com", "$2a$10$hash");
		when(accountService.authenticate(any())).thenReturn(unverified);
		when(tokenService.issue(any())).thenReturn("signed.jwt.token");

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk());
		verify(verificationService).sendIfNoValidCode(eq(unverified));
	}

	@Test
	void signingInToAVerifiedAccountSendsNothing() throws Exception {
		var verified = account("anna@example.com", "$2a$10$hash");
		verified.setEmailVerified(true);
		when(accountService.authenticate(any())).thenReturn(verified);
		when(tokenService.issue(any())).thenReturn("signed.jwt.token");

		mockMvc.perform(post("/login").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"password\": \"Secret12\"}"))
				.andExpect(status().isOk());
		verify(verificationService, never()).sendIfNoValidCode(any());
	}

	@Test
	void anAccountReadsItsOwnDataWithItsOwnToken() throws Exception {
		var anna = account("anna@example.com", "$2a$10$hash");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(anna.getId());
		when(accountService.find(anna.getId())).thenReturn(anna);

		mockMvc.perform(get("/accounts/me").header("Authorization", "Bearer own.token"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value("anna@example.com"))
				.andExpect(jsonPath("$.emailVerified").value(false))
				.andExpect(jsonPath("$.createdAt").exists())
				.andExpect(jsonPath("$.passwordHash").doesNotExist());
	}

	@Test
	void anAccountDeletesItselfWithItsOwnToken() throws Exception {
		var anna = account("anna@example.com", "$2a$10$hash");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(anna.getId());

		mockMvc.perform(delete("/accounts/me").header("Authorization", "Bearer own.token"))
				.andExpect(status().isNoContent());
		verify(accountService).delete(anna.getId());
	}

	@Test
	void withoutAValidTokenNothingIsReadOrDeleted() throws Exception {
		when(ownTokens.accountId(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in again"));

		mockMvc.perform(get("/accounts/me")).andExpect(status().isUnauthorized());
		mockMvc.perform(delete("/accounts/me").header("Authorization", "Bearer forged")).andExpect(status().isUnauthorized());
		verify(accountService, never()).delete(any());
	}

	@Test
	void anAddressThatCannotReceiveEmailIsRefusedBeforeAnythingIsStored() throws Exception {
		org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.valueOf(422), "No email can be delivered to this address"))
				.when(mailDomainChecker).requireMailDomain("anna@gmial.con");

		mockMvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna\", \"email\": \"anna@gmial.con\", \"password\": \"Secret12\"}"))
				.andExpect(status().is(422));
		verify(accountService, never()).register(any());
		verify(verificationService, never()).sendNewCode(any());
	}

	@Test
	void anAccountCorrectsItsNameAndGetsATokenWithTheNewName() throws Exception {
		var renamed = account("anna@example.com", "$2a$10$hash");
		renamed.setName("Anna Jansen");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(renamed.getId());
		when(accountService.rename(renamed.getId(), "Anna Jansen")).thenReturn(renamed);
		when(tokenService.issue(renamed)).thenReturn("renamed.jwt.token");

		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/accounts/me")
						.header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \"Anna Jansen\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("renamed.jwt.token"));
	}

	@Test
	void anEmptyNameIsRefused() throws Exception {
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/accounts/me")
						.header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"name\": \" \"}"))
				.andExpect(status().isBadRequest());
		verify(accountService, never()).rename(any(), any());
	}

	/** User story nr 11 AC1 TAC1: asking to change the address, with the user's own token and current password. */
	@Test
	void aSignedInUserAsksForACodeForTheirNewAddress() throws Exception {
		var anna = account("anna@example.com", "$2a$10$hash");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(anna.getId());

		mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna.new@example.org\", \"password\": \"Secret12\"}"))
				.andExpect(status().isAccepted());

		verify(emailChangeService).request(anna.getId(), "anna.new@example.org", "Secret12");
	}

	/** User story nr 11 AC4: an empty or malformed address or a missing password is refused before anything happens. */
	@Test
	void anInvalidChangeRequestIsRefused() throws Exception {
		when(ownTokens.accountId("Bearer own.token")).thenReturn(account("anna@example.com", "$2a$10$hash").getId());

		for (String body : new String[] {"{\"email\": \"not-an-address\", \"password\": \"Secret12\"}", "{\"email\": \"a@example.org\"}", "{}"}) {
			mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest());
		}
		verify(emailChangeService, never()).request(any(), any(), any());
	}

	/** User story nr 11 AC4: the service's answers keep their status, so the screen can explain them. */
	@Test
	void aWrongPasswordOrATakenAddressKeepsItsStatus() throws Exception {
		var anna = account("anna@example.com", "$2a$10$hash");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(anna.getId());
		org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(emailChangeService).request(anna.getId(), "a@example.org", "Wrong123");
		org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(emailChangeService).request(anna.getId(), "bram@example.org", "Secret12");

		mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"a@example.org\", \"password\": \"Wrong123\"}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"bram@example.org\", \"password\": \"Secret12\"}"))
				.andExpect(status().isConflict());
	}

	/** User story nr 11 AC2 TAC1: the right code returns a new token with the new address. */
	@Test
	void theRightCodeReturnsATokenWithTheNewAddress() throws Exception {
		var changed = account("anna.new@example.org", "$2a$10$hash");
		when(ownTokens.accountId("Bearer own.token")).thenReturn(changed.getId());
		when(emailChangeService.confirm(changed.getId(), "123456")).thenReturn(changed);
		when(tokenService.issue(changed)).thenReturn("changed.jwt.token");

		mockMvc.perform(post("/accounts/me/email/confirm").header("Authorization", "Bearer own.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"code\": \"123456\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("changed.jwt.token"));
	}

	/** User story nr 11: without the user's own token nothing can be changed. */
	@Test
	void withoutAValidTokenTheAddressCannotBeChanged() throws Exception {
		when(ownTokens.accountId(any())).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in again"));

		mockMvc.perform(post("/accounts/me/email").header("Authorization", "Bearer google.token").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"a@example.org\", \"password\": \"Secret12\"}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/accounts/me/email/confirm").contentType(MediaType.APPLICATION_JSON).content("{\"code\": \"123456\"}"))
				.andExpect(status().isUnauthorized());
		verify(emailChangeService, never()).request(any(), any(), any());
		verify(emailChangeService, never()).confirm(any(), any());
	}

	/** User story nr 12 AC2 AC7 TAC1: the same answer for every address, so nobody learns which ones have an account. */
	@Test
	void forgottenPasswordAlwaysGetsTheSameAnswer() throws Exception {
		for (String email : new String[] {"anna@example.com", "nobody@example.com"}) {
			mockMvc.perform(post("/accounts/password/forgot").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\"}"))
					.andExpect(status().isAccepted())
					.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
		}
		verify(passwordResetService).forgot("anna@example.com");
		verify(passwordResetService).forgot("nobody@example.com");
	}

	/** User story nr 12 AC3 TAC2: the right code and a strong password return a sign-in token. */
	@Test
	void theRightCodeAndAStrongPasswordSignTheUserIn() throws Exception {
		var anna = account("anna@example.com", "$2a$10$hash");
		when(passwordResetService.reset("anna@example.com", "123456", "NewSecret2")).thenReturn(anna);
		when(tokenService.issue(anna)).thenReturn("reset.jwt.token");

		mockMvc.perform(post("/accounts/password/reset").contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"anna@example.com\", \"code\": \"123456\", \"password\": \"NewSecret2\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.token").value("reset.jwt.token"));
	}

	/** User story nr 12 AC4 TAC2: a weak password or a malformed code is refused before the code is even checked. */
	@Test
	void aWeakPasswordOrAMalformedCodeIsRefused() throws Exception {
		for (String body : new String[] {
				"{\"email\": \"anna@example.com\", \"code\": \"123456\", \"password\": \"weak\"}",
				"{\"email\": \"anna@example.com\", \"code\": \"123456\", \"password\": \"nocapital1\"}",
				"{\"email\": \"anna@example.com\", \"code\": \"12ab\", \"password\": \"NewSecret2\"}",
				"{\"code\": \"123456\", \"password\": \"NewSecret2\"}"}) {
			mockMvc.perform(post("/accounts/password/reset").contentType(MediaType.APPLICATION_JSON).content(body))
					.andExpect(status().isBadRequest());
		}
		verify(passwordResetService, never()).reset(any(), any(), any());
	}
}

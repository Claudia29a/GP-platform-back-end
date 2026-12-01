package nl.carebridge.account.controller;

import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import nl.carebridge.account.dto.AccountDataResponse;
import nl.carebridge.account.dto.AccountResponse;
import nl.carebridge.account.dto.ChangeEmailRequest;
import nl.carebridge.account.dto.ConfirmEmailChangeRequest;
import nl.carebridge.account.dto.ForgotPasswordRequest;
import nl.carebridge.account.dto.ResetPasswordRequest;
import nl.carebridge.account.dto.LoginRequest;
import nl.carebridge.account.dto.RegisterRequest;
import nl.carebridge.account.dto.RenameRequest;
import nl.carebridge.account.dto.ResendRequest;
import nl.carebridge.account.dto.TokenResponse;
import nl.carebridge.account.dto.VerifyRequest;
import nl.carebridge.account.model.Account;
import nl.carebridge.account.service.AccountService;
import nl.carebridge.account.service.ClientAddress;
import nl.carebridge.account.service.EmailChangeService;
import nl.carebridge.account.service.MailDomainChecker;
import nl.carebridge.account.service.OwnTokens;
import nl.carebridge.account.service.PasswordResetService;
import nl.carebridge.account.service.SignUpLimiter;
import nl.carebridge.account.service.TokenService;
import nl.carebridge.account.service.VerificationService;

@RestController
public class AccountController {

	private final AccountService accountService;
	private final TokenService tokenService;
	private final VerificationService verificationService;
	private final SignUpLimiter signUpLimiter;
	private final OwnTokens ownTokens;
	private final MailDomainChecker mailDomainChecker;
	private final EmailChangeService emailChangeService;
	private final PasswordResetService passwordResetService;

	public AccountController(AccountService accountService, TokenService tokenService, VerificationService verificationService,
			SignUpLimiter signUpLimiter, OwnTokens ownTokens, MailDomainChecker mailDomainChecker, EmailChangeService emailChangeService,
			PasswordResetService passwordResetService) {
		this.accountService = accountService;
		this.tokenService = tokenService;
		this.verificationService = verificationService;
		this.signUpLimiter = signUpLimiter;
		this.ownTokens = ownTokens;
		this.mailDomainChecker = mailDomainChecker;
		this.emailChangeService = emailChangeService;
		this.passwordResetService = passwordResetService;
	}

	/** Sign up with name, email and password; a code to confirm the address is emailed straight away. */
	@PostMapping("/accounts")
	@ResponseStatus(HttpStatus.CREATED)
	public AccountResponse register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
		Optional<String> visitor = ClientAddress.of(http.getHeader("X-Forwarded-For"), http.getRemoteAddr());
		signUpLimiter.check(visitor);
		mailDomainChecker.requireMailDomain(request.email());
		Account account = accountService.register(request);
		signUpLimiter.record(visitor);
		verificationService.sendNewCode(account);
		return AccountResponse.from(account);
	}

	/**
	 * Sign in: a correct password returns a signed token for the other services. An unverified account can
	 * sign in, but gets a code by email if it has no valid one, and its token says the address is unverified.
	 */
	@PostMapping("/login")
	public TokenResponse login(@Valid @RequestBody LoginRequest request) {
		Account account = accountService.authenticate(request);
		if (!account.isEmailVerified()) {
			verificationService.sendIfNoValidCode(account);
		}
		return token(account);
	}

	/** The right code verifies the address and returns a new token that says so. */
	@PostMapping("/accounts/verify")
	public TokenResponse verify(@Valid @RequestBody VerifyRequest request) {
		return token(verificationService.verify(request.email(), request.code()));
	}

	/** "Send a new code". The answer is the same for an unknown address, so nothing is revealed. */
	@PostMapping("/accounts/verify/resend")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void resend(@Valid @RequestBody ResendRequest request) {
		verificationService.resend(request.email());
	}

	/** "My data": the signed-in user's own account, found from their own token. */
	@GetMapping("/accounts/me")
	public AccountDataResponse me(@RequestHeader(name = "Authorization", required = false) String authorization) {
		return AccountDataResponse.from(accountService.find(ownTokens.accountId(authorization)));
	}

	/** "Correct my name": returns a new token with the new name, so the other services see it straight away. */
	@PutMapping("/accounts/me")
	public TokenResponse rename(@RequestHeader(name = "Authorization", required = false) String authorization,
			@Valid @RequestBody RenameRequest request) {
		return token(accountService.rename(ownTokens.accountId(authorization), request.name()));
	}

	/** "Delete my account": only with the user's own token. */
	@DeleteMapping("/accounts/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@RequestHeader(name = "Authorization", required = false) String authorization) {
		accountService.delete(ownTokens.accountId(authorization));
	}

	/** User story nr 11: "Change email address" emails a code to the new address; nothing changes yet. */
	@PostMapping("/accounts/me/email")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void changeEmail(@RequestHeader(name = "Authorization", required = false) String authorization,
			@Valid @RequestBody ChangeEmailRequest request) {
		emailChangeService.request(ownTokens.accountId(authorization), request.email(), request.password());
	}

	/** User story nr 11: the right code changes the address and returns a new token with it. */
	@PostMapping("/accounts/me/email/confirm")
	public TokenResponse confirmEmailChange(@RequestHeader(name = "Authorization", required = false) String authorization,
			@Valid @RequestBody ConfirmEmailChangeRequest request) {
		return token(emailChangeService.confirm(ownTokens.accountId(authorization), request.code()));
	}

	/** User story nr 12: "Forgot your password?". The same answer for every address, so nothing is revealed. */
	@PostMapping("/accounts/password/forgot")
	@ResponseStatus(HttpStatus.ACCEPTED)
	public void forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
		passwordResetService.forgot(request.email());
	}

	/** User story nr 12: the emailed code sets the new password and signs the user in. */
	@PostMapping("/accounts/password/reset")
	public TokenResponse resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
		return token(passwordResetService.reset(request.email(), request.code(), request.password()));
	}

	private TokenResponse token(Account account) {
		return TokenResponse.bearer(tokenService.issue(account), tokenService.lifetimeSeconds());
	}
}

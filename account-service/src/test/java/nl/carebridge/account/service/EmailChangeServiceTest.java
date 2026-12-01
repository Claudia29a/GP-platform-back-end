package nl.carebridge.account.service;

import static nl.carebridge.account.TestAccounts.account;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.account.TestAccounts;
import nl.carebridge.account.config.VerificationProperties;
import nl.carebridge.account.dto.LoginRequest;
import nl.carebridge.account.encryption.DataProtection;
import nl.carebridge.account.model.Account;
import nl.carebridge.account.repository.AccountRepository;
import nl.carebridge.account.service.VerificationServiceTest.MovableClock;

/** User story nr 11 AC1 AC2 AC3 AC4 AC5 TAC1 TAC5: the rules for changing an email address. */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
class EmailChangeServiceTest {

	private static final String OLD = "anna@example.com";
	private static final String NEW = "anna.new@example.org";

	@Mock
	private AccountRepository accountRepository;

	@Mock
	private AccountService accountService;

	@Mock
	private MailDomainChecker mailDomainChecker;

	@Mock
	private CodeMailer mailer;

	private final DataProtection protection = new DataProtection(TestAccounts.DATA_KEY);
	private final MovableClock clock = new MovableClock(Instant.parse("2026-12-01T10:00:00Z"));
	private EmailChangeService service;
	private Account anna;

	@BeforeEach
	void createService() {
		VerificationProperties properties = new VerificationProperties(Duration.ofMinutes(15), 5, Duration.ofMinutes(1), 5, 5);
		VerificationService verification = new VerificationService(accountRepository, protection, mailer, properties, clock);
		service = new EmailChangeService(accountRepository, accountService, protection, mailDomainChecker, mailer, verification, properties, clock);
		anna = account(OLD, "$2a$10$hash");
		anna.setEmailHash(protection.hash(OLD));
		anna.setEmailVerified(true);
		lenient().when(accountRepository.findById(anna.getId())).thenReturn(Optional.of(anna));
		lenient().when(accountService.authenticate(new LoginRequest(OLD, "Secret12"))).thenReturn(anna);
		lenient().when(accountRepository.findByEmailHash(anyString())).thenReturn(Optional.empty());
		lenient().when(accountRepository.save(any(Account.class))).thenAnswer(call -> call.getArgument(0));
		lenient().when(mailer.sendEmailChangeCode(anyString(), anyString(), any())).thenReturn(true);
	}

	private String codeSentTo(String address) {
		ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
		verify(mailer).sendEmailChangeCode(eq(address), code.capture(), eq(Duration.ofMinutes(15)));
		return code.getValue();
	}

	@Test
	void sendsACodeToTheNewAddressAndChangesNothingYet() {
		service.request(anna.getId(), "  Anna.New@Example.org ", "Secret12");

		String code = codeSentTo(NEW);
		assertThat(code).matches("\\d{6}");
		assertThat(anna.getEmail()).isEqualTo(OLD);
		assertThat(anna.getEmailHash()).isEqualTo(protection.hash(OLD));
		assertThat(anna.getPendingEmail()).isEqualTo(NEW);
		assertThat(anna.getEmailChangeCodeHash()).isNotBlank().isNotEqualTo(code);
		verify(mailDomainChecker).requireMailDomain(NEW);
	}

	@Test
	void theRightCodeChangesTheAddressAndTellsTheOldOne() {
		service.request(anna.getId(), NEW, "Secret12");

		Account changed = service.confirm(anna.getId(), codeSentTo(NEW));

		assertThat(changed.getEmail()).isEqualTo(NEW);
		assertThat(changed.getEmailHash()).isEqualTo(protection.hash(NEW));
		assertThat(changed.isEmailVerified()).isTrue();
		assertThat(changed.getPendingEmail()).isNull();
		assertThat(changed.getEmailChangeCodeHash()).isNull();
		verify(mailer).sendEmailChangedNotice(OLD);
	}

	@Test
	void aWrongPasswordIsRefusedWithoutSendingACode() {
		when(accountService.authenticate(new LoginRequest(OLD, "Wrong123")))
				.thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email or password is incorrect"));

		assertStatus(() -> service.request(anna.getId(), NEW, "Wrong123"), HttpStatus.FORBIDDEN);
		verify(mailer, never()).sendEmailChangeCode(anyString(), anyString(), any());
	}

	@Test
	void aLockedAccountStaysLocked() {
		when(accountService.authenticate(new LoginRequest(OLD, "Wrong123")))
				.thenThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many wrong passwords."));

		assertStatus(() -> service.request(anna.getId(), NEW, "Wrong123"), HttpStatus.TOO_MANY_REQUESTS);
	}

	@Test
	void anAddressThatAlreadyHasAnAccountIsRefused() {
		Account bram = account("bram@example.org", "$2a$10$hash");
		when(accountRepository.findByEmailHash(protection.hash("bram@example.org"))).thenReturn(Optional.of(bram));

		assertStatus(() -> service.request(anna.getId(), "BRAM@example.org", "Secret12"), HttpStatus.CONFLICT);
		verify(mailer, never()).sendEmailChangeCode(anyString(), anyString(), any());
	}

	@Test
	void theSameAddressOrAnInvalidOneIsRefused() {
		assertStatus(() -> service.request(anna.getId(), "ANNA@example.com", "Secret12"), HttpStatus.BAD_REQUEST);
		assertStatus(() -> service.request(anna.getId(), "not-an-address", "Secret12"), HttpStatus.BAD_REQUEST);
		verify(mailer, never()).sendEmailChangeCode(anyString(), anyString(), any());
	}

	@Test
	void aDomainWithoutMailServersIsRefused() {
		doThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT)).when(mailDomainChecker).requireMailDomain("anna@gmial.con");

		assertStatus(() -> service.request(anna.getId(), "anna@gmial.con", "Secret12"), HttpStatus.UNPROCESSABLE_CONTENT);
		verify(mailer, never()).sendEmailChangeCode(anyString(), anyString(), any());
	}

	@Test
	void aWrongCodeChangesNothingAndTooManyTriesEndTheCode() {
		service.request(anna.getId(), NEW, "Secret12");
		String right = codeSentTo(NEW);
		String wrong = right.equals("000000") ? "111111" : "000000";

		for (int i = 0; i < 5; i++) {
			assertStatus(() -> service.confirm(anna.getId(), wrong), HttpStatus.BAD_REQUEST);
		}
		assertStatus(() -> service.confirm(anna.getId(), right), HttpStatus.BAD_REQUEST);
		assertThat(anna.getEmail()).isEqualTo(OLD);
	}

	@Test
	void anExpiredCodeChangesNothing() {
		service.request(anna.getId(), NEW, "Secret12");
		String code = codeSentTo(NEW);
		clock.advance(Duration.ofMinutes(16));

		assertStatus(() -> service.confirm(anna.getId(), code), HttpStatus.BAD_REQUEST);
		assertThat(anna.getEmail()).isEqualTo(OLD);
	}

	@Test
	void newCodesAreRateLimited() {
		service.request(anna.getId(), NEW, "Secret12");

		assertThatThrownBy(() -> service.request(anna.getId(), NEW, "Secret12")).isInstanceOf(TooManyRequestsException.class);
		clock.advance(Duration.ofMinutes(1));
		service.request(anna.getId(), NEW, "Secret12");
	}

	/** The sign-up code went to another inbox, so it does not hold back the code for a new address; the hourly limit does. */
	@Test
	void aRecentSignUpCodeDoesNotBlockButTheHourlyLimitDoes() {
		anna.setLastCodeSentAt(clock.instant());
		service.request(anna.getId(), NEW, "Secret12");

		anna.setEmailChangeExpiresAt(null);
		anna.setCodesSentCount(5);
		assertThatThrownBy(() -> service.request(anna.getId(), NEW, "Secret12")).isInstanceOf(TooManyRequestsException.class);
	}

	@Test
	void anAddressTakenWhileWaitingForTheCodeIsRefusedAtConfirmation() {
		service.request(anna.getId(), NEW, "Secret12");
		String code = codeSentTo(NEW);
		when(accountRepository.findByEmailHash(protection.hash(NEW))).thenReturn(Optional.of(account(NEW, "$2a$10$other")));

		assertStatus(() -> service.confirm(anna.getId(), code), HttpStatus.CONFLICT);
		assertThat(anna.getEmail()).isEqualTo(OLD);
	}

	@Test
	void aFailedNoticeToTheOldAddressDoesNotStopTheChange() {
		when(mailer.sendEmailChangedNotice(OLD)).thenReturn(false);
		service.request(anna.getId(), NEW, "Secret12");

		assertThat(service.confirm(anna.getId(), codeSentTo(NEW)).getEmail()).isEqualTo(NEW);
	}

	private static void assertStatus(Runnable call, HttpStatus status) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class,
				ex -> assertThat(ex.getStatusCode()).isEqualTo(status));
	}
}

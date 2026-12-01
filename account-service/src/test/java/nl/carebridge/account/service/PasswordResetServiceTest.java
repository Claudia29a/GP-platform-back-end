package nl.carebridge.account.service;

import static nl.carebridge.account.TestAccounts.account;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.account.TestAccounts;
import nl.carebridge.account.config.VerificationProperties;
import nl.carebridge.account.encryption.DataProtection;
import nl.carebridge.account.model.Account;
import nl.carebridge.account.repository.AccountRepository;
import nl.carebridge.account.service.VerificationServiceTest.MovableClock;

/** User story nr 12 AC2 AC3 AC4 AC5 AC6 AC7 TAC1 TAC2 TAC3 TAC4: the rules for setting a new password. */
@ExtendWith(MockitoExtension.class)
@Tag("unit")
class PasswordResetServiceTest {

	private static final String EMAIL = "anna@example.com";

	@Mock
	private AccountRepository accountRepository;

	@Mock
	private CodeMailer mailer;

	private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
	private final DataProtection protection = new DataProtection(TestAccounts.DATA_KEY);
	private final MovableClock clock = new MovableClock(Instant.parse("2026-12-01T10:00:00Z"));
	private PasswordResetService service;
	private Account anna;

	@BeforeEach
	void createService() {
		VerificationProperties properties = new VerificationProperties(Duration.ofMinutes(15), 5, Duration.ofMinutes(1), 5, 5);
		VerificationService verification = new VerificationService(accountRepository, protection, mailer, properties, clock);
		service = new PasswordResetService(accountRepository, encoder, protection, mailer, verification, properties, clock);
		anna = account(EMAIL, encoder.encode("OldSecret1"));
		anna.setEmailHash(protection.hash(EMAIL));
		anna.setEmailVerified(true);
		lenient().when(accountRepository.findByEmailHash(anyString())).thenReturn(Optional.empty());
		lenient().when(accountRepository.findByEmailHash(protection.hash(EMAIL))).thenReturn(Optional.of(anna));
		lenient().when(accountRepository.save(any(Account.class))).thenAnswer(call -> call.getArgument(0));
		lenient().when(mailer.sendPasswordResetCode(anyString(), anyString(), any())).thenReturn(true);
	}

	private String codeSent() {
		ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
		verify(mailer).sendPasswordResetCode(eq(EMAIL), code.capture(), eq(Duration.ofMinutes(15)));
		return code.getValue();
	}

	@Test
	void anExistingAccountGetsACodeAndOnlyItsHashIsStored() {
		service.forgot("  ANNA@example.com ");

		String code = codeSent();
		assertThat(code).matches("\\d{6}");
		assertThat(anna.getPasswordResetCodeHash()).isNotBlank().isNotEqualTo(code);
		assertThat(encoder.matches("OldSecret1", anna.getPasswordHash())).as("nothing changes yet").isTrue();
	}

	@Test
	void anUnknownAddressGetsNoCodeAndNoError() {
		service.forgot("nobody@example.com");

		verify(mailer, never()).sendPasswordResetCode(anyString(), anyString(), any());
	}

	@Test
	void askingAgainTooSoonSendsNothingAndGivesNoError() {
		service.forgot(EMAIL);
		service.forgot(EMAIL);

		verify(mailer, times(1)).sendPasswordResetCode(anyString(), anyString(), any());
	}

	/** A sign-up code just before does not hold back the password code; the hourly limit still does. */
	@Test
	void aRecentSignUpCodeDoesNotBlockButTheHourlyLimitDoes() {
		anna.setLastCodeSentAt(clock.instant());
		service.forgot(EMAIL);
		verify(mailer, times(1)).sendPasswordResetCode(anyString(), anyString(), any());

		clock.advance(Duration.ofMinutes(2));
		anna.setCodesSentCount(5);
		service.forgot(EMAIL);
		verify(mailer, times(1)).sendPasswordResetCode(anyString(), anyString(), any());
	}

	@Test
	void theRightCodeSetsTheNewPasswordUnlocksConfirmsAndTellsThePatient() {
		anna.setEmailVerified(false);
		anna.setFailedLoginAttempts(3);
		anna.setLockedUntil(clock.instant().plus(Duration.ofMinutes(10)));
		service.forgot(EMAIL);

		Account changed = service.reset(EMAIL, codeSent(), "NewSecret2");

		assertThat(encoder.matches("NewSecret2", changed.getPasswordHash())).isTrue();
		assertThat(encoder.matches("OldSecret1", changed.getPasswordHash())).isFalse();
		assertThat(changed.getFailedLoginAttempts()).isZero();
		assertThat(changed.getLockedUntil()).isNull();
		assertThat(changed.isEmailVerified()).isTrue();
		assertThat(changed.getPasswordResetCodeHash()).isNull();
		verify(mailer).sendPasswordChangedNotice(EMAIL);
	}

	@Test
	void aWrongCodeChangesNothingAndTooManyTriesEndTheCode() {
		service.forgot(EMAIL);
		String right = codeSent();
		String wrong = right.equals("000000") ? "111111" : "000000";

		for (int i = 0; i < 5; i++) {
			assertWrongCode(() -> service.reset(EMAIL, wrong, "NewSecret2"));
		}
		assertWrongCode(() -> service.reset(EMAIL, right, "NewSecret2"));
		assertThat(encoder.matches("OldSecret1", anna.getPasswordHash())).isTrue();
	}

	@Test
	void anExpiredCodeChangesNothing() {
		service.forgot(EMAIL);
		String code = codeSent();
		clock.advance(Duration.ofMinutes(16));

		assertWrongCode(() -> service.reset(EMAIL, code, "NewSecret2"));
		assertThat(encoder.matches("OldSecret1", anna.getPasswordHash())).isTrue();
	}

	@Test
	void anUnknownAddressGetsTheSameAnswerAsAWrongCode() {
		assertWrongCode(() -> service.reset("nobody@example.com", "123456", "NewSecret2"));
	}

	@Test
	void aCodeWorksOnlyOnce() {
		service.forgot(EMAIL);
		String code = codeSent();
		service.reset(EMAIL, code, "NewSecret2");

		assertWrongCode(() -> service.reset(EMAIL, code, "Another3x"));
	}

	@Test
	void aFailedNoticeDoesNotStopTheChange() {
		when(mailer.sendPasswordChangedNotice(EMAIL)).thenReturn(false);
		service.forgot(EMAIL);

		assertThat(encoder.matches("NewSecret2", service.reset(EMAIL, codeSent(), "NewSecret2").getPasswordHash())).isTrue();
	}

	private static void assertWrongCode(Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
			assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
			assertThat(ex.getReason()).isEqualTo(PasswordResetService.WRONG_CODE);
		});
	}
}

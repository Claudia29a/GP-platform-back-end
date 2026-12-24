package nl.carebridge.account.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.account.config.VerificationProperties;
import nl.carebridge.account.encryption.DataProtection;
import nl.carebridge.account.model.Account;
import nl.carebridge.account.repository.AccountRepository;

/**
 * User story nr 12: "Forgot your password?". A 6-digit code goes to the account's address, and only with that code
 * can a new password be set. This is the easiest way to take over an account, so: the answer never reveals whether
 * an address has an account, the codes are hashed, expire, work once and are limited, and the patient is told when
 * the password changes.
 */
@Service
public class PasswordResetService {

	static final String WRONG_CODE = "This code is not correct or has expired. Please check the email or ask for a new code.";

	private final SecureRandom random = new SecureRandom();
	private final AccountRepository accountRepository;
	private final PasswordEncoder passwordEncoder;
	private final DataProtection protection;
	private final CodeMailer mailer;
	private final VerificationService verification;
	private final VerificationProperties properties;
	private final Clock clock;

	public PasswordResetService(AccountRepository accountRepository, PasswordEncoder passwordEncoder, DataProtection protection,
			CodeMailer mailer, VerificationService verification, VerificationProperties properties, Clock clock) {
		this.accountRepository = accountRepository;
		this.passwordEncoder = passwordEncoder;
		this.protection = protection;
		this.mailer = mailer;
		this.verification = verification;
		this.properties = properties;
		this.clock = clock;
	}

	/** Emails a code when the address has an account and the limits allow it; otherwise quietly does nothing. */
	@Transactional
	public void forgot(String email) {
		Optional<Account> found = accountRepository.findByEmailHash(protection.hash(normalize(email)));
		if (found.isEmpty()) {
			return;
		}
		Account account = found.get();
		Instant now = Instant.now(clock);
		if (tooSoon(account, now) || verification.waitForHourlyLimit(account, now).isPresent()) {
			return;
		}
		String code = "%06d".formatted(random.nextInt(1_000_000));
		account.setPasswordResetCodeHash(hash(account, code));
		account.setPasswordResetExpiresAt(now.plus(properties.codeLifetime()));
		account.setPasswordResetAttempts(0);
		verification.countCodeSent(account, now);
		accountRepository.save(account);
		mailer.sendPasswordResetCode(account.getEmail(), code, properties.codeLifetime());
	}

	/**
	 * The right code sets the new password (the request already checked the rules), ends the lock and proves the
	 * address. Every failure gives the same answer.
	 */
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public Account reset(String email, String code, String newPassword) {
		Account account = accountRepository.findByEmailHash(protection.hash(normalize(email))).orElseThrow(PasswordResetService::wrongCode);
		Instant now = Instant.now(clock);
		if (account.getPasswordResetCodeHash() == null || !now.isBefore(account.getPasswordResetExpiresAt())) {
			throw wrongCode();
		}
		if (!account.getPasswordResetCodeHash().equals(hash(account, code))) {
			account.setPasswordResetAttempts(account.getPasswordResetAttempts() + 1);
			if (account.getPasswordResetAttempts() >= properties.maxAttempts()) {
				clear(account);
			}
			accountRepository.save(account);
			throw wrongCode();
		}
		account.setPasswordHash(passwordEncoder.encode(newPassword));
		account.setFailedLoginAttempts(0);
		account.setLockedUntil(null);
		account.setEmailVerified(true);
		clear(account);
		Account saved = accountRepository.save(account);
		mailer.sendPasswordChangedNotice(account.getEmail());
		return saved;
	}

	/**
	 * One password code per minute, counted from the last password code, so a sign-up code just before does not
	 * silently hold it back. The hourly limit is shared with every other code.
	 */
	private boolean tooSoon(Account account, Instant now) {
		return account.getPasswordResetExpiresAt() != null
				&& now.isBefore(account.getPasswordResetExpiresAt().minus(properties.codeLifetime()).plus(properties.resendInterval()));
	}

	/** Keyed with the data key, the account and its purpose, so it cannot be used as another kind of code. */
	private String hash(Account account, String code) {
		return protection.hash(account.getId() + ":password-reset:" + code);
	}

	private static void clear(Account account) {
		account.setPasswordResetCodeHash(null);
		account.setPasswordResetExpiresAt(null);
		account.setPasswordResetAttempts(0);
	}

	private static ResponseStatusException wrongCode() {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE);
	}

	private static String normalize(String email) {
		return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
	}
}

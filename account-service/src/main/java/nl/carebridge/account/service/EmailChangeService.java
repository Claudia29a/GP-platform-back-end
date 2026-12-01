package nl.carebridge.account.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.account.config.VerificationProperties;
import nl.carebridge.account.dto.LoginRequest;
import nl.carebridge.account.encryption.DataProtection;
import nl.carebridge.account.model.Account;
import nl.carebridge.account.repository.AccountRepository;

/**
 * User story nr 11: changing the email address of an account (GDPR Article 16). Whoever controls the address gets
 * the codes and the practice's emails, and staff roles depend on it, so: the current password is asked again (wrong
 * passwords count towards the sign-in lock), the new address must be proven with a code sent to it, nothing changes
 * until then, and the old address is told about the change.
 */
@Service
public class EmailChangeService {

	static final String WRONG_CODE = "This code is not correct or has expired. Please check the email or ask for a new code.";
	private static final Pattern ADDRESS = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

	private final SecureRandom random = new SecureRandom();
	private final AccountRepository accountRepository;
	private final AccountService accountService;
	private final DataProtection protection;
	private final MailDomainChecker mailDomainChecker;
	private final CodeMailer mailer;
	private final VerificationService verification;
	private final VerificationProperties properties;
	private final Clock clock;

	public EmailChangeService(AccountRepository accountRepository, AccountService accountService, DataProtection protection,
			MailDomainChecker mailDomainChecker, CodeMailer mailer, VerificationService verification, VerificationProperties properties,
			Clock clock) {
		this.accountRepository = accountRepository;
		this.accountService = accountService;
		this.protection = protection;
		this.mailDomainChecker = mailDomainChecker;
		this.mailer = mailer;
		this.verification = verification;
		this.properties = properties;
		this.clock = clock;
	}

	/** Checks the password and the new address, then emails a code to the new address. The account stays as it is. */
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public void request(UUID accountId, String newEmail, String password) {
		Account account = find(accountId);
		try {
			accountService.authenticate(new LoginRequest(account.getEmail(), password));
		}
		catch (ResponseStatusException ex) {
			if (ex.getStatusCode() == HttpStatus.UNAUTHORIZED) {
				// 403, not 401: the user is signed in, only the password they typed is wrong.
				throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your password is not correct.");
			}
			throw ex;
		}
		String email = normalize(newEmail);
		if (!ADDRESS.matcher(email).matches() || email.equals(account.getEmail())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please enter a new, valid email address.");
		}
		if (accountRepository.findByEmailHash(protection.hash(email)).isPresent()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "This email address already has an account.");
		}
		mailDomainChecker.requireMailDomain(email);
		Instant now = Instant.now(clock);
		Optional<Duration> wait = waitBeforeNewCode(account, now);
		if (wait.isPresent()) {
			throw new TooManyRequestsException("Please wait before asking for a new code.", wait.get());
		}
		String code = "%06d".formatted(random.nextInt(1_000_000));
		account.setPendingEmail(email);
		account.setEmailChangeCodeHash(hash(account, code));
		account.setEmailChangeExpiresAt(now.plus(properties.codeLifetime()));
		account.setEmailChangeAttempts(0);
		verification.countCodeSent(account, now);
		accountRepository.save(account);
		mailer.sendEmailChangeCode(email, code, properties.codeLifetime());
	}

	/** The right code moves the account to the new address; every failure gives the same answer. */
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public Account confirm(UUID accountId, String code) {
		Account account = find(accountId);
		Instant now = Instant.now(clock);
		if (account.getEmailChangeCodeHash() == null || account.getPendingEmail() == null || !now.isBefore(account.getEmailChangeExpiresAt())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE);
		}
		if (!account.getEmailChangeCodeHash().equals(hash(account, code))) {
			account.setEmailChangeAttempts(account.getEmailChangeAttempts() + 1);
			if (account.getEmailChangeAttempts() >= properties.maxAttempts()) {
				clear(account);
			}
			accountRepository.save(account);
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, WRONG_CODE);
		}
		String newEmail = account.getPendingEmail();
		if (accountRepository.findByEmailHash(protection.hash(newEmail)).isPresent()) {
			clear(account);
			accountRepository.save(account);
			throw new ResponseStatusException(HttpStatus.CONFLICT, "This email address already has an account.");
		}
		String oldEmail = account.getEmail();
		account.setEmail(newEmail);
		account.setEmailHash(protection.hash(newEmail));
		account.setEmailVerified(true);
		clear(account);
		Account saved = accountRepository.save(account);
		mailer.sendEmailChangedNotice(oldEmail);
		return saved;
	}

	/**
	 * One code for a new address per minute, counted from the last such code: the sign-up code went to another inbox,
	 * so it does not count here. The hourly limit is shared with every other code.
	 */
	private Optional<Duration> waitBeforeNewCode(Account account, Instant now) {
		if (account.getEmailChangeExpiresAt() != null) {
			Instant allowed = account.getEmailChangeExpiresAt().minus(properties.codeLifetime()).plus(properties.resendInterval());
			if (now.isBefore(allowed)) {
				return Optional.of(Duration.between(now, allowed));
			}
		}
		return verification.waitForHourlyLimit(account, now);
	}

	private Account find(UUID accountId) {
		return accountRepository.findById(accountId)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "This account no longer exists. Please sign in again."));
	}

	/** Keyed with the data key, the account and its purpose, so it cannot be used as a sign-up code. */
	private String hash(Account account, String code) {
		return protection.hash(account.getId() + ":email-change:" + code);
	}

	private static void clear(Account account) {
		account.setPendingEmail(null);
		account.setEmailChangeCodeHash(null);
		account.setEmailChangeExpiresAt(null);
		account.setEmailChangeAttempts(0);
	}

	private static String normalize(String email) {
		return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
	}
}

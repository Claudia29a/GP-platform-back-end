package nl.carebridge.account.service;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/** Emails the verification code. The email holds the code only, never health data. */
@Service
public class CodeMailer {

	private static final Logger log = LoggerFactory.getLogger(CodeMailer.class);

	private final JavaMailSender sender;
	private final String from;

	public CodeMailer(JavaMailSender sender, @Value("${carebridge.mail.from}") String from) {
		this.sender = sender;
		this.from = from;
	}

	/** Returns false when the email could not be sent; the user can then ask for a new code. */
	public boolean send(String to, String code, Duration lifetime) {
		return send(to, "Your CareBridge code", """
				Your CareBridge code is %s

				Type this code in CareBridge to confirm your email address. It works for %d minutes.

				If you did not create a CareBridge account, you can ignore this email.
				""".formatted(code, lifetime.toMinutes()));
	}

	/** User story nr 11: the code that proves the new address belongs to the person changing it. */
	public boolean sendEmailChangeCode(String to, String code, Duration lifetime) {
		return send(to, "Your CareBridge code", """
				Your CareBridge code is %s

				Type this code in CareBridge to confirm your new email address. It works for %d minutes.

				If you did not ask to change the email address of a CareBridge account, you can ignore this email.
				""".formatted(code, lifetime.toMinutes()));
	}

	/**
	 * User story nr 11: tells the old address that it is no longer used, so its owner notices if someone else made
	 * the change. It never names the new address.
	 */
	public boolean sendEmailChangedNotice(String to) {
		return send(to, "Your CareBridge email address was changed", """
				The email address of your CareBridge account was changed. CareBridge no longer sends email to this address.

				If you did not do this, please contact your GP practice straight away.
				""");
	}

	/** User story nr 12: the code to set a new password. */
	public boolean sendPasswordResetCode(String to, String code, Duration lifetime) {
		return send(to, "Your CareBridge code", """
				Your CareBridge code is %s

				Type this code in CareBridge to set a new password. It works for %d minutes.

				If you did not ask for a new password, you can ignore this email; your password stays the same.
				""".formatted(code, lifetime.toMinutes()));
	}

	/** User story nr 12: tells the patient the password was changed, so they notice if someone else did it. */
	public boolean sendPasswordChangedNotice(String to) {
		return send(to, "Your CareBridge password was changed", """
				The password of your CareBridge account was changed.

				If you did not do this, use "Forgot your password?" on the sign-in page straight away, and contact your GP practice.
				""");
	}

	private boolean send(String to, String subject, String text) {
		SimpleMailMessage mail = new SimpleMailMessage();
		mail.setFrom(from);
		mail.setTo(to);
		mail.setSubject(subject);
		mail.setText(text);
		try {
			sender.send(mail);
			return true;
		}
		catch (MailException ex) {
			// Never log the code or the address: only that sending failed.
			log.warn("Could not send an email: {}", ex.getClass().getSimpleName());
			return false;
		}
	}
}

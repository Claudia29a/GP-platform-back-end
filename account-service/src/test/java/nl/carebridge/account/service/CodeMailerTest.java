package nl.carebridge.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.time.Duration;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
@Tag("unit")
class CodeMailerTest {

	@Mock
	private JavaMailSender sender;

	@Test
	void sendsTheCodeAndNothingElseAboutThePatient() {
		CodeMailer mailer = new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>");

		assertThat(mailer.send("anna@example.com", "482913", Duration.ofMinutes(15))).isTrue();

		ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
		verify(sender).send(mail.capture());
		assertThat(mail.getValue().getTo()).containsExactly("anna@example.com");
		assertThat(mail.getValue().getFrom()).isEqualTo("CareBridge <no-reply@carebridge.test>");
		assertThat(mail.getValue().getSubject()).isEqualTo("Your CareBridge code");
		assertThat(mail.getValue().getText()).contains("482913", "15 minutes", "did not create");
	}

	@Test
	void aFailureIsReportedWithoutStoppingTheSignUp() {
		doThrow(new MailSendException("server down")).when(sender).send(any(SimpleMailMessage.class));

		assertThat(new CodeMailer(sender, "no-reply@carebridge.test").send("anna@example.com", "482913", Duration.ofMinutes(15))).isFalse();
	}

	/** User story nr 11 AC1: the code for a new address says what it is for, and nothing else. */
	@Test
	void sendsTheCodeForANewAddress() {
		assertThat(new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>").sendEmailChangeCode("new@example.org", "123456", java.time.Duration.ofMinutes(15))).isTrue();

		org.mockito.ArgumentCaptor<org.springframework.mail.SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
		org.mockito.Mockito.verify(sender).send(mail.capture());
		assertThat(mail.getValue().getTo()).containsExactly("new@example.org");
		assertThat(mail.getValue().getText()).contains("123456", "new email address", "15 minutes");
	}

	/** User story nr 11 AC5 TAC5: the old address hears about the change, without the new address or health details. */
	@Test
	void tellsTheOldAddressAboutTheChange() {
		assertThat(new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>").sendEmailChangedNotice("old@example.com")).isTrue();

		org.mockito.ArgumentCaptor<org.springframework.mail.SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
		org.mockito.Mockito.verify(sender).send(mail.capture());
		assertThat(mail.getValue().getTo()).containsExactly("old@example.com");
		assertThat(mail.getValue().getSubject()).isEqualTo("Your CareBridge email address was changed");
		assertThat(mail.getValue().getText()).contains("If you did not do this").doesNotContain("@example.org");
	}

	@Test
	void aFailedNoticeIsReportedWithoutStoppingAnything() {
		org.mockito.Mockito.doThrow(new org.springframework.mail.MailSendException("down")).when(sender).send(org.mockito.ArgumentMatchers.any(org.springframework.mail.SimpleMailMessage.class));

		assertThat(new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>").sendEmailChangedNotice("old@example.com")).isFalse();
	}

	/** User story nr 12 AC1: the code to set a new password. */
	@Test
	void sendsTheCodeForANewPassword() {
		assertThat(new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>").sendPasswordResetCode("anna@example.com", "654321", java.time.Duration.ofMinutes(15))).isTrue();

		org.mockito.ArgumentCaptor<org.springframework.mail.SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
		org.mockito.Mockito.verify(sender).send(mail.capture());
		assertThat(mail.getValue().getSubject()).isEqualTo("Your CareBridge code");
		assertThat(mail.getValue().getText()).contains("654321", "new password", "15 minutes", "you can ignore this email");
	}

	/** User story nr 12 AC6 TAC4: the patient hears that the password was changed, without the password. */
	@Test
	void tellsThePatientThatThePasswordWasChanged() {
		assertThat(new CodeMailer(sender, "CareBridge <no-reply@carebridge.test>").sendPasswordChangedNotice("anna@example.com")).isTrue();

		org.mockito.ArgumentCaptor<org.springframework.mail.SimpleMailMessage> mail = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
		org.mockito.Mockito.verify(sender).send(mail.capture());
		assertThat(mail.getValue().getSubject()).isEqualTo("Your CareBridge password was changed");
		assertThat(mail.getValue().getText()).contains("If you did not do this");
	}
}

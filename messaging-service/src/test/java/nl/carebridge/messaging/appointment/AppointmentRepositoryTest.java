package nl.carebridge.messaging.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import nl.carebridge.messaging.encryption.EncryptionTestConfig;
import nl.carebridge.messaging.model.Reply;
import nl.carebridge.messaging.repository.ReplyRepository;

/** User story nr 10 TAC3 TAC4 AC8, against a real PostgreSQL with the Flyway migrations. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import(EncryptionTestConfig.class)
@Tag("integration")
class AppointmentRepositoryTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	private AppointmentRepository appointments;

	@Autowired
	private ReplyRepository replies;

	@Autowired
	private TestEntityManager entityManager;

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

	private Reply invitation(UUID question) {
		return replies.saveAndFlush(new Reply(question, "gp", "Dr. Jansen", "Please come in.", true, now, now));
	}

	@Test
	void storesThePatientsNameEncryptedAndFindsADay() {
		UUID question = UUID.randomUUID();
		Instant start = now.plus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
		appointments.saveAndFlush(new Appointment(invitation(question).getId(), question, "patient-hash", "Anna de Vries", start, now));
		entityManager.clear();

		assertThat(appointments.findAllByStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(start.minusSeconds(1), start.plusSeconds(1)))
				.extracting(Appointment::getPatientName).containsExactly("Anna de Vries");
		assertThat(appointments.bookedFrom(now)).contains(start);
		Object stored = entityManager.getEntityManager().createNativeQuery("SELECT patient_name FROM appointment WHERE intake_id = :id")
				.setParameter("id", question).getSingleResult();
		assertThat(stored.toString()).doesNotContain("Anna");
	}

	/** User story nr 13 TAC2 TAC3: the stored address is encrypted, and only appointments due within a day without a reminder are found. */
	@Test
	void findsAppointmentsDueForAReminderAndKeepsTheAddressEncrypted() {
		Instant soon = now.plus(10, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES);
		UUID dueQuestion = UUID.randomUUID();
		Appointment due = new Appointment(invitation(dueQuestion).getId(), dueQuestion, "anna", "Anna", soon, now);
		due.setPatientEmail("anna@example.com");
		UUID remindedQuestion = UUID.randomUUID();
		Appointment reminded = new Appointment(invitation(remindedQuestion).getId(), remindedQuestion, "bram", "Bram", soon.plus(15, ChronoUnit.MINUTES), now);
		reminded.setPatientEmail("bram@example.com");
		reminded.setReminderSentAt(now);
		UUID laterQuestion = UUID.randomUUID();
		Appointment later = new Appointment(invitation(laterQuestion).getId(), laterQuestion, "cem", "Cem", now.plus(3, ChronoUnit.DAYS), now);
		later.setPatientEmail("cem@example.com");
		appointments.saveAllAndFlush(List.of(due, reminded, later));
		entityManager.clear();

		assertThat(appointments.findDueForReminder(now, now.plus(24, ChronoUnit.HOURS))).extracting(Appointment::getIntakeId)
				.contains(dueQuestion).doesNotContain(remindedQuestion, laterQuestion);
		Object stored = entityManager.getEntityManager().createNativeQuery("SELECT patient_email FROM appointment WHERE intake_id = :id")
				.setParameter("id", dueQuestion).getSingleResult();
		assertThat(stored.toString()).doesNotContain("anna");
	}

	/** User story nr 13 AC5: moving to a time someone else has is refused by the database. */
	@Test
	void movingToATakenTimeIsRefusedByTheDatabase() {
		Instant taken = now.plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		appointments.saveAndFlush(new Appointment(invitation(first).getId(), first, "anna", "Anna", taken, now));
		Appointment other = appointments.saveAndFlush(new Appointment(invitation(second).getId(), second, "bram", "Bram", taken.plus(1, ChronoUnit.HOURS), now));

		other.setStartsAt(taken);
		assertThatThrownBy(() -> appointments.saveAndFlush(other)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseNeverAllowsTheSameTimeTwice() {
		Instant start = now.plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
		UUID first = UUID.randomUUID();
		UUID second = UUID.randomUUID();
		appointments.saveAndFlush(new Appointment(invitation(first).getId(), first, "anna", "Anna", start, now));

		assertThatThrownBy(() -> appointments.saveAndFlush(new Appointment(invitation(second).getId(), second, "bram", "Bram", start, now)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theDatabaseAllowsOneAppointmentPerInvitation() {
		UUID question = UUID.randomUUID();
		UUID reply = invitation(question).getId();
		appointments.saveAndFlush(new Appointment(reply, question, "anna", "Anna", now.plus(4, ChronoUnit.DAYS), now));

		assertThatThrownBy(() -> appointments.saveAndFlush(new Appointment(reply, question, "anna", "Anna", now.plus(5, ChronoUnit.DAYS), now)))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void deletingTheRepliesDeletesTheirAppointments() {
		UUID question = UUID.randomUUID();
		appointments.saveAndFlush(new Appointment(invitation(question).getId(), question, "anna", "Anna", now.plus(6, ChronoUnit.DAYS), now));

		replies.deleteAllByIntakeIdIn(List.of(question));
		entityManager.flush();
		entityManager.clear();

		assertThat(appointments.findAll()).noneMatch(appointment -> appointment.getIntakeId().equals(question));
	}
}

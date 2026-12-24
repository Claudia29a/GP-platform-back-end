package nl.carebridge.intake.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import nl.carebridge.intake.encryption.EncryptionTestConfig;
import nl.carebridge.intake.model.AccessLogEntry;
import nl.carebridge.intake.model.ComplaintArea;
import nl.carebridge.intake.model.ComplaintDuration;
import nl.carebridge.intake.model.Intake;
import nl.carebridge.intake.model.Symptom;
import nl.carebridge.intake.security.Role;

/**
 * Runs against a real PostgreSQL in Docker, with the Flyway migrations, so the schema and the
 * JSON symptom column are tested exactly as they run in production.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import(EncryptionTestConfig.class)
@Tag("integration")
class IntakeRepositoryTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	private IntakeRepository repository;

	@Autowired
	private TestEntityManager entityManager;

	@Test
	void storesAndReadsBackAllAnswers() {
		Intake saved = repository.save(intake("google-anna", Set.of(Symptom.FEVER, Symptom.COUGH), Instant.now()));
		entityManager.flush();
		entityManager.clear();

		Intake loaded = repository.findById(saved.getId()).orElseThrow();
		assertThat(loaded.getSymptoms()).containsExactlyInAnyOrder(Symptom.FEVER, Symptom.COUGH);
		assertThat(loaded.getComplaintArea()).isEqualTo(ComplaintArea.CHEST_BREATHING);
		assertThat(loaded.getDuration()).isEqualTo(ComplaintDuration.FOUR_TO_SEVEN_DAYS);
		assertThat(loaded.getSeverity()).isEqualTo(6);
		assertThat(loaded.isTakesMedication()).isTrue();
		assertThat(loaded.getCurrentMedication()).isEqualTo("Inhaler");
	}

	@Test
	void anyoneReadingTheDatabaseDirectlySeesNoAnswersOrNames() {
		Intake saved = repository.save(intake("google-anna", Set.of(Symptom.FEVER), Instant.now()));
		entityManager.flush();

		Object[] row = (Object[]) entityManager.getEntityManager().createNativeQuery("""
				SELECT patient_name, patient_email, complaint_area, duration, severity, symptoms, takes_medication,
				    current_medication, tried_treatment, description
				FROM intake WHERE id = :id""").setParameter("id", saved.getId()).getSingleResult();

		assertThat(row).doesNotContainNull().allSatisfy(column -> assertThat(column.toString())
				.doesNotContain("anna", "CHEST", "FOUR_TO", "FEVER", "Inhaler", "true").hasSizeGreaterThan(20));
	}

	@Test
	void theAccessLogStoresTheStaffNameEncrypted() {
		entityManager.persist(new AccessLogEntry(java.util.UUID.randomUUID(), "staff-hash", "Sam Bakker", Role.GP_ASSISTANT, Instant.now()));
		entityManager.flush();

		Object stored = entityManager.getEntityManager().createNativeQuery("SELECT staff_name FROM access_log").getSingleResult();

		assertThat(stored.toString()).doesNotContain("Sam").hasSizeGreaterThan(20);
	}

	@Test
	void theRetentionCleanUpDeletesOnlyQuestionsOlderThanTheLimit() {
		Instant now = Instant.now();
		repository.save(intake("hash-old", Set.of(Symptom.FEVER), now.minus(java.time.Duration.ofDays(200))));
		repository.save(intake("hash-new", Set.of(Symptom.FEVER), now.minus(java.time.Duration.ofDays(10))));
		entityManager.flush();

		assertThat(repository.deleteSubmittedBefore(now.minus(java.time.Duration.ofDays(183)))).isEqualTo(1);
		entityManager.clear();

		assertThat(repository.findAll()).extracting(Intake::getPatientId).containsExactly("hash-new");
	}

	@Test
	void renamingChangesTheNameOnlyOnThatPatientsQuestions() {
		repository.save(intake("hash-anna", Set.of(Symptom.FEVER), Instant.now()));
		repository.save(intake("hash-bram", Set.of(Symptom.FEVER), Instant.now()));
		entityManager.flush();
		entityManager.clear();

		repository.findAllByPatientIdOrderBySubmittedAtAsc("hash-anna").forEach(question -> question.setPatientName("Anna Jansen"));
		entityManager.flush();
		entityManager.clear();

		assertThat(repository.findAll()).extracting(Intake::getPatientName)
				.containsExactlyInAnyOrder("Anna Jansen", "Patient hash-bram");
	}

	/** User story nr 11 AC6 TAC3: a changed address lands on that patient's questions only, and stays encrypted. */
	@Test
	void aChangedAddressLandsOnlyOnThatPatientsQuestionsEncrypted() {
		repository.save(intake("hash-anna", Set.of(Symptom.FEVER), Instant.now()));
		repository.save(intake("hash-bram", Set.of(Symptom.FEVER), Instant.now()));
		entityManager.flush();
		entityManager.clear();

		repository.findAllByPatientIdOrderBySubmittedAtAsc("hash-anna").forEach(question -> question.setPatientEmail("anna.new@example.org"));
		entityManager.flush();
		entityManager.clear();

		assertThat(repository.findAllByPatientIdOrderBySubmittedAtAsc("hash-anna")).extracting(Intake::getPatientEmail)
				.containsExactly("anna.new@example.org");
		assertThat(repository.findAllByPatientIdOrderBySubmittedAtAsc("hash-bram")).extracting(Intake::getPatientEmail)
				.doesNotContain("anna.new@example.org");
		Object stored = entityManager.getEntityManager().createNativeQuery("SELECT patient_email FROM intake WHERE patient_id = 'hash-anna'")
				.getSingleResult();
		assertThat(stored.toString()).doesNotContain("anna.new");
	}

	@Test
	void deletingAPatientsQuestionsLeavesOtherPatientsAlone() {
		repository.save(intake("hash-anna", Set.of(Symptom.FEVER), Instant.now()));
		repository.save(intake("hash-bram", Set.of(Symptom.FEVER), Instant.now()));
		entityManager.flush();

		repository.deleteAllByPatientId("hash-anna");
		entityManager.flush();

		assertThat(repository.findAll()).extracting(Intake::getPatientId).containsExactly("hash-bram");
	}

	@Test
	void storesAnEmptySymptomList() {
		Intake saved = repository.save(intake("google-anna", EnumSet.noneOf(Symptom.class), Instant.now()));
		entityManager.flush();
		entityManager.clear();

		assertThat(repository.findById(saved.getId()).orElseThrow().getSymptoms()).isEmpty();
	}

	@Test
	void findsOnlyThePatientsOwnQuestionsOldestFirst() {
		// PostgreSQL stores time to the microsecond.
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		repository.save(intake("google-anna", Set.of(), now.minusSeconds(60)));
		repository.save(intake("google-bob", Set.of(), now.minusSeconds(30)));
		repository.save(intake("google-anna", Set.of(), now.minusSeconds(120)));

		assertThat(repository.findAllByPatientIdOrderBySubmittedAtAsc("google-anna"))
				.extracting(Intake::getSubmittedAt)
				.containsExactly(now.minusSeconds(120), now.minusSeconds(60));
	}

	@Test
	void queueListsOpenQuestionsByPosition() {
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Intake third = intake("google-anna", Set.of(), now);
		third.setQueuePosition(3);
		Intake first = intake("google-bob", Set.of(), now);
		first.setQueuePosition(1);
		Intake second = intake("google-cem", Set.of(), now);
		second.setQueuePosition(2);
		repository.saveAll(java.util.List.of(third, first, second));

		assertThat(repository.findAllByStatusOrderByQueuePositionAscSubmittedAtAsc(Intake.Status.IN_REVIEW))
				.extracting(Intake::getPatientId)
				.containsExactly("google-bob", "google-cem", "google-anna");
	}

	private static Intake intake(String patientId, Set<Symptom> symptoms, Instant submittedAt) {
		Intake intake = new Intake();
		intake.setPatientId(patientId);
		intake.setPatientName("Patient " + patientId);
		intake.setPatientEmail(patientId + "@example.com");
		intake.setComplaintArea(ComplaintArea.CHEST_BREATHING);
		intake.setDuration(ComplaintDuration.FOUR_TO_SEVEN_DAYS);
		intake.setSeverity(6);
		intake.setSymptoms(symptoms);
		intake.setTakesMedication(true);
		intake.setCurrentMedication("Inhaler");
		intake.setTriedTreatment(false);
		intake.setDescription("Coughing at night");
		intake.setStatus(Intake.Status.IN_REVIEW);
		intake.setSubmittedAt(submittedAt.truncatedTo(ChronoUnit.MICROS));
		return intake;
	}
}

package nl.carebridge.messaging.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Extra feature nr 4: an Intake Service that accepts the call but never answers (as while it starts, or hangs) must
 * not make the Messaging Service wait forever. The time limit from application.properties is shortened here to 2
 * seconds, so the test proves the limit reaches the client without waiting the real 30 seconds.
 */
@SpringBootTest(properties = "spring.http.clients.read-timeout=2s")
@Testcontainers
@Tag("integration")
class IntakeTimeoutIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	/** Accepts connections and never answers. */
	static ServerSocket silentIntake;

	@DynamicPropertySource
	static void pointAtTheSilentIntake(DynamicPropertyRegistry registry) throws Exception {
		silentIntake = new ServerSocket(0);
		registry.add("carebridge.intake.api-url", () -> "http://localhost:" + silentIntake.getLocalPort());
	}

	@AfterAll
	static void close() throws Exception {
		silentIntake.close();
	}

	@Autowired
	private IntakeClient client;

	@Test
	@Timeout(value = 60, threadMode = ThreadMode.SEPARATE_THREAD)
	void anIntakeServiceThatNeverAnswersIsGivenUpOnWithinTheTimeLimit() {
		long start = System.nanoTime();

		assertThatThrownBy(() -> client.find(UUID.randomUUID(), "Bearer user.token"))
				.isInstanceOfSatisfying(ResponseStatusException.class,
						ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
	}
}

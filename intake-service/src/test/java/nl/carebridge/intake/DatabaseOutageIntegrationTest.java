package nl.carebridge.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Extra feature nr 4: when the database stops answering (stopped on purpose on Azure, requests then hung for 40
 * seconds, and inside the service they never ended), the service gives up on it within seconds instead of waiting
 * forever. Without the time limits this test hung for more than 9 minutes; the 60-second limit makes it fail instead.
 */
@SpringBootTest(properties = "carebridge.security.gp-emails=gp@example.com")
@AutoConfigureMockMvc
@Testcontainers
@Tag("integration")
class DatabaseOutageIntegrationTest {

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	private MockMvc mockMvc;

	@Test
	@Timeout(value = 60, threadMode = ThreadMode.SEPARATE_THREAD)
	void anUnreachableDatabaseIsReportedWithinSecondsInsteadOfHanging() throws Exception {
		mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());

		// Paused: the server is still there but answers nothing, as when the database on Azure went away.
		postgres.getDockerClient().pauseContainerCmd(postgres.getContainerId()).exec();
		try {
			long start = System.nanoTime();
			mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isServiceUnavailable());
			Duration waited = Duration.ofNanos(System.nanoTime() - start);

			assertThat(waited).isLessThan(Duration.ofSeconds(15));
		}
		finally {
			postgres.getDockerClient().unpauseContainerCmd(postgres.getContainerId()).exec();
		}
	}
}

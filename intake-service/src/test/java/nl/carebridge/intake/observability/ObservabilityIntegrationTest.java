package nl.carebridge.intake.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import nl.carebridge.intake.gateway.GatewayFilter;

/**
 * User story nr 15: the running service writes structured JSON logs, a span line per request with its trace ID and
 * route, and request metrics; health checks are left out.
 */
@SpringBootTest(properties = {"carebridge.metrics.interval=PT1S", "carebridge.security.gp-emails=gp@example.com"})
@AutoConfigureMockMvc
@AutoConfigureTracing
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@Import(ObservabilityIntegrationTest.ThroughTheWebsite.class)
@Tag("integration")
class ObservabilityIntegrationTest {

	@TestConfiguration
	static class ThroughTheWebsite {

		@Bean
		MockMvcBuilderCustomizer websiteHeader() {
			return builder -> builder.defaultRequest(get("/").header(GatewayFilter.HEADER, "test-gateway-secret"));
		}
	}

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private nl.carebridge.intake.security.CurrentUserResolver currentUserResolver;

	private static List<String> linesWith(CapturedOutput output, String text) {
		return Arrays.stream(output.getOut().split("\\R")).filter(line -> line.contains(text)).toList();
	}

	private static void waitFor(CapturedOutput output, String text) throws InterruptedException {
		eventually(() -> assertThat(linesWith(output, text)).isNotEmpty());
	}

	/** Spans and metrics are written in the background, in batches: retry a check for up to 30 seconds. */
	private static void eventually(Runnable check) throws InterruptedException {
		for (int i = 0; ; i++) {
			try {
				check.run();
				return;
			}
			catch (AssertionError notYet) {
				if (i >= 300) {
					throw notYet;
				}
				Thread.sleep(100);
			}
		}
	}

	@Test
	void aRequestBecomesAStructuredSpanLineAndAMetricLine(CapturedOutput output) throws Exception {
		mockMvc.perform(get("/queue").with(jwt().jwt(token -> token.subject("google-gp").claim("name", "Dr. Jansen")
				.claim("email", "gp@example.com").claim("email_verified", true)).authorities(currentUserResolver::authorities)));
		mockMvc.perform(get("/actuator/health"));

		waitFor(output, "\"event\":\"span\"");
		waitFor(output, "\"event\":\"metric\"");

		eventually(() -> assertThat(linesWith(output, "\"event\":\"span\"")).anySatisfy(line -> assertThat(line)
				.startsWith("{").contains("\"@timestamp\"", "\"name\":\"intake-service\"", "\"uri\":\"/queue\"", "\"status\":\"200\"", "\"kind\":\"SERVER\"")
				.containsPattern("\"traceId\":\"[0-9a-f]{32}\"")));
		List<String> spans = linesWith(output, "\"event\":\"span\"");
		assertThat(spans).noneMatch(line -> line.contains("/actuator") || line.contains("security filterchain") || line.contains("metricsReporter"));
		assertThat(linesWith(output, "\"event\":\"metric\"")).anySatisfy(line -> assertThat(line)
				.contains("\"metric\":\"http.server.requests\"", "\"uri\":\"/queue\"", "\"count\":1"));
	}
}

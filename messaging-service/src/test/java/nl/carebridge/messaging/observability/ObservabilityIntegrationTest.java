package nl.carebridge.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Arrays;
import java.util.List;

import org.hamcrest.Matchers;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import nl.carebridge.messaging.client.IntakeClient;
import nl.carebridge.messaging.gateway.GatewayFilter;
import nl.carebridge.messaging.security.CurrentUserResolver;

/**
 * User story nr 15: the running service writes structured JSON logs with a span line per request, and a call to the
 * Intake Service continues the same trace, so one request can be followed across both services.
 */
@SpringBootTest(properties = "carebridge.metrics.interval=PT1S")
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
	private CurrentUserResolver currentUserResolver;

	@Autowired
	private RestClient.Builder restClientBuilder;

	@Autowired
	private Tracer tracer;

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
		mockMvc.perform(get("/appointments/free").with(jwt().jwt(token -> token.subject("account-anna").claim("name", "Anna")
				.claim("email", "anna@example.com").claim("email_verified", true)).authorities(currentUserResolver::authorities)));
		mockMvc.perform(get("/actuator/health"));

		waitFor(output, "\"uri\":\"/appointments/free\"");
		waitFor(output, "\"event\":\"metric\"");

		eventually(() -> assertThat(linesWith(output, "\"event\":\"span\"")).anySatisfy(line -> assertThat(line).startsWith("{")
				.contains("\"name\":\"messaging-service\"", "\"uri\":\"/appointments/free\"", "\"status\":\"200\"", "\"kind\":\"SERVER\""))
				.noneMatch(line -> line.contains("/actuator")));
		assertThat(output.getOut()).doesNotContain("anna@example.com");
		assertThat(linesWith(output, "\"event\":\"metric\"")).anySatisfy(line -> assertThat(line).contains("\"uri\":\"/appointments/free\""));
	}

	@Test
	void aCallToTheIntakeServiceContinuesTheSameTrace(CapturedOutput output) throws Exception {
		MockRestServiceServer intake = MockRestServiceServer.bindTo(restClientBuilder).build();
		IntakeClient client = new IntakeClient(restClientBuilder, "http://intake.test", "test-gateway-secret");
		Span parent = tracer.nextSpan().name("test request").start();
		intake.expect(requestTo("http://intake.test/me/question-ids"))
				.andExpect(header("traceparent", Matchers.startsWith("00-" + parent.context().traceId() + "-")))
				.andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

		try (Tracer.SpanInScope scope = tracer.withSpan(parent)) {
			client.myQuestionIds("Bearer token");
		}
		finally {
			parent.end();
		}

		intake.verify();
		eventually(() -> assertThat(linesWith(output, "\"kind\":\"CLIENT\"")).anySatisfy(line -> assertThat(line)
				.contains("\"traceId\":\"" + parent.context().traceId() + "\"", "\"parentSpanId\":\"" + parent.context().spanId() + "\"")));
	}
}

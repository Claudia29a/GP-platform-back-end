package nl.carebridge.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** User story nr 15: the request metrics, as the change since the last report, one structured line per route and result. */
@Tag("unit")
class MetricsReporterTest {

	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private final MetricsReporter reporter = new MetricsReporter(registry);

	private void request(String uri, String status, long millis) {
		Timer.builder("http.server.requests").tags("uri", uri, "method", "POST", "status", status, "outcome", "SUCCESS")
				.register(registry).record(Duration.ofMillis(millis));
	}

	@Test
	void reportsCountAndTimeOfEachRouteAndResult() {
		request("/intakes", "201", 100);
		request("/intakes", "201", 300);
		request("/intakes", "400", 20);

		List<Map<String, Object>> lines = reporter.collect();

		assertThat(lines).hasSize(2);
		Map<String, Object> created = lines.stream().filter(line -> "201".equals(line.get("status"))).findFirst().orElseThrow();
		assertThat(created).containsEntry("event", "metric")
				.containsEntry("metric", "http.server.requests").containsEntry("uri", "/intakes").containsEntry("method", "POST")
				.containsEntry("count", 2L).containsEntry("totalMs", 400.0);
	}

	@Test
	void reportsOnlyWhatChangedSinceTheLastReport() {
		request("/intakes", "201", 100);
		reporter.collect();

		assertThat(reporter.collect()).isEmpty();
		request("/intakes", "201", 50);
		assertThat(reporter.collect()).singleElement().satisfies(line -> assertThat(line).containsEntry("count", 1L).containsEntry("totalMs", 50.0));
	}

	@Test
	void leavesOtherMetersAndTagsOut() {
		registry.counter("jvm.gc.pause").increment();
		Timer.builder("http.server.requests").tags("uri", "/queue", "method", "GET", "status", "200", "outcome", "SUCCESS", "user", "anna")
				.register(registry).record(Duration.ofMillis(5));

		assertThat(reporter.collect()).singleElement().satisfies(line -> assertThat(line).doesNotContainKey("user"));
	}
}

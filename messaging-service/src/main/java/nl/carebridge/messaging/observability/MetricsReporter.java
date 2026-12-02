package nl.carebridge.messaging.observability;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.scheduling.annotation.Scheduled;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * User story nr 15: every minute, the request metrics as structured log lines: per route and result, how many requests
 * since the last report, their total and longest time. Business numbers (questions sent, sign-ins, bookings) are the
 * requests of their route and result. Only the tags listed here leave the service.
 */
public class MetricsReporter {

	static final List<String> METRICS = List.of("http.server.requests", "http.client.requests");
	static final List<String> ALLOWED_TAGS = List.of("uri", "method", "status", "outcome", "exception", "client.name");

	private static final Logger log = LoggerFactory.getLogger("carebridge.metrics");

	private final MeterRegistry registry;
	private final Map<Meter.Id, double[]> previous = new HashMap<>();

	public MetricsReporter(MeterRegistry registry) {
		this.registry = registry;
	}

	@Scheduled(initialDelayString = "${carebridge.metrics.interval}", fixedDelayString = "${carebridge.metrics.interval}")
	public void report() {
		for (Map<String, Object> fields : collect()) {
			LoggingEventBuilder line = log.atInfo().setMessage("metric " + fields.get("metric"));
			fields.forEach(line::addKeyValue);
			line.log();
		}
	}

	/** One line per route and result that had requests since the last call. */
	synchronized List<Map<String, Object>> collect() {
		List<Map<String, Object>> lines = new ArrayList<>();
		for (Meter meter : registry.getMeters()) {
			if (!(meter instanceof Timer timer) || !METRICS.contains(meter.getId().getName())) {
				continue;
			}
			long count = timer.count();
			double totalMs = timer.totalTime(TimeUnit.MILLISECONDS);
			double[] before = previous.getOrDefault(meter.getId(), new double[] {0, 0});
			previous.put(meter.getId(), new double[] {count, totalMs});
			long newRequests = count - (long) before[0];
			if (newRequests <= 0) {
				continue;
			}
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put("event", "metric");
			fields.put("metric", meter.getId().getName());
			for (String tag : ALLOWED_TAGS) {
				String value = meter.getId().getTag(tag);
				if (value != null) {
					fields.put(tag, value);
				}
			}
			fields.put("count", newRequests);
			fields.put("totalMs", totalMs - before[1]);
			fields.put("maxMs", timer.max(TimeUnit.MILLISECONDS));
			lines.add(fields);
		}
		return lines;
	}
}

package nl.carebridge.messaging.observability;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

/**
 * User story nr 15: writes every finished span as one structured log line, which the platform sends to Log Analytics.
 * Only the fields listed here leave the service (privacy by design): never URLs, SQL, users or other attributes.
 */
public class LogSpanExporter implements SpanExporter {

	/** Micrometer's low-cardinality tags: the route template, never the real path, and the result. */
	static final List<String> ALLOWED_ATTRIBUTES = List.of("uri", "method", "status", "outcome", "exception", "client.name");

	private static final Logger log = LoggerFactory.getLogger("carebridge.traces");

	/** The service's name comes from the log format itself (ECS field service.name). */
	static Map<String, Object> fields(SpanData span) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("event", "span");
		fields.put("traceId", span.getTraceId());
		fields.put("spanId", span.getSpanId());
		if (span.getParentSpanContext().isValid()) {
			fields.put("parentSpanId", span.getParentSpanId());
		}
		fields.put("name", span.getName());
		fields.put("kind", span.getKind().name());
		fields.put("durationMs", (span.getEndEpochNanos() - span.getStartEpochNanos()) / 1_000_000.0);
		for (String key : ALLOWED_ATTRIBUTES) {
			String value = span.getAttributes().get(AttributeKey.stringKey(key));
			if (value != null) {
				fields.put(key, value);
			}
		}
		fields.put("failed", span.getStatus().getStatusCode() == StatusCode.ERROR);
		return fields;
	}

	@Override
	public CompletableResultCode export(Collection<SpanData> spans) {
		for (SpanData span : spans) {
			LoggingEventBuilder line = log.atInfo().setMessage("span " + span.getName());
			fields(span).forEach(line::addKeyValue);
			line.log();
		}
		return CompletableResultCode.ofSuccess();
	}

	@Override
	public CompletableResultCode flush() {
		return CompletableResultCode.ofSuccess();
	}

	@Override
	public CompletableResultCode shutdown() {
		return CompletableResultCode.ofSuccess();
	}
}

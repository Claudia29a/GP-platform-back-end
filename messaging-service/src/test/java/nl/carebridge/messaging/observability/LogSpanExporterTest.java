package nl.carebridge.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.common.InstrumentationScopeInfo;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;

/** User story nr 15: every finished span becomes one structured log line, with only the fields we allow. */
@Tag("unit")
class LogSpanExporterTest {

	private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

	private static SpanData span(Attributes attributes, StatusData status) {
		return TestSpanData.builder()
				.setSpanContext(SpanContext.create(TRACE, "00f067aa0ba902b7", TraceFlags.getSampled(), TraceState.getDefault()))
				.setParentSpanContext(SpanContext.create(TRACE, "1111111111111111", TraceFlags.getSampled(), TraceState.getDefault()))
				.setName("http post /intakes").setKind(SpanKind.SERVER)
				.setStartEpochNanos(1_000_000_000L).setEndEpochNanos(1_250_000_000L)
				.setAttributes(attributes).setStatus(status).setHasEnded(true)
				.setResource(Resource.empty()).setInstrumentationScopeInfo(InstrumentationScopeInfo.empty())
				.setTotalRecordedEvents(0).setTotalRecordedLinks(0).build();
	}

	@Test
	void aSpanBecomesOneLineWithItsTraceParentAndDuration() {
		Map<String, Object> line = LogSpanExporter.fields(span(
				Attributes.of(AttributeKey.stringKey("uri"), "/intakes", AttributeKey.stringKey("method"), "POST",
						AttributeKey.stringKey("status"), "201", AttributeKey.stringKey("outcome"), "SUCCESS"),
				StatusData.unset()));

		assertThat(line).containsEntry("event", "span")
				.containsEntry("traceId", TRACE).containsEntry("spanId", "00f067aa0ba902b7").containsEntry("parentSpanId", "1111111111111111")
				.containsEntry("name", "http post /intakes").containsEntry("kind", "SERVER").containsEntry("durationMs", 250.0)
				.containsEntry("uri", "/intakes").containsEntry("method", "POST").containsEntry("status", "201").containsEntry("failed", false);
	}

	@Test
	void onlyAllowedAttributesLeaveTheService() {
		Map<String, Object> line = LogSpanExporter.fields(span(Attributes.builder()
				.put("uri", "/intakes/{id}")
				.put("http.url", "https://carebridge.test/intakes/3f1c2a4e?email=anna@example.com")
				.put("db.statement", "select * from intake where patient_email = 'anna@example.com'")
				.put("enduser.id", "account-anna")
				.build(), StatusData.unset()));

		assertThat(line).containsKey("uri").doesNotContainKeys("http.url", "db.statement", "enduser.id");
		assertThat(line.values()).noneMatch(value -> String.valueOf(value).contains("anna"));
	}

	@Test
	void aFailedSpanIsMarkedAsAnError() {
		Map<String, Object> line = LogSpanExporter.fields(span(
				Attributes.of(AttributeKey.stringKey("exception"), "IllegalStateException"), StatusData.error()));

		assertThat(line).containsEntry("failed", true).containsEntry("exception", "IllegalStateException");
	}

	@Test
	void exportingNeverFailsTheApplication() {
		assertThat(new LogSpanExporter().export(List.of(span(Attributes.empty(), StatusData.ok()))).isSuccess()).isTrue();
	}
}

package nl.carebridge.messaging.observability;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.scheduling.support.ScheduledTaskObservationContext;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationPredicate;

/**
 * User story nr 15 (ADR-016): the three pillars of observability, all as structured log lines in Log Analytics.
 * Logs carry the trace ID (Spring Boot adds it); traces are written by {@link LogSpanExporter}; request metrics by
 * {@link MetricsReporter}. Health checks are left out, so the wake-up pings do not fill the log.
 */
@Configuration
public class ObservabilityConfig {

	@Bean
	LogSpanExporter logSpanExporter() {
		return new LogSpanExporter();
	}

	@Bean
	MetricsReporter metricsReporter(MeterRegistry registry) {
		return new MetricsReporter(registry);
	}

	/**
	 * Leaves out what only adds noise: health checks (the wake-up pings), the separate steps of the security filter,
	 * and the metrics report itself. Requests, database calls, calls to other services and scheduled jobs stay.
	 */
	@Bean
	ObservationPredicate onlyUsefulObservations() {
		return (name, context) -> !(name.startsWith("spring.security.")
				|| context instanceof ServerRequestObservationContext request && request.getCarrier().getRequestURI().startsWith("/actuator")
				|| context instanceof ScheduledTaskObservationContext task && task.getTargetClass() == MetricsReporter.class);
	}
}

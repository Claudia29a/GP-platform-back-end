package nl.carebridge.messaging.appointment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * User story nr 13 TAC3 TAC4: sends the reminders shortly after the service starts and then every hour while it runs.
 * The apps sleep when nobody uses them, so a daily GitHub Actions job wakes this service in the evening (ADR-015).
 */
@Component
public class ReminderJob {

	private static final Logger log = LoggerFactory.getLogger(ReminderJob.class);

	private final AppointmentService service;

	public ReminderJob(AppointmentService service) {
		this.service = service;
	}

	@Scheduled(initialDelayString = "${carebridge.reminders.initial-delay}", fixedDelayString = "${carebridge.reminders.interval}")
	public void run() {
		int sent = service.sendReminders();
		if (sent > 0) {
			// Only the number: never to whom.
			log.info("Sent {} appointment reminder(s)", sent);
		}
	}
}

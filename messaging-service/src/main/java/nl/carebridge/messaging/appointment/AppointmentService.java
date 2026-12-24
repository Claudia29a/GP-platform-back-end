package nl.carebridge.messaging.appointment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import nl.carebridge.messaging.client.IntakeClient;
import nl.carebridge.messaging.client.IntakeClient.Question;
import nl.carebridge.messaging.encryption.DataProtection;
import nl.carebridge.messaging.model.Reply;
import nl.carebridge.messaging.repository.ReplyRepository;
import nl.carebridge.messaging.security.CurrentUser;
import nl.carebridge.messaging.service.ReplyNotifier;

/**
 * User story nr 10: patients book and cancel appointments after the GP's invitation. Whether a patient owns the
 * question is asked to the Intake Service with their own sign-in, as for replies.
 */
@Service
public class AppointmentService {

	static final String TAKEN = "This time was just taken. Please choose another.";
	/**
	 * User story nr 13: a reminder goes out once an appointment is less than this far away. Extra feature nr 4: two
	 * days, not one, because the daily wake-up on GitHub ran 6 to 20 hours late (up to 30 hours without a run); any run
	 * in the two days before the appointment now sends it.
	 */
	static final Duration REMINDER_BEFORE = Duration.ofHours(48);

	private final AppointmentRepository appointments;
	private final ReplyRepository replies;
	private final IntakeClient intakeClient;
	private final ReplyNotifier notifier;
	private final DataProtection protection;
	private final SlotCalendar calendar;
	private final Clock clock;

	public AppointmentService(AppointmentRepository appointments, ReplyRepository replies, IntakeClient intakeClient, ReplyNotifier notifier,
			DataProtection protection, SlotCalendar calendar, Clock clock) {
		this.appointments = appointments;
		this.replies = replies;
		this.intakeClient = intakeClient;
		this.notifier = notifier;
		this.protection = protection;
		this.calendar = calendar;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<Instant> free() {
		return calendar.free(appointments.bookedFrom(calendar.earliest()));
	}

	/** One appointment per invitation and per time; the database decides when two patients pick a time together. */
	@Transactional
	public Appointment book(UUID replyId, Instant start, CurrentUser patient, String authorization) {
		Reply invitation = replies.findById(replyId).filter(Reply::isAppointment)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No invitation to make an appointment was found."));
		Question question = intakeClient.find(invitation.getIntakeId(), authorization)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No invitation to make an appointment was found."));
		if (appointments.findByReplyId(replyId).isPresent()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "You already have an appointment for this invitation.");
		}
		if (!calendar.isOffered(start)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This time cannot be booked. Please choose one of the free times.");
		}
		Appointment appointment;
		Instant now = Instant.now(clock);
		Appointment booking = new Appointment(replyId, invitation.getIntakeId(), protection.hash(patient.id()), question.patientName(), start, now);
		booking.setPatientEmail(question.patientEmail());
		// Less than two days ahead, the confirmation is the reminder.
		booking.setReminderSentAt(soon(start, now) ? now : null);
		try {
			appointment = appointments.saveAndFlush(booking);
		}
		catch (DataIntegrityViolationException taken) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, TAKEN);
		}
		notifier.appointmentBooked(question, calendar.dayLabel(start), calendar.timeLabel(start));
		return appointment;
	}

	/**
	 * The patient who booked, or staff (User story nr 13), and only before the appointment starts; the time is free
	 * again straight away.
	 */
	@Transactional
	public void cancel(UUID id, CurrentUser user, String authorization) {
		Appointment appointment = appointments.findById(id)
				.filter(found -> user.isStaff() || found.getPatientHash().equals(protection.hash(user.id())))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found."));
		if (!appointment.getStartsAt().isAfter(Instant.now(clock))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This appointment has already started and can no longer be cancelled.");
		}
		appointments.delete(appointment);
		String day = calendar.dayLabel(appointment.getStartsAt());
		String time = calendar.timeLabel(appointment.getStartsAt());
		if (user.isStaff()) {
			if (appointment.getPatientEmail() != null) {
				notifier.appointmentCancelledByPractice(appointment.getPatientEmail(), appointment.getIntakeId(), day, time);
			}
			return;
		}
		intakeClient.find(appointment.getIntakeId(), authorization).ifPresent(question -> notifier.appointmentCancelled(question, day, time));
	}

	/** User story nr 13: staff move an appointment to another free time; the patient gets an email and a new reminder. */
	@Transactional
	public Appointment move(UUID id, Instant start, CurrentUser staff) {
		if (!staff.isStaff()) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the practice can move an appointment.");
		}
		Appointment appointment = appointments.findById(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Appointment not found."));
		if (!calendar.isOffered(start)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This time cannot be booked. Please choose one of the free times.");
		}
		Instant old = appointment.getStartsAt();
		Instant now = Instant.now(clock);
		appointment.setStartsAt(start);
		appointment.setReminderSentAt(soon(start, now) ? now : null);
		Appointment moved;
		try {
			moved = appointments.saveAndFlush(appointment);
		}
		catch (DataIntegrityViolationException taken) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, TAKEN);
		}
		if (moved.getPatientEmail() != null) {
			notifier.appointmentMoved(moved.getPatientEmail(), moved.getIntakeId(), calendar.dayLabel(old), calendar.timeLabel(old),
					calendar.dayLabel(start), calendar.timeLabel(start));
		}
		return moved;
	}

	/** User story nr 13: after an email change, the appointments use the new, verified address from the token. */
	@Transactional
	public void updateMyEmail(CurrentUser patient) {
		appointments.findAllByPatientHash(protection.hash(patient.id())).forEach(appointment -> appointment.setPatientEmail(patient.email()));
	}

	/**
	 * User story nr 13: one reminder for every appointment that starts within two days and has none yet. A failed email
	 * is not marked, so it is tried again on the next run. Returns how many were sent.
	 */
	@Transactional
	public int sendReminders() {
		Instant now = Instant.now(clock);
		int sent = 0;
		for (Appointment appointment : appointments.findDueForReminder(now, now.plus(REMINDER_BEFORE))) {
			if (notifier.appointmentReminder(appointment.getPatientEmail(), appointment.getIntakeId(),
					calendar.dayLabel(appointment.getStartsAt()), calendar.timeLabel(appointment.getStartsAt()))) {
				appointment.setReminderSentAt(now);
				sent++;
			}
		}
		return sent;
	}

	private static boolean soon(Instant start, Instant now) {
		return !start.isAfter(now.plus(REMINDER_BEFORE));
	}

	/** The practice's list of one day, in the practice's time zone. */
	@Transactional(readOnly = true)
	public List<Appointment> onDay(LocalDate day) {
		return appointments.findAllByStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAtAsc(calendar.dayStart(day),
				calendar.dayStart(day.plusDays(1)));
	}
}

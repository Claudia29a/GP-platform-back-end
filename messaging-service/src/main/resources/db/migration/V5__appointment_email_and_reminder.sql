-- User story nr 13: the practice's changes and the reminder are sent without a signed-in patient, so the appointment
-- keeps the patient's email address itself, encrypted. reminder_sent_at makes sure a reminder goes out only once.
ALTER TABLE appointment
    ADD COLUMN patient_email     TEXT,
    ADD COLUMN reminder_sent_at  TIMESTAMPTZ;

CREATE INDEX idx_appointment_reminder ON appointment (starts_at) WHERE reminder_sent_at IS NULL;

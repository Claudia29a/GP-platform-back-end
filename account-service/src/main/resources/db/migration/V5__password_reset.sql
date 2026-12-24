-- User story nr 12: "Forgot your password?". Only a hash of the emailed code is stored.
ALTER TABLE account
    ADD COLUMN password_reset_code_hash   VARCHAR(64),
    ADD COLUMN password_reset_expires_at  TIMESTAMPTZ,
    ADD COLUMN password_reset_attempts    INTEGER NOT NULL DEFAULT 0;

-- User story nr 11: changing the email address. The new address waits here, encrypted, until the code sent to it
-- is typed in; only a hash of that code is stored.
ALTER TABLE account
    ADD COLUMN pending_email            TEXT,
    ADD COLUMN email_change_code_hash   VARCHAR(64),
    ADD COLUMN email_change_expires_at  TIMESTAMPTZ,
    ADD COLUMN email_change_attempts    INTEGER NOT NULL DEFAULT 0;

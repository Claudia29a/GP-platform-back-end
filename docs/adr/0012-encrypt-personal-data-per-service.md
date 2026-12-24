# ADR-012 Encrypt personal data in every service, with its own key

**Status:** Accepted on 4 November 2026.

## Context

CareBridge stores health questions, names and email addresses. GDPR asks for appropriate protection of health data, and my teacher asked for the data to be protected in the database itself. A database backup, a leaked copy or someone with database access should not be able to read it. At the same time the services must still find data, for example all questions of one patient or an account by its email address.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| Only the encryption the managed database offers at rest | No code | Anyone with database access still reads everything in plain text |
| Encrypt personal fields in the application, one key per service | A copy of a database is unreadable without that service's key; one leaked key exposes one service only | Encrypted fields cannot be searched or sorted in SQL; keys must be kept safe and backed up |
| Hash everything | Cannot be reversed | The practice must read the questions, so most data cannot be hashed |

## Decision

Each service encrypts its personal data in the application with **AES-256-GCM** before it reaches the database, using its own key (`INTAKE_DATA_KEY`, `ACCOUNT_DATA_KEY`, `MESSAGING_DATA_KEY`), through JPA converters, so the rest of the code works with plain values. Values the services must **look up** (a patient's ID, an email address) are stored as a keyed **HMAC-SHA-256 hash** next to the encrypted value. Passwords stay BCrypt hashes (ADR-010). Existing data was encrypted by Flyway Java migrations. The keys are secrets in Azure with a backup outside Azure; without a key, that service's data cannot be read.

## Consequences

A stolen database copy shows only ciphertext and hashes. Searching and sorting on encrypted fields is not possible in SQL, so the services sort on plain technical fields (times, positions, scores) and look up people through hashes. Losing a key means losing that service's data, which is why the keys are backed up. Every new personal field must use a converter; the code review and the tests that read raw rows check this.

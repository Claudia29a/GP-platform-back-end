# ADR-014 Appointments in the Messaging Service

**Status:** Accepted on 23 November 2026. Supersedes the Appointment Service of ADR-004.

## Context

ADR-004 planned a third service, the Appointment Service, with single-use link tokens that the GP's reply would contain. When this was built (user stories 9 and 10), the invitation to make an appointment turned out to be part of the GP's reply, which the Messaging Service already owns. A fourth Azure app and database would not fit the €0 budget, and a secret token in an email can be forwarded or leaked.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| A separate Appointment Service with link tokens (ADR-004) | Clear boundary; booking scales on its own | One more app, database, pipeline and secret; the token in the email is a credential that can leak |
| Appointments in the Messaging Service, tied to the reply that invites the patient | Uses the existing service and database; only the signed-in patient who owns the question can book, so no token is needed | The Messaging Service grows |

## Decision

Appointments are part of the **Messaging Service**, in their own package, table and endpoints. The GP ticks "Invite the patient to make an appointment" on a reply; the link opens CareBridge's booking page for that invitation, or a practice's own booking system when `APPOINTMENT_URL` is set. Free times come from the opening hours in the settings. The database allows one appointment per start time and per invitation, and deletes it together with its reply.

## Consequences

No extra service or secret token, and booking needs a signed-in patient, which is safer. The Messaging Service now has two capabilities, messages and appointments; because appointments already have their own package, table and endpoints, they can be moved to their own service later if booking needs its own scaling or team.

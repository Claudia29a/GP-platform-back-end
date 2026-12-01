# ADR-011 Email through SMTP with Brevo, and email verification

**Status:** Accepted on 11 November 2026. Settles the "email provider" decision that SAD v2 deferred to increment 4; completes ADR-010 (email verification).

## Context

Two features need to send email: the 6-digit code that proves an email address belongs to the person who signs up (my load test showed a script could create thousands of fake accounts), and the message to a patient that the GP has replied. CareBridge has a €0 budget, so the provider must be free for a small number of emails. Tests must never send real emails, and the provider must be replaceable without code changes.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| A provider's own HTTP API (for example SendGrid or Mailgun) | Delivery reports, templates | Ties the code to one provider's library; free tiers are small or need a credit card |
| Plain SMTP to a provider with a free plan (Brevo) | Spring's standard mail support; any SMTP provider can replace it by changing settings; free plan sends 300 emails a day | Fewer delivery reports than an API |
| Azure Communication Services email | Same cloud as the apps | Costs money per email and needs a verified domain |

## Decision

Email is sent over **SMTP**, with the server, port, user, password and sender address as settings (`MAIL_*`) and the password as a secret. On Azure this is **Brevo's** free plan; locally and in the pipeline it is **Mailpit**, a test mail server that catches every email so the end-to-end tests can read it.

- **Email verification:** a new account starts unverified. The Account Service creates a random 6-digit code, stores only a keyed hash of it, and emails it. The code works for 15 minutes and 5 tries; a new code can be asked once a minute and 5 times an hour. Until the address is verified, the user can sign in but cannot send a question (the Intake Service checks the `email_verified` claim, so this cannot be bypassed). Google users need no code.
- **Abuse limits:** at most 5 sign-ups per hour per IP address, a domain without mail servers (MX record) is refused, and accounts that are not verified within 24 hours are deleted.
- **What an email may contain:** codes, links and dates only, never health details or the GP's reply. If sending fails, what the user did is still stored and the log never contains the code or the address.

## Consequences

Sign-up now proves the address is real, which the doctor's reply needs. The provider can be swapped by changing settings. Brevo is a processor of the patient's email address, so it is named on the privacy page and in the GDPR checklist. The free plan's daily limit is enough for a student project, but a real practice would need a paid plan.

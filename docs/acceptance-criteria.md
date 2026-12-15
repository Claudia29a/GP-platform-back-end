# Acceptance criteria and their proof

Every criterion from the user stories, and what proves it.

**Numbering:** "Story 1" to "Story 12" below use this file's older numbering; from "User story nr 8" on, the numbers are those of the User Story document and of the commit messages. Stories 1 to 5 are the same in both. Story 7 here is user story 6 (email verification) and Story 12 here is user story 7 (the doctor replies). Stories 6, 8, 9, 10 and 11 here (privacy and consent, my data and the access log, stricter sign-up, faster start, GDPR leftovers) are quality and GDPR work without a number in the User Story document.

**How the pipeline proves them:** on every push and pull request, the pipelines run the automated tests, then start the whole platform and run the end-to-end tests in a real browser. The deploy job only runs when everything passed. Each run page on GitHub shows an acceptance report, and the full report is attached to the run as `e2e-report`.

**Kinds of proof:** `e2e` real browser, services and database · `api` HTTP and security layer · `component` an Angular page · `unit` one class · `integration` real PostgreSQL · `manual` checked by hand, with the reason.

End-to-end tests are in `e2e/` in the front-end repository, named after their criterion, for example `Story 4 AC4`.

## Story 1: submit a question

| Criterion | Proof |
| --- | --- |
| AC1, AC2 type and submit | `e2e` Story 1 AC1 AC2 |
| AC3 see it is in review | `e2e` Story 1 AC3 |
| TAC1 authenticated POST | `e2e` Story 1 AC1 AC2 · `unit` intake.service.spec, auth.interceptor.spec |
| TAC2 back end checks input | `e2e` Story 1 TAC2 · `unit` SubmitIntakeRequestTest |
| TAC3 saved with ID, patient, time, "In review" | `e2e` Story 1 AC3 · `unit` IntakeServiceTest · `integration` IntakeRepositoryTest |
| TAC4 patient ID from the token | `api` IntakeControllerTest (patientSubmitsQuestionAsThemselves) |
| TAC5 read one, list oldest first | `e2e` Story 1 TAC5 |
| TAC6 no XSS or SQL injection | `e2e` Story 1 TAC6 (XSS). SQL goes through JPA with parameters; there is no separate attack test. |
| TAC7 tests for submit, empty, 401 | `e2e` Story 1 AC1 AC2, TAC2, TAC7 |

## Story 2: sign-in and roles

| Criterion | Proof |
| --- | --- |
| AC1 sign in with Google, sign out | `manual` Google blocks automated sign-in · `e2e` Story 2 AC1 (sign-out, with an email account) |
| AC2 roles from the staff lists | `e2e` Story 2 AC2 (three tests) · `unit` CurrentUserResolverTest |
| AC3 own questions, staff see all | `e2e` Story 2 AC3 |
| AC4 nothing without sign-in | `e2e` Story 2 AC4 |
| TAC1 Google, no password received | `manual` · design in ADR-006 |
| TAC2 token checks, 401 | `e2e` Story 2 TAC2 · `unit` GoogleTokenValidatorsTest, IssuerRoutingJwtDecoderTest |
| TAC3 role decided on the server | `e2e` Story 2 TAC3 · `unit` CurrentUserResolverTest |
| TAC4 role and ownership per endpoint | `e2e` Story 2 TAC4 · `api` QueueControllerTest, IntakeControllerTest · `unit` IntakeServiceTest |
| TAC5 protected routes | `e2e` Story 2 TAC5 · `unit` auth.guards.spec |
| TAC6 sign-out clears the session | `e2e` Story 2 AC1 · `unit` auth.service.spec · `manual` the account chooser appears |
| TAC7 secrets outside the code, HTTPS | `manual` docs/configuration.md lists every secret; the live site redirects HTTP to HTTPS |
| TAC8 the listed automated tests | `e2e` Story 2 AC2, AC4, TAC2, TAC4 · `unit` GoogleTokenValidatorsTest (expired token) |

## Story 3: structured question form

| Criterion | Proof |
| --- | --- |
| AC1, AC2, AC6 answers reach patient and practice | `e2e` Story 3 AC1 AC2 AC6 |
| AC3 yes needs text | `e2e` Story 3 AC3 |
| AC4 Other needs text | `e2e` Story 3 AC4 |
| AC5 nothing sent while incomplete | `e2e` Story 3 AC5 · `component` intake-form.spec |
| TAC1 fixed data model | `integration` IntakeRepositoryTest |
| TAC2 400 with an error per field | `e2e` Story 3 TAC2 · `api` IntakeControllerTest · `unit` SubmitIntakeRequestTest |
| TAC3 conditional rules, text ignored after no | `e2e` Story 3 TAC3 · `unit` IntakeServiceTest |
| TAC4 errors linked, focus moves | `e2e` Story 3 TAC4 · `component` intake-form.spec |
| TAC5 all answers stored and returned | `e2e` Story 3 AC1 AC2 AC6 |
| TAC6 the listed automated tests | `unit` SubmitIntakeRequestTest · `e2e` Story 3 AC5, TAC3 |

## Story 4: severity queue

| Criterion | Proof |
| --- | --- |
| AC1 score from 0 to 100 | `e2e` Story 4 AC1 AC2 · `unit` SeverityCalculatorTest |
| AC2 highest score first | `e2e` Story 4 AC1 AC2 |
| AC3 change the order, saved | `e2e` Story 4 AC3 (arrows) · `manual` dragging |
| AC4 never above a question moved by hand | `e2e` Story 4 AC4 · `unit` QueueServiceTest |
| AC5 refresh every 30 seconds and by button | `e2e` Story 4 AC5 (button) · `component` queue-list.spec (30 seconds) |
| AC6 patients see no queue or score | `e2e` Story 4 AC6 TAC9, Story 2 TAC5 |
| TAC1 score on the server, saved | `unit` IntakeServiceTest, SeverityCalculatorTest |
| TAC2 scoring has its own tests | `unit` SeverityCalculatorTest. The lowest possible score is 6, not 0, because the scale starts at 1. |
| TAC3 GET /queue, staff only | `e2e` Story 4 AC1 AC2, Story 2 TAC4 · `api` QueueControllerTest |
| TAC4 order and flag stored | `e2e` Story 4 AC3 · `unit` QueueServiceTest · `integration` IntakeRepositoryTest |
| TAC5 new question below moved ones | `e2e` Story 4 AC4 · `unit` QueueServiceTest |
| TAC6 two people at once | `integration` QueueConcurrencyIntegrationTest |
| TAC7 polling, stops when leaving | `component` queue-list.spec |
| TAC8 arrows and keyboard | `e2e` Story 4 TAC8 |
| TAC9 score never sent to patients | `e2e` Story 4 AC6 TAC9 · `api` IntakeControllerTest |

## Story 5: sign-in with email and password

| Criterion | Proof |
| --- | --- |
| AC1, AC2 create an account, rules shown | `e2e` Story 5 AC1 AC2 · `component` sign-in.spec |
| AC3 sign in as a patient | `e2e` Story 5 AC3 |
| AC4 clear message, nothing revealed | `e2e` Story 5 AC4 (four tests) · `unit` AccountServiceTest |
| AC5 locked after wrong passwords | `e2e` Story 5 AC5 · `unit` AccountServiceTest |
| AC6 Google still works | `manual` Google blocks automated sign-in · `e2e` settings test (client ID reaches Google's script) |
| TAC1 POST /accounts and /login | `e2e` Story 5 AC1 AC2, AC3 · `unit` account-api.service.spec |
| TAC2 back end checks input, 409 | `e2e` Story 5 TAC2 · `unit` RegisterRequestTest |
| TAC3 only a BCrypt hash | `unit` AccountServiceTest · `integration` AccountServiceIntegrationTest |
| TAC4 signed token, same 401, lock-out | `e2e` Story 5 AC4, AC5 · `unit` TokenServiceTest, AccountServiceTest |
| TAC5 public key, forged tokens refused | `e2e` Story 5 TAC5 · `integration` AccountServiceIntegrationTest · `unit` IssuerRoutingJwtDecoderTest |
| TAC6 identity from the token, staff need a verified address | `e2e` Story 5 TAC6 · `unit` CurrentUserResolverTest |
| TAC7 the listed automated tests | `e2e` Story 5 AC1 AC2, AC3, AC4, AC5, TAC2, TAC5 · `component` sign-in.spec |

## Story 6: privacy and consent

| Criterion | Proof |
| --- | --- |
| AC1 popup after signing in explains what happens and that the data is safe | `e2e` Story 6 AC1 · `component` privacy-consent.spec |
| AC2 Allow is remembered, and a question can be sent | `e2e` Story 6 AC2 · `unit` PrivacyConsentServiceTest |
| AC3 Do not allow signs out with an explanation | `e2e` Story 6 AC3 · `component` sign-in.spec |
| AC4 privacy page without signing in | `e2e` Story 6 AC4 · `component` privacy-page.spec |
| AC5 permission can be withdrawn | `e2e` Story 6 AC5 · `api` PrivacyConsentControllerTest |
| AC6 staff are not asked | `e2e` Story 6 AC6 · `unit` PrivacyConsentServiceTest |
| TAC1 back end refuses a question without permission | `e2e` Story 6 TAC1 · `unit` IntakeServiceTest |
| TAC2 database shows no answers, names or email addresses | `e2e` Story 6 TAC2 · `integration` IntakeRepositoryTest, AccountServiceIntegrationTest |
| TAC3 existing data is converted, nothing is lost | `integration` EncryptionMigrationIntegrationTest (both services) |
| TAC4 changed data or a wrong key is refused | `unit` DataProtectionTest (both services) |

## Story 7: email verification

Test types were chosen with the story, before the code was written.

| Criterion | Proof |
| --- | --- |
| AC1 after sign-up, the user is asked for the code | `e2e` Story 7 AC1 · `component` verify-email.spec |
| AC2 the emailed code confirms the address | `e2e` Story 7 AC2 · `api` AccountControllerTest · `integration` AccountServiceIntegrationTest |
| AC3 wrong code, new code and waiting get clear messages | `e2e` Story 7 AC3 · `component` verify-email.spec · `unit` VerificationServiceTest, account-api.service.spec |
| AC4 no question before the address is confirmed | `e2e` Story 7 AC4 TAC4 · `unit` auth.guards.spec |
| AC5 too many accounts from one device are refused | `e2e` Story 7 AC5 TAC5 · `component` sign-in.spec · `api` AccountControllerTest |
| AC6 Google users get no code | `unit` CurrentUserResolverTest, auth.guards.spec. Not `e2e`: the tests cannot sign in with a real Google account. |
| TAC1 random code, only a hash stored, expires after 15 minutes | `unit` VerificationServiceTest · `integration` AccountServiceIntegrationTest |
| TAC2 verify answers; 5 wrong tries; a code works once | `e2e` Story 7 TAC2 · `unit` VerificationServiceTest |
| TAC3 new code limits; nothing revealed for an unknown address | `e2e` Story 7 TAC3 · `unit` VerificationServiceTest |
| TAC4 the token says whether the address is verified; the Intake Service refuses otherwise | `e2e` Story 7 AC4 TAC4 · `api` IntakeControllerTest · `unit` CurrentUserResolverTest |
| TAC5 5 sign-ups an hour per IP, read from the platform's proxies | `e2e` Story 7 AC5 TAC5 · `unit` SignUpLimiterTest, ClientAddressTest |
| TAC6 SMTP settings, no health data, sending failure does not block | `unit` CodeMailerTest |
| TAC7 tests never send real email | `e2e` all, through Mailpit in `docker-compose.yml` |
| TAC8 the privacy page names the email service | `component` privacy-page.spec |

## Story 8: my data and the access log

Test types were chosen with the story, before the code was written.

| Criterion | Proof |
| --- | --- |
| AC1 My data shows details, permission and questions | `e2e` Story 8 AC1 · `component` my-data.spec · `unit` MyDataServiceTest, my-data.service.spec |
| AC2 download everything as one file | `e2e` Story 8 AC2 · `component` my-data.spec |
| AC3 delete after confirming; signed out with a message | `e2e` Story 8 AC3 · `component` my-data.spec, sign-in.spec · `unit` my-data.service.spec |
| AC4 opening a question is recorded | `e2e` Story 8 AC4 AC5 AC6 · `unit` AccessLogServiceTest, IntakeServiceTest |
| AC5 the GP sees who opened a question | `e2e` Story 8 AC4 AC5 AC6 · `component` intake-detail.spec |
| AC6 the download includes who opened the questions | `e2e` Story 8 AC4 AC5 AC6 · `unit` MyDataServiceTest |
| TAC1 own data only, from the token | `e2e` Story 8 TAC1 TAC4 · `api` MyDataControllerTest, AccountControllerTest · `unit` OwnTokensTest |
| TAC2 delete questions, permission and account; the queue closes up under the lock | `unit` MyDataServiceTest, QueueServiceTest, AccountServiceTest · `api` MyDataControllerTest · `integration` IntakeRepositoryTest, AccountServiceIntegrationTest |
| TAC3 staff name encrypted, ID hashed, log kept after deletion | `unit` AccessLogServiceTest · `integration` IntakeRepositoryTest |
| TAC4 only the GP reads the access log | `e2e` Story 8 TAC1 TAC4 · `api` MyDataControllerTest |
| TAC5 privacy page and checklist describe these rights | `component` privacy-page.spec |

## Story 9: stricter sign-up

Test types were chosen with the story, before the code was written.

| Criterion | Proof |
| --- | --- |
| AC1 an address whose domain cannot receive email is refused, with a message | `e2e` Story 9 AC1 · `component` sign-in.spec · `unit` MailDomainCheckerTest, account-api.service.spec · `api` AccountControllerTest |
| AC2 real mail domains can still sign up | `unit` MailDomainCheckerTest · `integration` DnsDomainResolverIntegrationTest |
| AC3 unconfirmed accounts are deleted after 24 hours; the address can sign up again | `e2e` Story 9 AC3 TAC3 · `unit` UnconfirmedAccountCleanerTest · `integration` AccountServiceIntegrationTest |
| AC4 the code screen and privacy page say so | `component` verify-email.spec, privacy-page.spec |
| TAC1 MX lookup; no domain, no MX and no address, or "MX 0 ." gives 422 | `unit` MailDomainCheckerTest · `integration` DnsDomainResolverIntegrationTest |
| TAC2 DNS not answering allows the sign-up | `unit` MailDomainCheckerTest |
| TAC3 the clean-up runs at start-up and every hour; confirmed accounts stay | `e2e` Story 9 TAC3 · `integration` AccountServiceIntegrationTest |
| TAC4 test domains are only skipped when the setting lists them | `unit` MailDomainCheckerTest |

## Story 10: faster start

Test types were chosen with the story, before the code was written. Start-up time was measured before and after,
locally with the same half CPU and 1 GB as on Azure (`Started … in … seconds`, three runs each):

| Service | Before | Class data sharing | Plus the quick compiler only |
| --- | --- | --- | --- |
| Account Service | 19.0 s | 10.5 s | 5.6 s |
| Intake Service | 17.2 s | 8.9 s | 4.3 s |

A sign-in stays as fast with the quick compiler only (median 0.11 s in both cases). On Azure, before the change, the
first sign-in right after starting took 26.8 s; after the change it takes 5.6 s. The start-up itself went from
27–29 s to 7.3–7.9 s.

| Criterion | Proof |
| --- | --- |
| AC1 the services start faster | `manual` measurement above, in the pipeline every image build makes the class archive |
| AC2 opening the sign-in page wakes both services at once | `e2e` Story 10 AC2 · `unit` wake-up.service.spec · `component` sign-in.spec |
| AC3 a long sign-in explains that CareBridge is starting | `component` sign-in.spec |
| TAC1 the class archive is made in the image with made-up settings, without a database | every Docker build; a failing practice start fails the build |
| TAC2 a service that cannot be woken shows no error; signing in shows the real message | `unit` wake-up.service.spec |

## Story 11: GDPR leftovers

Test types were chosen with the story, before the code was written.

| Criterion | Proof |
| --- | --- |
| AC1 questions older than 6 months are deleted; the queue closes up | `unit` QuestionCleanerTest · `integration` IntakeRepositoryTest |
| AC2 an email account corrects its name; empty and too-long names get a message | `e2e` Story 11 AC2 TAC3 · `component` my-data.spec · `api` MyDataControllerTest, AccountControllerTest |
| AC3 nothing loads from Google until the user chooses Google | `e2e` Story 11 AC3 · `component` sign-in.spec |
| AC4 a Content Security Policy, and every page works with it | `e2e` Story 11 AC4 |
| AC5 the services refuse requests that do not come through the website | `e2e` Story 11 AC5 TAC2 · `unit` GatewayFilterTest (both services) |
| TAC1 retention is a setting; the access log stays | `unit` QuestionCleanerTest |
| TAC2 secret header from nginx, checked in constant time; health checks and the public key stay open | `unit` GatewayFilterTest · `e2e` Story 11 AC5 TAC2 |
| TAC3 renaming updates the account and the questions, with a new token | `unit` MyDataServiceTest, AccountServiceTest, my-data.service.spec · `integration` IntakeRepositoryTest |
| TAC4 privacy page, checklist and settings document updated | `component` privacy-page.spec |

## Story 12: the doctor replies

Test types were chosen with the story, before the code was written. The replies live in a separate Messaging
Service with its own database (SAD v2).

| Criterion | Proof |
| --- | --- |
| AC1 the GP writes a reply; an empty one gets a message | `e2e` Story 12 AC1 AC2 AC3 · `component` intake-detail.spec · `api` ReplyControllerTest |
| AC2 the patient sees the reply on their question | `e2e` Story 12 AC1 AC2 AC3 · `component` intake-detail.spec |
| AC3 the patient gets an email without health details | `e2e` Story 12 AC1 AC2 AC3 · `unit` ReplyNotifierTest |
| AC4 only the GP replies; patients read only their own replies | `e2e` Story 12 AC4 · `api` ReplyControllerTest · `unit` ReplyServiceTest |
| TAC1 own service and database; replies stored encrypted | `integration` ReplyRepositoryTest |
| TAC2 access asked to the Intake Service with the user's token, not counted as opening the question | `unit` IntakeClientTest, ReplyServiceTest, IntakeServiceTest · `api` IntakeControllerTest |
| TAC3 a failed email does not lose the reply | `unit` ReplyNotifierTest |
| AC5 a patient who deletes their account also deletes the replies; My data shows and downloads them | `e2e` Story 12 TAC4 · `component` my-data.spec · `unit` my-data.service.spec, ReplyServiceTest · `api` MyRepliesControllerTest, MyDataControllerTest |
| TAC4 replies are deleted with their question: with the account, and 6 months after the question was sent | `e2e` Story 12 TAC4 · `unit` ReplyCleanerTest · `integration` ReplyRepositoryTest |

## User story nr 8: the GP view

From here on, story numbers follow the User Story document, and every commit starts with `user story nr <n>`.
Risk class A (BDTM): damage high, because a GP could miss an important detail; chance medium. Test types were
chosen with the story, before the code was written. No warning signs are shown: CareBridge does not decide what is
medically alarming, the urgency comes from the existing score.

| Criterion | Proof |
| --- | --- |
| AC1 the queue shows every question in the same fixed pattern, with only the first line of the question | `e2e` User story 8 AC1 · `component` queue-list.spec · `unit` queue.model.spec |
| AC2 staff see a summary at the top of the question page, then the question and the reply box | `e2e` User story 8 AC2 AC3, User story 8 AC2 · `component` intake-detail.spec |
| AC3 the other details are folded under "Full details" and open with a click or the keyboard | `e2e` User story 8 AC2 AC3 · `component` intake-detail.spec |
| AC4 nothing is lost; staff can still reach every answer | `component` intake-detail.spec · `e2e` Story 3 AC1 AC2 AC6 |
| AC5 the patient's page stays the same | `e2e` User story 8 AC5 · `component` intake-detail.spec |
| TAC1 `GET /queue` also returns the ticked symptoms, in form order; still staff only | `api` QueueControllerTest · `integration` QueueSymptomsIntegrationTest |
| TAC2 the folded part is the browser's own details element, so keyboard and screen readers work | `e2e` User story 8 AC2 AC3 · `component` intake-detail.spec |
| TAC3 the summary uses the existing answer labels | `unit` queue.model.spec · `component` queue-list.spec |
| TAC4 opening the page is still logged once | `unit` IntakeServiceTest · `e2e` Story 8 AC4 AC5 AC6 (the older "my data and the access log" story); the page only changed its layout |

## User story nr 9: the appointment link in the doctor's email

Risk class B (BDTM): damage medium, because a patient who needs care could miss the invitation or get a wrong link;
chance medium. Letting the GP type a link would make the damage high, so the link comes from the settings
(`APPOINTMENT_URL`) and the GP only ticks a box. Without a practice booking system, the link goes to CareBridge's
own simple appointment page.

| Criterion | Proof |
| --- | --- |
| AC1 the GP can tick "Invite the patient to make an appointment"; it is off at first | `e2e` User story nr 9 AC1 AC2 AC4 · `component` intake-detail.spec |
| AC2 with the tick, the email links to the booking page, still without health details | `e2e` User story nr 9 AC1 AC2 AC4 · `unit` ReplyNotifierTest |
| AC3 without the tick, the email is as before | `e2e` User story nr 9 AC3 · `unit` ReplyNotifierTest |
| AC4 the patient sees the invitation with a button to the booking page under that reply | `e2e` User story nr 9 AC1 AC2 AC4 · `component` intake-detail.spec, appointment-page.spec |
| AC5 only the GP can send an invitation | `e2e` User story nr 9 AC5 TAC3 · `api` ReplyControllerTest |
| TAC1 the invitation is stored encrypted with the reply; My data shows it | `integration` ReplyRepositoryTest · `unit` ReplyServiceTest · `api` MyRepliesControllerTest · `component` my-data.spec · `e2e` User story nr 9 TAC1 |
| TAC2 the booking link is a setting; only https (http only for localhost), otherwise no start | `unit` AppointmentLinkTest |
| TAC3 a link sent with the reply is ignored | `api` ReplyControllerTest · `e2e` User story nr 9 AC5 TAC3 · `unit` reply.service.spec |
| TAC4 a failed email keeps the reply and the invitation | `unit` ReplyServiceTest, ReplyNotifierTest |

## User story nr 10: book an appointment

Risk class A (BDTM): damage high, because a double booking or a patient who wrongly thinks they have an appointment
could delay care; chance high, because of new logic, time zones and two patients booking at the same moment. The
appointments live in the Messaging Service, which already keeps the invitation. The opening hours are settings.

| Criterion | Proof |
| --- | --- |
| AC1 the button opens the free times of the next 14 days, from tomorrow, by day | `e2e` User story nr 10 AC1 AC2 AC5 · `component` appointment-page.spec · `unit` SlotCalendarTest |
| AC2 the patient picks and confirms a time and sees it on the question | `e2e` User story nr 10 AC1 AC2 AC5 · `component` appointment-page.spec, intake-detail.spec · `api` AppointmentControllerTest |
| AC3 a taken time is not offered; of two patients picking the same time only one gets it, with a clear message | `e2e` User story nr 10 AC3 · `integration` AppointmentConcurrencyIntegrationTest, AppointmentRepositoryTest · `unit` AppointmentServiceTest · `component` appointment-page.spec |
| AC4 the patient cancels until it starts; the time is free again | `e2e` User story nr 10 AC4 AC5 · `component` intake-detail.spec · `api` AppointmentControllerTest · `unit` AppointmentServiceTest |
| AC5 emails confirm the booking and the cancellation, without health details | `e2e` User story nr 10 AC1 AC2 AC5, AC4 AC5 · `unit` ReplyNotifierTest |
| AC6 staff see the time on the question and a list per day | `e2e` User story nr 10 AC6 · `component` intake-detail.spec, appointments-list.spec · `api` AppointmentControllerTest |
| AC7 only the invited patient books, once per invitation, never staff | `e2e` User story nr 10 AC7 · `api` AppointmentControllerTest · `unit` AppointmentServiceTest |
| AC8 My data shows the appointment; deleting the account or the 6-month clean-up deletes it | `e2e` User story nr 10 AC8 · `integration` AppointmentRepositoryTest · `component` my-data.spec |
| TAC1 opening hours, slot length, window and time zone are settings; times stored in UTC, summer time correct | `unit` SlotCalendarTest |
| TAC2 free times are calculated on the server; other times give 400 | `unit` SlotCalendarTest, AppointmentServiceTest |
| TAC3 the database never allows the same time twice; the loser gets 409 | `integration` AppointmentRepositoryTest, AppointmentConcurrencyIntegrationTest |
| TAC4 stored in the Messaging Service (V4), linked to the invitation; name encrypted, account ID hashed | `integration` AppointmentRepositoryTest · `unit` AppointmentServiceTest |
| TAC5 who may call which endpoint | `api` AppointmentControllerTest · `unit` appointment.service.spec |
| TAC6 a failed email keeps the booking or cancellation | `unit` ReplyNotifierTest, AppointmentServiceTest |

Also: after signing in, a link from an email (such as the booking link) now opens the page it pointed to, and only
pages of CareBridge itself (`unit` auth.guards.spec · `e2e` User story nr 10 AC1 AC2 AC5).

## User story nr 11: change the email address

Risk class A (BDTM): damage high, because an account could be taken over or health notifications could go to
someone else's address; chance medium, because of codes, three services and the stored copies of the address.
Only email and password accounts; a Google account's address belongs to Google.

| Criterion | Proof |
| --- | --- |
| AC1 a code goes to the new address after the current password | `e2e` User story nr 11 AC1 AC2 AC3 AC5 · `component` change-email.spec · `unit` EmailChangeServiceTest, CodeMailerTest, my-data.service.spec |
| AC2 the right code changes the address; the patient stays signed in | `e2e` User story nr 11 AC1 AC2 AC3 AC5 · `api` AccountControllerTest · `integration` AccountServiceIntegrationTest · `component` change-email.spec |
| AC3 nothing changes before the code; a wrong or expired code gets a message; a new code can be sent | `e2e` User story nr 11 AC1 AC2 AC3 AC5 · `unit` EmailChangeServiceTest · `component` change-email.spec |
| AC4 a wrong password, an invalid or taken address, or a domain without mail servers is refused without a code | `e2e` User story nr 11 AC4 · `unit` EmailChangeServiceTest · `api` AccountControllerTest · `component` change-email.spec |
| AC5 the old address is told, without the new address or health details | `e2e` User story nr 11 AC1 AC2 AC3 AC5 · `unit` CodeMailerTest |
| AC6 the practice's emails go to the new address, also for older questions | `e2e` User story nr 11 AC6 · `api` MyDataControllerTest · `integration` IntakeRepositoryTest · `unit` MyDataServiceTest |
| AC7 a Google account is told its address is managed by Google | `component` change-email.spec |
| TAC1 two endpoints; a 6-digit code, hashed, 15 minutes, 5 tries; one new code a minute and the shared hourly limit | `unit` EmailChangeServiceTest · `api` AccountControllerTest |
| TAC2 the address is stored encrypted with a new lookup hash | `integration` AccountServiceIntegrationTest |
| TAC3 the Intake Service takes the new address from the verified token only | `api` MyDataControllerTest · `integration` IntakeRepositoryTest |
| TAC4 the role follows the new verified address, which needs its code | `unit` EmailChangeServiceTest · `integration` AccountServiceIntegrationTest |
| TAC5 no address or code in the log; a failed notice does not stop the change | `unit` EmailChangeServiceTest, CodeMailerTest |

## User story nr 12: forgot password

Risk class A (BDTM): damage high, because whoever gets through this flow owns the account and its health questions;
chance medium, because the codes and limits already existed but the flow is new.

| Criterion | Proof |
| --- | --- |
| AC1 "Forgot your password?" on the sign-in page; type the address and send a code | `e2e` User story nr 12 AC1 AC3 AC5 AC6 · `component` sign-in.spec, forgot-password.spec · `unit` account-api.service.spec |
| AC2 the same message for every address | `e2e` User story nr 12 AC2 AC7 · `api` AccountControllerTest · `component` forgot-password.spec |
| AC3 the right code and a good password change it and sign the patient in | `e2e` User story nr 12 AC1 AC3 AC5 AC6 · `api` AccountControllerTest · `integration` AccountServiceIntegrationTest · `component` forgot-password.spec |
| AC4 a wrong or expired code, a weak or repeated-wrong password: a clear message and no change; a new code can be sent | `e2e` User story nr 12 AC4 · `unit` PasswordResetServiceTest · `component` forgot-password.spec |
| AC5 the old password stops working and a lock ends | `e2e` User story nr 12 AC1 AC3 AC5 AC6, AC5 · `unit` PasswordResetServiceTest · `integration` AccountServiceIntegrationTest |
| AC6 an email that the password was changed, without the password | `e2e` User story nr 12 AC1 AC3 AC5 AC6 · `unit` CodeMailerTest |
| AC7 no code for an address without an account | `e2e` User story nr 12 AC2 AC7 · `unit` PasswordResetServiceTest |
| TAC1 always 202; a hashed 6-digit code, 15 minutes, 5 tries; one code a minute and the shared hourly limit | `unit` PasswordResetServiceTest · `api` AccountControllerTest |
| TAC2 the rules checked by the back-end too; only a BCrypt hash; the same 400 for every wrong code | `unit` PasswordResetServiceTest · `api` AccountControllerTest · `integration` AccountServiceIntegrationTest |
| TAC3 a correct code also confirms the address | `unit` PasswordResetServiceTest |
| TAC4 no address, code or password in the log; a failed email does not stop the change | `unit` PasswordResetServiceTest, CodeMailerTest |
| TAC5 an existing session ends within an hour at the latest | Documented in `docs/gdpr-checklist.md` (Passwords) |

## User story nr 13: the practice moves or cancels appointments, and reminders

Risk class A (BDTM): damage high, because a patient could miss care or come at the wrong time; chance high, because
of a scheduled job, emails and two people changing the same time. The appointment keeps the patient's email address,
encrypted, for emails without a signed-in patient. Reminders run in the Messaging Service; a daily GitHub Actions job
wakes it (ADR-015).

| Criterion | Proof |
| --- | --- |
| AC1 staff move an appointment to another free time, on the question page and in the Appointments list | `e2e` User story nr 13 AC1 AC3 · `component` appointment-actions.spec, intake-detail.spec, appointments-list.spec · `api` AppointmentControllerTest · `unit` AppointmentServiceTest, appointment.service.spec |
| AC2 staff cancel after confirming; the patient can choose a new time | `e2e` User story nr 13 AC2 AC3 · `component` appointment-actions.spec · `api` AppointmentControllerTest · `unit` AppointmentServiceTest |
| AC3 the patient gets an email with the old and new time, or the cancellation, without health details | `e2e` User story nr 13 AC1 AC3, AC2 AC3 · `unit` ReplyNotifierTest |
| AC4 a reminder one to two days before, once (two days since extra feature nr 4, ADR-015); a moved appointment gets a new one; booked within two days, the confirmation is the reminder | `unit` AppointmentServiceTest, ReplyNotifierTest · `integration` AppointmentRepositoryTest |
| AC5 moving to a time just taken gives the clear conflict and changes nothing | `e2e` User story nr 13 AC5 AC6 · `integration` AppointmentRepositoryTest · `unit` AppointmentServiceTest · `component` appointment-actions.spec |
| AC6 patients cannot move; staff cannot book | `e2e` User story nr 13 AC5 AC6 · `api` AppointmentControllerTest · `unit` AppointmentServiceTest |
| TAC1 `PUT /appointments/{id}` for staff; free times and `DELETE` for staff too | `api` AppointmentControllerTest |
| TAC2 the email address stored encrypted (V5); after an email change it follows the verified token | `api` AppointmentControllerTest · `integration` AppointmentRepositoryTest · `unit` AppointmentServiceTest, my-data.service.spec |
| TAC3 the reminder job at start-up and every hour; only appointments within two days without a reminder | `unit` AppointmentServiceTest · `integration` AppointmentRepositoryTest |
| TAC4 a daily GitHub Actions job wakes the service | `.github/workflows/wake-for-reminders.yml`, ADR-015 |
| TAC5 a failed email keeps the change; a failed reminder is tried again | `unit` AppointmentServiceTest |

## User story nr 14: DORA metrics

Risk class C (BDTM): a wrong report affects no patient and no data; damage low, chance medium. So: unit tests on the
calculations and a manual check of one deployment against GitHub (the Messaging Service release of user story 13:
three commits, deployed 2.8 to 2.9 hours later). How it is measured: `docs/dora-metrics.md`.

| Criterion | Proof |
| --- | --- |
| AC1 the five DORA metrics per service, for the last 30 and 90 days | `unit` test_dora.py (DeploymentFrequencyTest, ChangeLeadTimeTest, InstabilityTest) · `manual` check against GitHub |
| AC2 runs that stopped before production or needed a re-run are counted apart, not as failed deployments | `unit` test_dora.py (StoppedBeforeProductionTest, FromGitHubTest) |
| AC3 a weekly report on the workflow's run page, and on request | `.github/workflows/dora-metrics.yml` · `unit` test_dora.py (ReportTest) |
| TAC1 repairs are recognised by the `hotfix` label on the pull request | `unit` test_dora.py (InstabilityTest, FromGitHubTest) |

## User story nr 15: observability (logs, metrics and traces)

Risk class A (BDTM): telemetry that leaks personal data would do high damage (own rule: privacy is always A); chance
low to medium, because the fields are listed and tested. Built into the services, all in Log Analytics (ADR-016),
after the Application Insights agent was measured to make cold starts three times slower. How to use it:
`docs/observability.md`.

| Criterion | Proof |
| --- | --- |
| AC1 structured JSON logs with the trace ID of the request | `integration` ObservabilityIntegrationTest (all three services) |
| AC2 every request is traced; a span line per step, with trace ID, parent and duration | `integration` ObservabilityIntegrationTest · `unit` LogSpanExporterTest |
| AC3 one request can be followed from the Messaging Service into the Intake Service | `integration` ObservabilityIntegrationTest (Messaging: the `traceparent` header and the client span) |
| AC4 request metrics every minute per route and result; CareBridge's own events from them | `unit` MetricsReporterTest · `integration` ObservabilityIntegrationTest · workbook *CareBridge events* |
| AC5 a dashboard with the three pillars | `observability/carebridge-workbook.json`, deployed; every query checked against the workspace |
| TAC1 only listed fields leave the service; no URLs, SQL, users or addresses | `unit` LogSpanExporterTest, MetricsReporterTest · `integration` ObservabilityIntegrationTest (Account and Messaging: the address never appears) |
| TAC2 health checks, security steps and the metrics report are not traced | `integration` ObservabilityIntegrationTest |
| TAC3 no start-up cost and €0: start-up measured with half a CPU, daily limit on the workspace | `manual` Intake Service 6.7–8.1 s with tracing against 7.5–8.1 s before; Log Analytics daily limit 0.15 GB |

## User story nr 16: tests in production

Risk class B (BDTM): a wrong or missing check means a fault is found later (damage medium); the checks are simple
(chance medium). A test that wrote data in production would do real harm, so every check is read-only. How it works:
`docs/tests-in-production.md`.

| Criterion | Proof |
| --- | --- |
| AC1 after every deploy, read-only checks of the live site: front-end and security headers, health, gateway secret, sign-in required | `unit` test_smoke_test.py · `manual` run against the live site, all 10 checks passed · `.github/workflows/smoke-test.yml`, called by every deploy |
| AC2 a failing smoke test fails the run and counts as a failed deployment in the DORA report | `unit` test_dora.py (SmokeTestTest) · `unit` test_smoke_test.py (RunTest) |
| AC3 a daily read-only journey of a patient on the live site, with the time of the first sign-in | `e2e-production` User story nr 16 AC3 · `manual` run against the live site: passed, first sign-in 0.9 s with the apps awake |
| AC4 when the apps are stopped by hand, the journey says so and passes | `manual` front-end stopped: the journey was skipped with that message |
| TAC1 nothing is created, changed, booked or emailed; the checks only read | `unit` test_smoke_test.py (the checks are GET only) · review of synthetic-journey.prod.ts |
| TAC2 the smoke-test account's address and password are GitHub secrets, never in the code | `.github/workflows/synthetic-journey.yml` |

## User story nr 17: releasing without users noticing

Risk class A (BDTM): a release that breaks an open session, or a database change that breaks the running version,
hits patients and GPs directly (damage high); releases happen several times a week (chance medium). How it works:
`docs/releases.md`, ADR-017.

| Criterion | Proof |
| --- | --- |
| AC1 someone using CareBridge in an open tab notices nothing during a release | `e2e-production` release watch: before the fix the page never appeared after the release; after it, 43 rounds and nothing noticed (local) |
| AC2 they get the new version when they reload or open CareBridge again | `index.html` not cached (nginx); release watch |
| AC3 traffic moves to a new version only when it is ready | `unit` test_deploy_app.py (probes) · the deploy of this story |
| AC4 safe database changes go out in a normal release; risky ones only as an approved maintenance release with the maintenance page | `unit` test_check_migrations.py · `migration-check.yml` · `manual` maintenance page on and off locally |
| TAC1 the front-end image carries only the previous release's page files | Dockerfile (release-files.txt) · `manual` release B held its 24 files plus 7 of release A |
| TAC2 only reads are retried, at most twice, and only after a connection gap | `unit` retry.interceptor.spec |
| TAC3 an applied migration is never changed | `unit` test_check_migrations.py |
| TAC4 the maintenance page keeps /healthz healthy and is off by default | `manual` locally: 503 with the page, /healthz 200 |

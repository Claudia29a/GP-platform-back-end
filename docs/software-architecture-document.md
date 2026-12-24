# CareBridge – Software Architecture Document v3

CareBridge - Online GP Consultation Platform · Author: Cretu Claudia · Program: Semester 7 Open Learning · Version 3, 1 December 2026

This document is kept in both repositories (`docs/`) next to the Architecture Decision Records (`docs/adr/`), so it changes in the same pull request as the code it describes. Version 2 (30 September 2026) is kept as a PDF in the back-end repository.

## 1. Introduction

CareBridge is a web platform where patients of a Dutch GP practice submit a structured description of their symptoms, and the practice reviews and answers it without an in-person visit for routine, low-urgency complaints. When the GP decides a patient must be seen, the patient books an appointment in CareBridge. It is an individual Open Learning project by Cretu Claudia (Fontys ICT, semester 7), built as a learning and portfolio project, not a commercial product.

The platform never suggests or assigns a diagnosis. The patient describes what they experience; only the GP diagnoses and decides whether a live appointment is needed.

### 1.1 What changed since version 2

Version 2 described the plan before the first line of code. Version 3 describes CareBridge as it runs now, after seventeen user stories, and records the decisions made on the way (ADR-010 to ADR-014).

| Topic | Version 2 (plan) | Version 3 (now) |
| --- | --- | --- |
| Services | Intake, Messaging, Appointment | Account, Intake, Messaging; appointments are part of the Messaging Service (ADR-014) |
| Sign-in | Google Sign-In only | Google Sign-In, or email and password in the Account Service (ADR-010), with email verification (ADR-011) |
| Email provider | Deferred to increment 4 | SMTP with Brevo on Azure, Mailpit locally and in tests (ADR-011) |
| Personal data | Not described | Encrypted per service with its own key; lookups through keyed hashes (ADR-012) |
| Access to the services | Direct calls from the Angular app | Through nginx in the front-end, which adds a gateway secret every service checks (ADR-013) |
| Appointment link | Single-use token in the email | An invitation tied to the GP's reply; booking needs the signed-in patient (ADR-014) |
| GDPR | Role-based access only | Consent, My data (download, correct, delete), access log, automatic deletion after 6 months |
| Testing | Unit tests per service | Unit, component, API, integration and end-to-end tests, chosen per story with BDTM risk classes (section 10) |

### 1.2 How to read this document

Section 2 describes who uses CareBridge and which practice processes it supports. Section 3 lists what has been built, story by story. Sections 4 to 9 describe the architecture: decisions, services and their data, diagrams, the main flows, security and privacy, and deployment. Section 10 describes how it is tested, and section 11 what is still open. Each architectural choice refers to its ADR, where the options and trade-offs are argued. The proof for every acceptance criterion is in `docs/acceptance-criteria.md`.

## 2. Users and their needs

CareBridge supports the existing triage process of a Dutch GP practice; it does not invent a new one. The needs below come from desk research into how Dutch practices work today, and they are the basis for the scope and the architecture.

### 2.1 How a Dutch GP practice handles a care question today

In a Dutch practice, the first contact is usually the GP assistant (doktersassistent), not a nurse. The assistant judges the urgency of a care question by phone, at the desk or digitally, and decides whether it must be seen urgently, the same day, later in the week, or whether advice is enough. For this the assistant uses the NHG-TriageWijzer and its protocols; the outcome is an urgency level that says how quickly the GP must assess the patient, not what the follow-up will be.

The GP stays responsible. In a typical practice agreement, the assistant registers every contact in the patient record, the GP checks those contacts, a GP is always available for consultation, and advice follows the NHG standards or is discussed with the GP. Assistants also watch for alarm signals, such as a patient contacting the practice a second time about the same complaint.

### 2.2 Roles

| Role | What they do in CareBridge | Main needs |
| --- | --- | --- |
| Patient | Submits a structured description of a non-urgent complaint, reads the GP's reply, books an appointment when invited, and manages their own data | Clear guidance on what the platform is not for (emergencies); a short form; knowing the status of their question; a reply and an appointment without having to call; control over their data |
| GP assistant | Reviews incoming questions first and puts them in the right order for the GP; sees the appointments per day | Questions sorted so the most serious ones stand out; the ability to override the order; the key facts of every question at a glance |
| GP | Reads a question, writes the reply, and decides whether the patient must be seen | Enough structured information to decide without calling back; full control over who is invited for an appointment; nothing that looks like a diagnosis made by software |

The GP assistant and the GP share one practice view. The assistant sees everything but cannot reply or invite; the GP can do everything the assistant does. Staff roles come from allow-lists in the services' settings and are only given to a verified email address.

### 2.3 Processes CareBridge supports

- **Submitting a question.** The patient signs in, gives permission to process their health data, reads the scope notice (not for urgent or life-threatening situations), and fills in the structured form: complaint area, duration, how much it bothers them, a symptom checklist, medication, treatment already tried, and their question.
- **Ordering the queue.** New questions are pre-sorted by a severity score derived from the structured answers. The GP assistant reviews the queue and can reorder it; their order always wins.
- **Answering.** The GP opens a question, sees the key facts first, and writes a reply. The patient gets an email that there is a reply and reads it in CareBridge.
- **Escalating to an appointment.** Only when the GP decides a live check-up is needed does the reply invite the patient to make an appointment. The patient books a free time in CareBridge and can cancel it; the practice sees the appointments per day.
- **Managing personal data.** The patient sees and downloads everything CareBridge holds about them, corrects their name, sees which staff opened their questions, and can delete their account.

### 2.4 What these needs mean for the design

- The ordering the platform proposes is a suggestion for the GP assistant, never a medical judgment; the assistant's manual order always wins. CareBridge does not mark "warning signs" either, because that would be a medical judgment.
- The platform does not replace the practice's own patient record system (HIS). Connecting to a HIS is out of scope.
- Health data is sensitive, so access is role-based, every service only holds the data it needs, and personal data is encrypted (ADR-005, ADR-012).

The needs in this section are based on desk research and are treated as assumptions. Sources: practice triage agreement template, Capabel – working as a GP assistant, GP practice patient newsletter Q2 2026.

## 3. What has been built

The semester delivered the processes from section 2.3 in small increments, each deployed through the pipeline. The user stories are numbered as in the User Story document; every commit for a story starts with "user story nr" and its number.

| # | User story | What it proves |
| --- | --- | --- |
| 1 | Submit a short description of symptoms | The Intake Service owns and validates question data |
| 2 | Sign in with Google, with patient, GP assistant and GP roles | Role-based access works across front-end and back-end |
| 3 | Structured question form | The same validation rules in front-end and back-end |
| 4 | Severity-ordered queue with manual reordering | The ordering rule and the manual override work together, also when two people reorder at once |
| 5 | Sign in with email and password | A second identity provider, the Account Service, next to Google (ADR-010) |
| 6 | Confirm the email address with a code | Email through a provider; sign-up abuse is limited (ADR-011) |
| 7 | The GP replies; the patient gets an email | A second service with its own data that asks the first one who may see what |
| 8 | A GP view in a fixed pattern | The key facts first; nothing is lost |
| 9 | The GP invites the patient to make an appointment | The link comes from the settings, never from the GP |
| 10 | Book an appointment in CareBridge | A time can never be booked twice, even when two patients book at once (ADR-014) |
| 11 | Change the email address | A sensitive change across services, proven with a code and the password |
| 12 | Forgot password | Account recovery that reveals nothing about which addresses have an account |
| 13 | The practice moves or cancels appointments; a reminder one to two days before | Scheduled work on apps that sleep, at €0 (ADR-015) |
| 14 | DORA metrics | The delivery process is measured, per service, from the pipelines |
| 15 | Observability: logs, metrics and traces | One request can be followed through all services, at €0 and without slower starts (ADR-016) |
| 16 | Tests in production | Every deploy is checked on the live site, and a patient journey runs there every day, read-only |
| 17 | Releasing without users noticing | Open sessions keep working through a release; risky database changes only in an approved maintenance window (ADR-017) |

Next to the user stories, work driven by teacher feedback and GDPR made the platform safer and faster: encryption of personal data (ADR-012), privacy consent, My data with download, correction and deletion, the staff access log, automatic deletion of questions, replies and appointments 6 months after a question was sent, stricter sign-up (mail-server check, unconfirmed accounts deleted after 24 hours), the gateway secret (ADR-013), a faster first sign-in after the apps wake up (section 9.4), and secrets kept out of the repositories. `docs/acceptance-criteria.md` lists these as stories too, with an older numbering that it explains at the top.

Out of scope: connecting to a practice's patient record system (HIS), video consultation, prescriptions, a mobile app, any form of automated diagnosis, and real stakeholder research.

## 4. Architecture overview

CareBridge is an Angular web app, served by nginx, in front of three Spring Boot services, each with its own PostgreSQL database. Users sign in with Google or with an email address and a password. Only decisions that blocked an increment were taken; the rest wait until there is a concrete need.

### 4.1 Guiding principles

- **Patient safety first.** No feature suggests a diagnosis. The GP decides; the GP assistant can always override what the software proposes.
- **Privacy by design.** Personal data is encrypted, emails never contain health details, every opening of a question by staff is logged, and data is deleted when it is no longer needed.
- **Decide at the last responsible moment.** A decision is made when an increment needs it, and recorded as an ADR with the options considered.
- **A service owns its data.** No service reads or writes another service's database. Data is shared only through an API.
- **Deploy early, deploy often, at €0.** Every merge to main is tested and deployed; nothing may cost money.

### 4.2 Decisions made

| ADR | Decision |
| --- | --- |
| ADR-001 | Record architecture decisions as ADRs |
| ADR-002 | Angular single-page application as the one front-end for all roles |
| ADR-003 | Java with Spring Boot for the back-end services |
| ADR-004 | Services split by business capability (refined by ADR-010 and ADR-014) |
| ADR-005 | One PostgreSQL database per service |
| ADR-006 | Login with Google Sign-In (OpenID Connect) |
| ADR-007 | Synchronous REST between services; no message broker for now |
| ADR-008 | Early deployment of Docker containers to a managed container platform |
| ADR-009 | Two repositories: front-end, and back-end with an independent build and pipeline per service |
| ADR-010 | Email and password sign-in in a separate Account Service |
| ADR-011 | Email through SMTP with Brevo, and email verification |
| ADR-012 | Encrypt personal data in every service, with its own key |
| ADR-013 | A gateway secret instead of a private network |
| ADR-014 | Appointments in the Messaging Service |
| ADR-015 | Scheduled work on apps that sleep: a daily GitHub Actions job wakes the service |
| ADR-016 | Observability through structured logs in Log Analytics |
| ADR-017 | Releasing without users noticing |

### 4.3 Decisions still deferred

| Topic | Decide when | Why not now |
| --- | --- | --- |
| Message broker (for example RabbitMQ) | A flow must survive another service being down, or one event has several consumers | Every flow still works with one synchronous call; a failed email never loses data |
| Container orchestration (Kubernetes) | The managed container platform limits scaling or roll-out | Three small services run fine on Azure Container Apps |
| A private network and a fixed outbound IP | There is budget | Both cost money; the gateway secret covers the services for now (ADR-013) |
| Live queue updates with WebSockets | Polling every 30 seconds is not fresh enough | Polling is enough for one practice |
| Blue-green releases with an instant rollback | The environment allows multiple revisions | Not testable on the Express environment yet; health probes and the other measures cover a normal release (ADR-017) |

Decisions deferred in version 2 that are now taken: the email provider (ADR-011), the API gateway (nginx with a secret, ADR-013), live queue updates (polling every 30 seconds), and load testing (a local test created 4,200 accounts at about 72 per second without errors).

## 5. Service boundaries and data ownership

Each service matches a part of the practice process in section 2.3 and owns the data for that part in its own database. Services refer to each other's data only by ID, never by reading another database.

| Service | Responsibility | Owns (own database) | Main endpoints |
| --- | --- | --- | --- |
| Front-end (Angular + nginx) | All screens for the three roles; nginx serves the app, forwards API calls and adds the gateway secret | Nothing | `/api/…` to the Intake Service, `/api/account/…`, `/api/messaging/…` |
| Account Service | Email and password accounts: sign-up, email verification, sign-in, signing tokens, the user's own account details | Accounts (email and name encrypted, email hash for lookups, BCrypt password hash), verification codes (hashed), sign-up counts per IP (hashed) | `POST /accounts`, `POST /accounts/verify`, `POST /accounts/verify/resend`, `POST /login`, `GET/PUT/DELETE /accounts/me`, `POST /accounts/me/email`, `POST /accounts/me/email/confirm`, `POST /accounts/password/forgot`, `POST /accounts/password/reset`, `GET /.well-known/jwks.json` |
| Intake Service | Receives and validates questions; calculates the severity score; keeps the queue and the manual order; privacy consent; access log; My data | Questions and their answers (encrypted), queue position, privacy consent, access log | `POST/GET /intakes`, `GET /intakes/{id}`, `GET /intakes/{id}/access-log`, `GET /intakes/{id}/recipient`, `GET /queue`, `PUT /queue/order`, `/privacy-consent`, `GET/DELETE /me/data`, `PUT /me/data/name`, `PUT /me/data/email`, `GET /me/question-ids` |
| Messaging Service | The GP's replies and the email that there is one; invitations; free times, bookings, cancellations and the list per day (ADR-014) | Replies and invitations (encrypted), appointments (patient name encrypted, account ID hashed) | `POST/GET /questions/{id}/replies`, `GET/DELETE /me/replies`, `GET /appointments/free`, `POST /replies/{id}/appointment`, `PUT/DELETE /appointments/{id}`, `GET /appointments?day=`, `PUT /me/appointments/email` |
| Google Sign-In (external) | Login and identity for Google users | Google accounts and credentials | Standard OpenID Connect |
| Brevo (external) | Sends the emails over SMTP | Email delivery | SMTP |

### 5.1 Why these boundaries

- **They change for different reasons.** Sign-in changes with security requirements; the question form and ordering rules change with triage practice; replies and booking change with how the practice communicates and plans its hours.
- **They fail differently.** An email provider outage must not stop patients from submitting questions. When the Messaging Service or Brevo is down, questions and the queue keep working.
- **Password data stays apart.** Password hashes live in their own database, so the services with health data never see them (ADR-010).
- **Appointments stay with the invitation.** Booking belongs to the GP's reply that invites the patient, so it lives in the Messaging Service instead of a fourth service that would not fit the budget (ADR-014).

### 5.2 Data shared between services

| Data | Owner | Used by | How |
| --- | --- | --- | --- |
| User ID, name, email, `email_verified` | Google or the Account Service | All services | Read from the signed token on every request; each token checked with its issuer's public key |
| Role | Service settings (staff allow-lists) | All services | Decided per request from the verified email address |
| Patient name and email of a question; when it was sent | Intake Service | Messaging Service | `GET /intakes/{id}/recipient`, called with the user's own token; it answers only if that user may see the question, and is not logged as an opening |
| The patient's question IDs | Intake Service | Messaging Service | `GET /me/question-ids`, for My data and for deleting the patient's replies and appointments |
| Ticked symptoms | Intake Service | Angular app (queue) | Returned in `GET /queue`, staff only |
| Reply, invitation and booked appointment | Messaging Service | Angular app (question page, My data) | Returned together with the replies of a question |

## 6. Architecture diagrams

Two C4 levels are enough at this stage: the context shows who uses CareBridge, the container view shows how it is built.

### 6.1 System context (C4 level 1)

```mermaid
flowchart LR
    patient["Patient"]
    assistant["GP assistant"]
    gp["GP"]
    cb["CareBridge<br/>online GP consultation platform"]
    google["Google Sign-In<br/>(external)"]
    brevo["Brevo<br/>email over SMTP (external)"]
    patient -- "asks questions, reads replies,<br/>books appointments, manages data" --> cb
    assistant -- "orders the queue,<br/>sees appointments" --> cb
    gp -- "reads questions, replies,<br/>invites for an appointment" --> cb
    cb -- "checks Google tokens" --> google
    cb -- "sends codes and notifications" --> brevo
    brevo -- "email" --> patient
```

Three roles use one platform. CareBridge depends on two external systems: Google for one way of signing in, and Brevo for sending email.

### 6.2 Containers (C4 level 2)

```mermaid
flowchart TB
    browser["Browser<br/>Angular single-page app"]
    nginx["Front-end container<br/>nginx: serves the app, forwards /api,<br/>adds the gateway secret"]
    account["Account Service<br/>Spring Boot"]
    intake["Intake Service<br/>Spring Boot"]
    messaging["Messaging Service<br/>Spring Boot (replies and appointments)"]
    accountdb[("account<br/>PostgreSQL")]
    intakedb[("intake<br/>PostgreSQL")]
    messagingdb[("messaging<br/>PostgreSQL")]
    google["Google Sign-In"]
    brevo["Brevo SMTP"]
    browser -- "HTTPS" --> nginx
    browser -- "Google sign-in" --> google
    nginx -- "/api/account/" --> account
    nginx -- "/api/" --> intake
    nginx -- "/api/messaging/" --> messaging
    account --> accountdb
    intake --> intakedb
    messaging --> messagingdb
    intake -- "public key (JWKS)" --> account
    messaging -- "public key (JWKS)" --> account
    messaging -- "who may see a question<br/>(user's own token)" --> intake
    account -- "verification codes" --> brevo
    messaging -- "reply, booking and<br/>cancellation emails" --> brevo
```

The browser only talks to nginx and Google. nginx forwards each API path to its service with the gateway secret. The Messaging Service is the only service that calls another one: it asks the Intake Service whether the signed-in user may see a question, using that user's own token, so it never gets more rights than the user has. The Intake and Messaging Services fetch the Account Service's public key to check its tokens. The three databases are separate databases with separate users on one PostgreSQL server (section 9).

## 7. Key flows

Each flow involves at most two services, which keeps failures easy to trace.

### 7.1 Signing up and signing in

1. A patient without Google creates an account (`POST /accounts`). The Account Service checks the password rules, refuses a domain without mail servers and more than 5 sign-ups per hour from one IP, stores the account unverified and emails a 6-digit code.
2. The patient types the code (`POST /accounts/verify`) and the account is verified. Unverified accounts are deleted after 24 hours.
3. Signing in (`POST /login`) returns a token signed by the Account Service. A patient who forgot their password asks for a code (`POST /accounts/password/forgot`, the same answer for every address) and sets a new password with it (`POST /accounts/password/reset`); they get an email that the password changed (user story 12). Google users get their token from Google. Every service checks either token with its issuer's public key.
4. Before the first question, the patient gives permission to process health data; without it, they cannot ask a question.

### 7.2 Submitting a question

1. The patient fills in the structured form and the app sends it to `POST /intakes`.
2. The Intake Service checks the answers itself, refuses an unverified account, calculates a severity score from 0 to 100, encrypts the answers and stores them.
3. The question gets its place in the queue by its score, but never above a question that staff moved up by hand. The patient sees the status "In review".

### 7.3 Ordering and answering

1. The GP assistant opens the queue (`GET /queue`, refreshed every 30 seconds). Every question shows the same facts in the same place: urgency and score, patient, waiting time, where the problem is, how long it has lasted, how much it bothers the patient, the symptoms and the first line of the question (user story 8). Staff drag questions or use the arrows; `PUT /queue/order` saves the order and refuses a change based on an old order.
2. The GP opens a question. The same facts are at the top, then the question and the reply box; the other answers are folded under "Full details". Every opening by staff is written in the access log.
3. The GP writes a reply and can tick "Invite the patient to make an appointment" (user story 9). The app sends it to `POST /questions/{id}/replies`.
4. The Messaging Service asks the Intake Service for the patient's name and email, stores the reply and the invitation encrypted, and emails the patient a link to the reply and, with an invitation, a link to make an appointment. The email never contains the reply or health details. If the email fails, the reply is still stored and visible in CareBridge.

### 7.4 Booking an appointment

1. The patient opens the "Make an appointment" link from the email or the button under the reply. If they are not signed in, they sign in first and come back to the booking page.
2. The app asks `GET /appointments/free`. The Messaging Service calculates the free times from the opening hours in the settings (Monday to Friday, 08:00–12:00 and 13:00–17:00, 15 minutes, the next 14 days from tomorrow, Europe/Amsterdam), minus the booked times.
3. The patient picks a time; `POST /replies/{id}/appointment` checks that the reply is an invitation, that the question belongs to this patient (asked to the Intake Service) and that the time is offered, and stores it. A unique rule in the database makes sure only one patient gets a time, even when two book at the same moment; the other gets "This time was just taken. Please choose another."
4. The patient gets a confirmation email and can cancel until the appointment starts, which frees the time and sends another email. Staff see the time on the question and in the list of the day, and can move it to another free time or cancel it; the patient gets an email with the old and new time, or the cancellation (user story 13).
5. The appointment keeps the patient's email address, encrypted, because the practice's changes and the reminder have no signed-in patient. One to two days before, the patient gets a reminder: the Messaging Service sends it after start-up and every hour while it runs, and a daily GitHub Actions job wakes it in the evening (ADR-015).

### 7.5 The patient's own data

1. My data shows everything CareBridge holds about the patient, from all three services, and downloads it as one file.
2. The patient can correct their name, and sees which staff opened each question and when.
3. A patient with an email account can change their email address: they type the new address and their current password, and a code goes to the new address. Only the right code changes the account; the old address gets a notice, and the Intake Service copies the new address from the new token onto the patient's questions, so the practice's emails reach it (user story 11).
4. Deleting the account removes the replies and appointments first, then the questions, then the account. Questions, replies and appointments are also deleted automatically 6 months after a question was sent.

## 8. Security and privacy

- **Sign-in tokens.** Google ID tokens and Account Service tokens (RS256, valid 1 hour) are checked on every request: signature, issuer, audience and expiry. After 5 wrong passwords an account is locked for 15 minutes.
- **Roles.** Staff roles come from allow-lists in the settings, never from the client, and only for a verified email address. Patients only see their own questions; only the GP replies and invites.
- **Gateway secret.** Every service refuses a request without the secret that nginx adds, except health checks and the public key (ADR-013).
- **Encryption.** Personal data is encrypted per service with AES-256-GCM; lookups use keyed hashes; passwords are BCrypt hashes (ADR-012).
- **Emails.** Codes, links, dates and times only; never health details or the reply.
- **Browser.** A Content Security Policy only allows CareBridge's own scripts; Google's script loads only after "Continue with Google". Text typed by users is always escaped.
- **GDPR.** Consent before the first question, a privacy page (GDPR Article 13), My data with download, correction and deletion, the staff access log, and deletion after 6 months. Patients can also change their email address (user story 11). The open point, narrowing the database firewall, which is not possible at €0, is in `docs/gdpr-checklist.md`.
- **Secrets.** Keys, passwords and the gateway secret are secrets in GitHub and Azure, never in the repositories; the data keys are backed up outside Azure.
- **Observability without personal data.** Logs, spans and metrics are structured log lines in Log Analytics with only listed fields: route templates, methods, statuses and durations, never URLs, SQL, users or health data (ADR-016).
- **Dependencies.** Every image is scanned for known vulnerabilities (Trivy) on every pull request and every week; Dependabot proposes updates.

## 9. Deployment

### 9.1 Environments

| Environment | Runs on | Purpose |
| --- | --- | --- |
| Local | Docker Compose: nginx with the Angular app, three services, three PostgreSQL containers, and Mailpit to catch emails | Development and the end-to-end tests |
| Pipeline | The same Docker Compose setup on a GitHub Actions runner, with keys made up for that run | Running every test before a merge |
| Azure | Azure Container Apps (Express environment, Sweden Central): four apps that scale from 0 to 1 replica (services 0.5 CPU and 1 GiB, front-end 0.25 CPU and 0.5 GiB); one PostgreSQL Flexible Server (Burstable B1ms) with a separate database and user per service | The live site, within the free tier |

Each service connects with its own database user, which only has rights on its own database. The apps scale to zero when nobody uses them, which keeps the costs at €0; they are stopped by hand when not needed.

How every part connects, where settings and secrets live, what happens during a deploy, and how to roll back, restore or rebuild production: `docs/deployment.md` (extra feature 2). Only `main` can deploy: the GitHub environment `production` only accepts `main`.

### 9.2 Pipeline

1. **On a pull request:** GitHub Actions builds and tests only what changed (each service, or the front-end), runs the SonarQube Cloud analysis with its quality gate, builds the images and scans them for vulnerabilities, starts the whole platform and runs the end-to-end tests in a real browser. Every test report is attached to the run.
2. **On a merge to main:** the same checks run again; if they pass, the images are pushed to GitHub Container Registry, tagged with the commit hash, and the matching container apps on Azure are updated.
3. Build steps reuse a cache, so a pull request takes about 8 minutes of work instead of 22.
4. Releases go unnoticed (user story 17, ADR-017): every deploy sets health probes so traffic only moves to a ready version, the front-end keeps the previous release's page files for open tabs, and a pull-request check only lets risky database changes through as an approved maintenance release with a maintenance page (`docs/releases.md`).
5. **Enforced (extra feature 1):** a ruleset on `main` in both repositories only allows changes through a pull request whose required check *gate* passed; the gate waits for every other pipeline of the commit. One deploy per app runs at a time. How the pipeline was built, what it builds and what it tests: `docs/ci-pipeline.md`.
6. Every Monday, a workflow measures the five DORA metrics per service from these pipelines and shows them on its run page (user story 14, `docs/dora-metrics.md`). A pull request that repairs production gets the label `hotfix`, so failed deployments and their recovery are counted.

### 9.3 Settings

Every environment-specific value is a setting, not code: database connections, data keys, the gateway secret, the staff allow-lists, the mail server, the site address, the booking link and the opening hours. `docs/configuration.md` lists all settings and which ones are secrets.

### 9.4 Start-up time

Because the apps scale to zero, the first user after a quiet period waits for them to start. The images include a class-data-sharing archive made during the Docker build, and the services use the quick compiler and a small garbage collector. Opening the sign-in page already wakes the services. On Azure, the first sign-in after a start went from 26.8 to 5.6 seconds.

### 9.5 Observability

Each service writes structured JSON logs with the trace ID of the request, a log line for every finished span, and its request metrics every minute, all into the Log Analytics workspace the platform already uses (user story 15, ADR-016). A trace follows a request from service to service through the `traceparent` header. The Azure Workbook *CareBridge observability* shows requests, errors, slow routes, CareBridge's own events, the slowest requests, one chosen trace step by step and its log lines. A daily limit of 0.15 GB keeps the workspace within the free 5 GB a month. Built into the services instead of the Application Insights agent, because the agent made cold starts three times slower (`docs/observability.md`).

## 10. Testing

Every user story gets a BDTM risk class before it is built: damage if it fails times the chance that it fails, each high, medium or low. Class A stories are tested thoroughly, class B average and class C lightly. The tests are written first.

| Test type | Tool | What it proves |
| --- | --- | --- |
| Unit | JUnit and Mockito; Vitest | One class or function, including edge and error cases |
| Component | Angular TestBed with Vitest | One page as the user sees it |
| API | Spring MockMvc | An endpoint, its validation and who may call it |
| Integration | Testcontainers with a real PostgreSQL | Migrations, encryption, unique rules and concurrency against a real database |
| End-to-end | Playwright on the whole platform | A user's path through the real app, services, databases and emails (Mailpit) |
| Production (read-only) | A Python smoke test after every deploy; a daily Playwright journey as the smoke-test patient | The live site works with the real Azure settings and secrets (user story 16, `docs/tests-in-production.md`) |

On 1 December 2026 there are 707 automated tests: Intake Service 136, Account Service 132, Messaging Service 121, front-end 220 (unit and component) and 98 end-to-end tests. Every test states its type, and every end-to-end test is named after the acceptance criterion it proves. Coverage of new code must be at least 80% for the SonarQube quality gate.

## 11. Open questions and next steps

- ☑ Tests in production: a read-only smoke test after every deploy and a daily synthetic patient journey (user story 16).
- ☑ Observability: logs, metrics and traces across the three services, within the free tier (user story 15, ADR-016).
- ☑ Releasing without users noticing: health probes, the previous release's page files, retries for reads, the rule for database changes and a maintenance page for risky ones (user story 17, ADR-017).
- ☑ DORA metrics: the five metrics, measured weekly per service from the GitHub pipelines (user story 14).
- ☐ A private network and a narrower database firewall when there is budget (ADR-013).

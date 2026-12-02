# Configuration per environment

Everything that differs between environments is a setting, not code. Moving CareBridge to another environment means setting the values below; no code changes and no new images.

A service or the front-end **refuses to start when a required setting is missing**, so a mistake shows up at deployment instead of as a wrong connection later.

## Settings

Every setting has a priority: how bad it is when the value leaks or is lost. The higher the priority, the stronger the protection.

- **Critical:** a leak exposes patient data or lets someone act as any user; losing it loses data. Stored as a secret, with a backup outside the project.
- **High:** a leak gives access to a database or a service account. Stored as a secret.
- **Personal:** personal data, not a password. Stored as a secret, so it does not show in the Azure portal or in logs.
- **Public:** safe to show; it names something but gives no access.

| Setting | Part | Priority | Where it is set | Why |
| --- | --- | --- | --- | --- |
| `INTAKE_DATA_KEY` | Intake Service | Critical | Azure secret | Decrypts all questions; lost = questions unreadable |
| `ACCOUNT_DATA_KEY` | Account Service | Critical | Azure secret | Decrypts all names and email addresses |
| `ACCOUNT_TOKEN_PRIVATE_KEY` | Account Service | Critical | Azure secret | Signs sign-in tokens; leaked = anyone can pose as any user |
| `INTAKE_DB_PASSWORD` | Intake Service | High | Azure secret | Database access; the firewall also only allows Azure |
| `ACCOUNT_DB_PASSWORD` | Account Service | High | Azure secret | Database access; the firewall also only allows Azure |
| `SONAR_TOKEN` | Pipelines | High | GitHub secret | Can change the code quality results |
| `MAIL_PASSWORD` | Account Service | High | Azure secret | Lets someone send email as CareBridge |
| `GATEWAY_SECRET` | Front-end, Intake, Account and Messaging Service | High | Azure secret, the same value on all three | Lets requests past the services' gate without going through the website |
| `GP_EMAILS`, `ASSISTANT_EMAILS` | Intake Service | Personal | Azure secret | Who gets a staff role; never in git |
| `INTAKE_DB_URL`, `INTAKE_DB_USER` | Intake Service | Public | Azure variable | Useless without the password |
| `ACCOUNT_DB_URL`, `ACCOUNT_DB_USER` | Account Service | Public | Azure variable | Useless without the password |
| `ACCOUNT_JWKS_URI` | Intake Service | Public | Azure variable | Address of the public key |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_AUTH`, `MAIL_STARTTLS_REQUIRED`, `MAIL_FROM` | Account Service | Public | Azure variable | The email provider's server and the sender address; useless without the password |
| `GOOGLE_CLIENT_ID` | Intake Service, front-end | Public | Azure variable | Public by design: every browser sees it |
| `API_URL`, `ACCOUNT_API_URL` | Front-end | Public | Azure variable | Internal addresses of the services |
| `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` | Pipelines | High | GitHub secret | Identify the deploy identity on Azure; not passwords, because Azure only accepts a deploy from this repository's `production` environment (OIDC), but kept secret so they are hidden in logs |
| `AZURE_RESOURCE_GROUP`, `IMAGE_PREFIX` | Pipelines | Public | GitHub variable | Only names; as secrets, GitHub would hide them in every log line |

**When a setting is missing**, the service or front-end refuses to start. Two exceptions: empty staff lists make everyone a patient, and an empty `ACCOUNT_TOKEN_PRIVATE_KEY` makes a temporary key, which signs everyone out at each restart (only meant for a laptop).

**Messaging Service:** its own database (`MESSAGING_DB_URL`, `MESSAGING_DB_USER`, `MESSAGING_DB_PASSWORD` as a secret), its own data key (`MESSAGING_DATA_KEY`, Critical, a secret with a backup), the same sign-in settings and staff lists as the Intake Service, `INTAKE_API_URL` (where the Intake Service is), the same `MAIL_*` settings as the Account Service and `SITE_URL` (the link in the email). `APPOINTMENT_URL` (User story nr 9) is a practice's own booking system, linked when the GP asks for an appointment; it must be https (plain http only for localhost), or the service refuses to start. Without it, patients book in CareBridge itself (User story nr 10) at `SITE_URL/appointment?reply=…`. When they can book: `APPOINTMENT_DAYS` (default Monday to Friday), `APPOINTMENT_HOURS` (default `08:00-12:00,13:00-17:00`), `APPOINTMENT_SLOT_LENGTH` (default `15m`), `APPOINTMENT_WINDOW_DAYS` (default 14, from tomorrow) and `PRACTICE_TIME_ZONE` (default `Europe/Amsterdam`); opening hours it cannot read stop the service from starting. Reminders (User story nr 13) go out `REMINDER_INITIAL_DELAY` after start-up (default `PT20S`) and every `REMINDER_INTERVAL` (default `PT1H`); the GitHub repository variable `MESSAGING_URL` tells the daily `wake-for-reminders` workflow where to wake the service (ADR-015). The front-end needs `MESSAGING_API_URL`.

**Gateway:** nginx in the front-end adds `GATEWAY_SECRET` as the header `X-CareBridge-Gateway` to every request it forwards. The services refuse every request without it (403), except health checks and the Account Service's public key. On Azure all three apps use external ingress, because the new Express environment does not route internal ingress after a deploy; the gateway secret is what keeps the services private.

**Database firewall:** the database accepts connections from Azure services only. It cannot be narrowed down to CareBridge's own apps for free: they have no fixed outgoing address without a paid virtual network and NAT gateway. The database stays protected by separate users per service, strong passwords and required TLS.

**Retention:** questions are deleted 6 months after they were sent (`carebridge.retention.question-age`), unconfirmed accounts after 24 hours.

**Sign-up and clean-up:** `SIGNUP_UNCHECKED_EMAIL_DOMAINS` lists test domains (such as `example.com`, which takes no mail) that may sign up anyway; it is set locally and in the pipeline and stays empty on Azure. `ACCOUNT_CLEANUP_INTERVAL` (default `PT1H`) sets how often unconfirmed accounts older than a day are deleted; locally it is 2 seconds so the tests can watch it.

**Email:** locally and in the pipeline, `docker-compose.yml` sends every email to Mailpit, which catches it (http://localhost:8025). In production `MAIL_*` point to the email provider, with `MAIL_AUTH` and `MAIL_STARTTLS_REQUIRED` set to `true`.

**Local values** in `.env`, `application-local.properties` and the test settings are made-up values for a laptop or a test. They never open anything on Azure.

`ACCOUNT_TOKEN_ISSUER` is optional in both services; it must be the same in both, and the default is `carebridge-account-service`.

## Local

- **Docker Compose:** `.env` next to `docker-compose.yml` (not in git; `.env.example` shows the format).
- **`./gradlew bootRun`:** uses `application-local.properties`, which is only active on a laptop.
- **`npm start`:** uses `proxy.conf.json` and `public/config.json`.

## The front-end image

The Angular app contains no environment settings. When it starts, it reads `/config.json`, which nginx fills from the environment, so the same image runs everywhere. Its API paths (`/api`, `/api/account`) are relative to its own address, and nginx forwards them to `API_URL` and `ACCOUNT_API_URL`.

## What stays in the code on purpose

These do not change between environments:

- Google's public addresses (its keys, its issuer and its sign-in script).
- The Sonar organization and project keys, which name the project rather than an environment.

## Data keys

`INTAKE_DATA_KEY` and `ACCOUNT_DATA_KEY` encrypt and hash the personal data in each database. Each environment has its own keys, made with `openssl rand -base64 32`.

**Keep a safe copy of the production keys.** Without its key, the data in that database can never be read again, and changing a key needs a migration. The first start with a key converts existing data, so the key has to be set before the new version is deployed.

**Observability (User story nr 15, ADR-016):** every service writes structured JSON logs (`LOG_FORMAT`, default `ecs`) and its request metrics every `METRICS_INTERVAL` (default `PT1M`); spans are written to the log too. The Log Analytics workspace has a daily limit of 0.15 GB, set in Azure, so it stays within the free 5 GB a month. See `docs/observability.md`.

**Releases (User story nr 17, ADR-017):** `MAINTENANCE_MODE` on the front-end (default `off`) shows the maintenance page; only an approved maintenance release switches it on. The front-end image's build argument `PREVIOUS_IMAGE` (the live release, set by the pipeline) carries the previous page files. GitHub: the label `maintenance-release` and the environment `maintenance-window` (approval). See `docs/releases.md`.

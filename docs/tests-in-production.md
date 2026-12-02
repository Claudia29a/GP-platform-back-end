# Tests in production

User story nr 16. Tests before a release (unit, integration, end-to-end) prove the code works in CareBridge's own
setup. Tests in production check that it also works on the live site, with Azure, the real databases, the gateway
secret and the real settings. In production only **read-only** checks are safe: nothing is created, changed, booked
or emailed, so no fake question reaches the GP and no real time slot is taken.

| Test | When | What it checks | Where |
| --- | --- | --- | --- |
| **Smoke test** | Right after every deploy of a service or the front-end | The front-end loads with its security headers; every service is healthy; a service refuses a call without the gateway secret (403); the API refuses a request that is not signed in (401) | `scripts/smoke_test.py` (back-end), workflow `smoke-test.yml`, called by every deploy in both repositories |
| **Synthetic journey** | Every day at 16:10 UTC, after the reminder wake-up | The smoke-test patient signs in, opens Ask a question, My questions, My data and the booking page, reads the free times and signs out; the time of the first sign-in (with waking the apps) is reported | `e2e-production/synthetic-journey.prod.ts` (front-end), workflow `synthetic-journey.yml` |
| **Observability** | All the time | Errors and slow requests in the real traffic | The workbook from user story 15 |

**What does not run in production, and why:** tests that write data (a question, a reply, a booking, an email), load
tests (they would cost money and slow the site for real users; the load test runs locally) and chaos engineering (one
replica per service, so breaking something breaks it for users). Canary releases belong to the next topic, releasing
without users noticing.

**When a check fails:** a failing smoke test fails the deploy's run, GitHub emails the developer, and the DORA report
counts that deployment as a failed deployment until the next one (user story 14). A failing synthetic journey also
fails its run and emails the developer. When the apps are stopped by hand, the journey says so and passes, so a
stopped site does not send an alert every day.

**The smoke-test patient** is a normal patient account with a confirmed Gmail "+" address and its permission given. Its
address and password are GitHub secrets (`SMOKE_TEST_EMAIL`, `SMOKE_TEST_PASSWORD`) in the front-end repository, with a
backup in `~/.carebridge/smoke-test-password`; they are never in the code. The account has no questions, so it shows
up nowhere for the practice.

**Settings:** the repository variables `SITE_URL`, `ACCOUNT_URL`, `INTAKE_URL` and `MESSAGING_URL` (both repositories).

Run them by hand:
- `SITE_URL=… ACCOUNT_URL=… INTAKE_URL=… MESSAGING_URL=… python3 scripts/smoke_test.py` (back-end)
- `SITE_URL=… SMOKE_TEST_EMAIL=… SMOKE_TEST_PASSWORD=… npm run test:production` (front-end)

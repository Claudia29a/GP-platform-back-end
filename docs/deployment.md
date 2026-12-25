# Deployment: how CareBridge runs in production

Extra feature nr 2. This page describes what runs on Azure, how every part connects, where its settings and secrets
live, what happens during a deploy, and how to repair or rebuild production. How a change gets this far (the CI part)
is in `docs/ci-pipeline.md`.

## 1. What runs where

Everything runs in one Azure resource group, `rg-carebridge`, in Sweden Central (EU, so health data stays in the EU),
on an Azure for Students subscription with a hard spending limit. The rule is €0: everything stays in the free tiers.

| Resource | Azure service | Size | Why this choice |
| --- | --- | --- | --- |
| `frontend` | Container App | 0.25 CPU, 0.5 GiB, 0–1 replica | nginx serves the Angular app and forwards `/api` to the services |
| `account-service`, `intake-service`, `messaging-service` | Container Apps | 0.5 CPU, 1 GiB each, 0–1 replica | One Spring Boot service per business capability (ADR-004) |
| `cae-carebridge` | Container Apps environment, Express mode, Consumption profile | – | Pay per use; scales to zero, so no cost when nobody uses CareBridge |
| `cae-carebridge-site` | Container Apps environment, ConsumptionOnly mode, only for the front-end | – | Since 25 Dec 2026: Express environments do not support custom domains, so the front-end moved here for https://www.carebridge.click (free managed certificate; the domain's DNS is at Namecheap). Pay per use, scales to zero |
| `psql-carebridge-claudia` | PostgreSQL Flexible Server 17 | Burstable B1ms, 32 GB | One server, a separate database and user per service (ADR-005); covered by the student free tier |
| `workspace-rgcarebridge9veA` | Log Analytics | 30 days, at most 0.15 GB a day | Logs, traces and metrics of all apps (ADR-016) |
| `id-github-deploy` | Managed identity | Contributor on this resource group only | Lets GitHub deploy without a password |
| CareBridge observability | Azure Workbook | – | The dashboard |

Outside Azure: the images live in GitHub Container Registry (`ghcr.io/claudia29a/carebridge-*`, public), emails go
through Brevo, and patients can sign in with Google.

## 2. How the parts connect

```mermaid
flowchart LR
    user["Patient or staff<br/>browser"]
    subgraph azure["Azure, Sweden Central (rg-carebridge)"]
        subgraph env["Container Apps environment cae-carebridge"]
            fe["frontend<br/>nginx + Angular"]
            acc["account-service"]
            int["intake-service"]
            msg["messaging-service"]
        end
        db[("PostgreSQL B1ms<br/>account · intake · messaging")]
        logs["Log Analytics<br/>+ Workbook"]
    end
    google["Google Sign-In"]
    brevo["Brevo SMTP"]
    ghcr["GitHub Container<br/>Registry"]
    user -- "HTTPS 443" --> fe
    user -- "HTTPS, only after<br/>Continue with Google" --> google
    fe -- "HTTPS + gateway secret<br/>/api/account/" --> acc
    fe -- "HTTPS + gateway secret<br/>/api/" --> int
    fe -- "HTTPS + gateway secret<br/>/api/messaging/" --> msg
    msg -- "HTTPS, the user's own token" --> int
    int -- "public key (JWKS)" --> acc
    msg -- "public key (JWKS)" --> acc
    acc & int & msg -- "TLS 5432, own user" --> db
    acc & msg -- "SMTP 587, STARTTLS" --> brevo
    env -. "console output" .-> logs
    ghcr -. "image pull on deploy" .-> env
```

| From | To | Protocol | How the receiver knows it may answer |
| --- | --- | --- | --- |
| Browser | frontend | HTTPS (Azure ends TLS; HTTP is not allowed) | Public site; the API calls carry the user's sign-in token |
| frontend (nginx) | each service | HTTPS to the service's address | nginx adds the gateway secret header; every service refuses a request without it (ADR-013), except health checks and the public key |
| Any service | its database | PostgreSQL over TLS (`sslmode=require`, the server requires TLS) | Its own database user, with rights only on its own database |
| intake-service, messaging-service | account-service | HTTPS, `/.well-known/jwks.json` | Public key, no secret needed; used to check the Account Service's tokens |
| messaging-service | intake-service | HTTPS | The signed-in user's own token, so it never has more rights than the user (ADR-007) |
| account-service, messaging-service | Brevo | SMTP on port 587, STARTTLS required | Brevo user name and password |
| Browser | Google | HTTPS | Google's script only loads after "Continue with Google"; the services check the Google token |
| Every app | Log Analytics | Azure collects the console output | Inside Azure |

**What the gateway secret is for.** The services have external addresses, because the Express environment cannot
offer private networking for free. The gateway secret makes them refuse everything that does not come through nginx.
Data still needs a valid sign-in token on top of that.

## 3. Settings and secrets

No setting is in the code or the images; the same image runs locally, in the pipeline and on Azure, with different
settings (`docs/configuration.md` lists them all).

| Where | What | Who can read it |
| --- | --- | --- |
| Azure Container App secrets | Database passwords, data keys (AES-256), the Account Service's private token key, the gateway secret, the Brevo password, the staff email lists | Only the app they belong to, as environment variables |
| Container App settings (not secret) | Addresses of the other services and the database, mail server and port, Google client ID | Anyone with access to the resource group |
| GitHub secrets | Azure IDs for the login, SonarQube token, smoke-test account | Only the workflows |
| GitHub variables | Resource group, image prefix, the four site addresses | The workflows |
| `~/.carebridge/` on the developer's laptop | Backup of the data keys and passwords | The developer only |

## 4. What happens during a deploy

```mermaid
sequenceDiagram
    participant GH as GitHub Actions (main)
    participant GHCR as Container Registry
    participant AZ as Azure Container Apps
    participant New as New version
    participant Old as Running version
    GH->>GH: same checks again (build, tests, e2e, CVE scan)
    GH->>GHCR: push image, tagged with the commit hash
    GH->>AZ: log in with OpenID Connect (environment production, main only)
    GH->>AZ: new template: image + health probes (deploy_app.py)
    AZ->>Old: stop the running replica
    AZ->>New: start the new version
    loop until ready
        AZ->>New: readiness probe
    end
    GH->>AZ: wait until a replica started after the deploy is ready (deploy_app.py)
    GH->>New: smoke test, read-only (11 checks)
```

**What experiment 3 showed (extra feature nr 4).** A release that could not start on Azure (a setting missing in
production) was reported as "The new version is ready": the deploy script waited for any 200 from the health check,
and the old replica answered it. Azure then replaced the running replica (the revision keeps its name), so the
Intake Service was down for about 1 minute 40 seconds until the rollback. Since then the deploy script only counts a
replica started after the deploy, and stops at once when that replica keeps restarting. The smoke test had also been
skipped after every service deploy since 2 December; it now runs after each one.

**What experiment 4 showed (extra feature nr 4).** A front-end release without the `X-Frame-Options` header passed
every check before the merge and went live. The smoke test found the missing header, but its job still ended as
success: the step piped the script into `tee`, and a pipe ends with the exit code of its last command. The header was
missing for about 3½ minutes until the rollback. Since then the step passes on the script's own exit code, and a test
checks that every workflow step that pipes into `tee` does so.

- **One deploy per app at a time:** a newer deploy waits for the running one.
- **Health probes:** startup and liveness on `/actuator/health/liveness`, readiness on `/actuator/health/readiness`
  (front-end: `/healthz`). The startup probe allows up to 2 minutes, enough for a cold start.
- **Database changes** run at start-up through Flyway. Only additive changes go out in a normal release; risky ones
  only as an approved maintenance release with the maintenance page (`docs/releases.md`).
- **Users notice little:** open tabs keep working and get the new version on reload (user story 17). The new
  version replaces the running replica, so a version that cannot start takes that app down until a rollback (below).

## 5. Scale to zero and start-up

The apps scale to 0 replicas when nobody uses them and start again on the first request (up to 1 replica, 10
requests at a time). This keeps the cost at €0 but means a cold start: the images carry a class-data-sharing archive
and the services use a quick compiler, which brought the first sign-in after a start from 26.8 to 5.6 seconds.
Opening the sign-in page already wakes the services. Reminders need the Messaging Service awake in the evening, so a
GitHub workflow wakes it every day at 16:00 UTC (ADR-015). When CareBridge is not needed, the apps are stopped by hand.

## 6. Repairing and rebuilding production

| Situation | What to do |
| --- | --- |
| A release is broken | **Roll back:** Actions → `rollback` → choose the app and the full commit hash of the version to put back. It checks the app and that the image exists, deploys it with the health probes, waits until it is ready and runs the smoke test. The commit hashes are on the runs of each pipeline, or `git log --first-parent main` |
| A rollback across a maintenance release | Not safe: the old version may not understand the changed database. Restore the database (next row) or fix forward with a `hotfix` pull request |
| Data was lost or damaged | The database server keeps automatic backups for 7 days and can be restored to any moment in them (point-in-time restore, a new server). Not geo-redundant |
| A data key is lost | The encrypted personal data cannot be read anymore. The keys are backed up in `~/.carebridge/`, outside Azure |
| The production watch failed (email from GitHub) | Open the failed `production-watch` run: its summary says what is wrong. The database is not Ready: start it (`az postgres flexible-server start -g rg-carebridge -n <server>`); the services recover by themselves about a minute later. An app keeps restarting: look at its logs in Log Analytics, then roll back or fix forward |
| The apps should not run | Stop them, and start them again before use (below). Check with the site address: a stopped app answers `502 Failed to resolve route`. After a deploy Azure may say "Stopped" while the app runs; then start it and stop it again |
| Production must be rebuilt from nothing | Create the resources in section 1, the databases and their users, the secrets from section 3, then run each pipeline on `main` |

Stopping or starting all apps (use `start` instead of `stop` in the address to start them):

```bash
sub=$(az account show --query id -o tsv)
for app in account-service intake-service messaging-service frontend; do
  az rest --method post --url "https://management.azure.com/subscriptions/$sub/resourceGroups/rg-carebridge/providers/Microsoft.App/containerApps/$app/stop?api-version=2025-01-01"
done
```

Only `main` can deploy: the GitHub environment `production` (and `maintenance-window`) only accepts `main`, and the
Azure identity only trusts that environment of these two repositories.

**Production watch (extra feature nr 4).** Scheduled every 15 minutes (GitHub may start it hours late, see known limits), the workflow `production-watch.yml` asks Azure whether the
database is Ready, whether a running app keeps restarting or is not running, whether one app is stopped while the
others run, and whether the last change to an app failed
(`scripts/production_watch.py`). A problem fails the run and GitHub emails the owner. It only reads Azure's state, so it
does not wake the apps; apps switched off on purpose are not a problem. Before it, stopping the database on purpose
went unnoticed for 14 minutes.

**When the database stops answering,** each service gives up within seconds (5 s to get a connection, 10 s for an
answer) instead of letting requests hang, and the website tells users that CareBridge is temporarily unavailable.

## 7. Known limits

- **One replica per app.** A crash means a short outage until Azure restarts it; there is no second copy to take over.
- **No private network.** The Express environment has no VNet, so the services have public addresses (protected by
  the gateway secret and tokens), and the database firewall allows all Azure services. Closing this needs paid
  networking; it is listed in `docs/gdpr-checklist.md`.
- **Backups:** 7 days, in one region, and a restore was not tested on Azure, because a second server costs money.
- **Cold start:** the first user after a quiet period waits a few seconds.
- **GitHub's schedule is not punctual.** Measured in December 2026, scheduled workflows here started 6 to 20 hours
  late, and sometimes not at all; the production watch did not start once in its first hour. The watch's check works
  (it caught the stopped database when run), but it can come hours late. Run it by hand (Actions → production-watch
  → Run workflow) when in doubt. A punctual timer would be an Azure container job.
- **The watch reads Azure's state, not the apps' answers.** A service that runs but answers wrongly is only seen by the
  smoke test after a deploy and the daily synthetic journey. GitHub pauses scheduled workflows after 60 days without
  activity in the repository.
- **A broken version is not held back.** With one replica per app and the revision replaced in place, a version that
  cannot start takes its app down until the deploy fails and the rollback runs (about 2 minutes in experiment 3).
  Keeping the old version serving would need multiple revisions with traffic splitting.
- **No database, no start.** A service cannot start while the database is down; Azure keeps restarting it until the
  database is back.

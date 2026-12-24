# The CI pipeline

Extra feature nr 1. This page explains the continuous-integration part of CareBridge's CI/CD pipeline: how it was
built, what it builds, what it tests, and how GitHub enforces it, so no change reaches `main` or production without
passing it. How the result runs in production is in `docs/deployment.md`.

## 1. What the pipeline must guarantee

| Goal | How |
| --- | --- |
| Nothing reaches `main` untested | `main` only changes through a pull request, and only when the required check *gate* passed (section 6) |
| Every change is tested the same way | Every pull request runs the same workflows on clean GitHub runners; nothing is tested by hand only |
| A user story still works after any change | The end-to-end tests prove every acceptance criterion on the whole platform, on every pull request of every part |
| Quality and security do not slowly get worse | SonarQube Cloud's quality gate on new code, Trivy on every image, Dependabot and a weekly CVE scan |
| The pipeline itself cannot be quietly changed or misused | Pinned actions, read-only tokens by default, no passwords for Azure, rules on `main` (section 6) |
| Fast feedback | Only the parts that changed run; build caches; jobs run side by side (about 8 minutes, section 5) |

## 2. The pipeline at a glance

```mermaid
flowchart LR
    dev["Developer pushes a branch<br/>and opens a pull request"] --> pr{{"Pull request into main"}}
    pr --> bt["build-and-test<br/>compile, unit, component, API,<br/>integration tests, coverage,<br/>SonarQube quality gate"]
    pr --> cve["cve-scan<br/>build the image,<br/>Trivy: no fixable HIGH/CRITICAL"]
    pr --> mig["migration-check<br/>(back-end) rule for<br/>database changes"]
    pr --> scr["scripts<br/>(back-end) unit tests of<br/>the pipeline scripts"]
    bt --> e2e["e2e<br/>whole platform in Docker,<br/>Playwright, 98 acceptance tests"]
    bt & cve & mig & scr & e2e --> gate{"gate<br/>every pipeline passed?"}
    gate -- yes --> merge["Merge allowed"]
    gate -- no --> blocked["Merge blocked"]
    merge --> main["Push to main: the same checks again,<br/>then the CD part: image to GHCR,<br/>deploy, smoke test (docs/deployment.md)"]
```

Each part of CareBridge has its own workflow, which only runs when that part changed:

| Workflow | Repository | Runs on a pull request when … |
| --- | --- | --- |
| `account-service.yml`, `intake-service.yml`, `messaging-service.yml` | back-end | that service's folder, its workflow, the shared e2e or CVE workflow, or the deploy script changed |
| `frontend.yml` | front-end | anything changed |
| `migration-check.yml` | back-end | always, and again when a label changes |
| `scripts.yml` | back-end | a pipeline script changed |
| `ci-gate.yml` | both | always |

## 3. How it was built

The pipeline grew with the project. Each step was added when a user story or feedback needed it, not all at once.

| When | What was added | Why |
| --- | --- | --- |
| 7 Oct 2026 | First workflow per repository: build, test, Docker image to GHCR, deploy to Azure with OpenID Connect | Deploy early (ADR-008), so every later feature is proven on the real platform |
| 27 Oct | SonarQube Cloud analysis with its quality gate, JaCoCo and Vitest coverage | Teacher feedback: demonstrable code quality |
| 4 Nov | End-to-end tests of the whole platform in the pipeline, named after the acceptance criteria | Teacher feedback: prove the acceptance criteria through CI/CD |
| 4 Nov | Trivy CVE scan of every image, weekly scan, Dependabot | Our own code is checked by SonarQube; this checks everything we depend on |
| 4 Nov | No hard-coded settings: everything per environment comes from GitHub and Azure | Teacher feedback: think about moving to another environment |
| 11 Nov | Azure IDs moved to GitHub secrets; e2e pinned to Ubuntu 24.04 | The new Ubuntu runners broke the test browser's install |
| 17 Nov | Build caches, e2e images fully from the cache, runtime layer always rebuilt | One run took about 22 minutes; now about 8 |
| 17 Nov | Messaging Service pipeline | Third service (user story 7) |
| 2 Dec | DORA report, smoke test after every deploy, health probes, migration check, maintenance approval | User stories 14, 16 and 17 |
| 15 Dec | The gate and the rules on `main`, one deploy per app at a time, unit tests of the pipeline scripts | Extra feature 1: make the pipeline enforced, not only followed |

## 4. What it builds

| Part | Build | Result | Image |
| --- | --- | --- | --- |
| Account, Intake and Messaging Service | Gradle (Java 25, Spring Boot 4) | An executable jar, unpacked into layers | `eclipse-temurin:25-jre-alpine`, runs as a non-root user, with a class-data-sharing archive made during the build for faster cold starts |
| Front-end | `npm ci --ignore-scripts`, Angular build | Hashed JavaScript, CSS and the start page | `nginx-unprivileged` (Alpine), non-root, plus the page files of the previous release (user story 17) |

Every Dockerfile has a build stage and a small runtime stage, so compilers and source code never reach production.
The runtime stage runs `apk upgrade` and is never taken from the cache, so the newest security fixes are always in.
On `main`, images are tagged with the commit hash, so every version in production can be traced to its commit.

## 5. What it tests

| Stage | Tool | Test types | Tests | Fails the pipeline when … | Median time |
| --- | --- | --- | --- | --- | --- |
| build-and-test (services) | Gradle, JUnit 5, Mockito, Spring MockMvc, Testcontainers with a real PostgreSQL | unit, API, integration | Account 136, Intake 144, Messaging 130 | a test fails or the code does not compile | 1.5–1.8 min |
| build-and-test (front-end) | Vitest, Angular TestBed | unit, component | 224 | a test fails or the build fails | 1.3 min |
| SonarQube Cloud (in build-and-test) | SonarQube Cloud, "Sonar way" gate | static analysis, coverage | – | new code has bugs, vulnerabilities, unreviewed security hotspots, too much duplication, or under 80% coverage | (included) |
| cve-scan | Trivy (pinned by digest) | dependency and OS vulnerabilities | – | a HIGH or CRITICAL vulnerability with a fix exists in the image | 1.2–2.5 min |
| e2e | Docker Compose (3 services, 3 PostgreSQL, Mailpit, nginx), Playwright | end-to-end | 98 | a user's path through the real app, services, databases or emails breaks | 3.8–4.5 min |
| migration-check | `scripts/check_migrations.py` | rule check (9 unit tests of its own) | – | a risky database change is not labelled `maintenance-release`, or an applied migration was changed | < 0.2 min |
| scripts | Python `unittest` | unit | 43 | a pipeline script (deploy, smoke test, DORA, migrations, gate) breaks | < 0.2 min |
| gate | `scripts/ci_gate.py` | – | – | any other pipeline of the commit failed, was cancelled or timed out | waits for the others |

Test counts are the test methods on 15 December 2026 (a parameterised test counts once). Every test states its type
(`@Tag` in Java, the label in the `describe` name in Angular), and every end-to-end test is named after the acceptance
criterion it proves; the e2e job writes an acceptance report on the run page and keeps the full report for 14 days.

**Timing:** a whole run takes about 7.5–7.8 minutes (median of the last 10 runs on `main` of each pipeline, including
the deploy). Jobs run side by side; only the end-to-end tests wait for build-and-test, because there is no point
starting the whole platform when a unit test already fails.

**Why both unit and end-to-end tests:** unit, API and integration tests are fast and show exactly what broke; the
end-to-end tests are slower but prove that the parts work together the way a user uses them. Each user story gets
its BDTM risk class first, which decides how many of each it needs.

**The same tests run against both repositories.** The e2e workflow checks out the branch with the same name in the
other repository (or `main`), so a front-end change is tested against the back-end it will run with, and the other
way round.

## 6. How GitHub enforces it

Until extra feature 1, the checks were followed but not enforced: a push straight to `main` or a merge with a failing
check would have gone through. Now a ruleset on `main` in both repositories enforces the pipeline:

| Rule | Effect |
| --- | --- |
| Changes only through a pull request | A direct `git push` to `main` is refused |
| Required check: `gate` (front-end: `ci-gate / gate`), from GitHub Actions only | The merge button stays blocked until every pipeline of the pull request passed |
| No force pushes, no deleting `main` | The history that the DORA report and the deployed commit hashes rely on cannot be rewritten |
| No one may bypass | The rules hold for the owner too |

**Why a gate instead of requiring each check.** The service pipelines only run when their own folder changed. GitHub
waits forever for a required check that never runs, so requiring `build-and-test` would block every documentation
change. The gate always runs: it waits until every other pipeline of the pull request's commit has finished (each
pipeline judged by its newest run), and passes only when none failed, was cancelled or timed out.
`scripts/ci_gate.py` has 7 unit tests. After re-running a failed pipeline without a new commit, re-run the gate too.

The rules are kept in `.github/rulesets/main.json` in each repository and applied with:

```bash
gh api -X POST repos/Claudia29a/GP-platform-back-end/rulesets --input .github/rulesets/main.json
```

**More controls in the pipeline itself:**

- **Pinned actions.** Every GitHub Action is pinned to a full commit hash and Trivy to an image digest, so a moved tag
  cannot change what runs. Dependabot proposes updates (actions monthly, packages and images weekly), through the same
  pipeline: small updates grouped, each major update alone, security fixes in their own group. Java and Node major
  versions are upgraded by hand, because each is set in several places (`.github/dependabot.yml`).
- **Least privilege.** The default token of both repositories is read-only; only the deploy job may write packages and
  ask for an Azure login token.
- **No passwords for Azure.** The deploy logs in with OpenID Connect through a managed identity that only has rights on
  CareBridge's resource group and only accepts the `production` environment of these repositories.
- **Secrets stay secret.** Data keys and the gateway secret for the e2e run are made fresh for each run and masked in
  the logs; real secrets live in GitHub and Azure, never in the code.
- **No install scripts.** `npm ci --ignore-scripts` keeps dependencies from running code during the install.
- **One deploy per app at a time.** A newer deploy of the same app waits for the running one instead of overtaking it,
  so an older version can never end up live after a newer one.
- **Checks after the merge too.** On `main` the same checks run again before the deploy, because a merge can combine
  two changes that were each fine alone.

## 7. Where to find the evidence

| What | Where |
| --- | --- |
| Every run, its jobs and logs | GitHub, Actions tab of each repository |
| Acceptance report (which criterion each e2e test proved) | The run page of the e2e job, and the `e2e-report` artifact |
| CVE scan result | The run page of the cve-scan job |
| Code quality and coverage per pull request | SonarQube Cloud, organisation `claudia29a`, and its comment on the pull request |
| Why the gate passed or failed | The run page of the gate |
| The rules on `main` | Repository Settings, Rules, and `.github/rulesets/main.json` |
| Pipeline speed and stability over time | The weekly DORA report (`docs/dora-metrics.md`) |

## 8. Limits

- CareBridge has one developer, so the rules require a passing pipeline but no second person's review; with a team,
  the same ruleset would also require one approving review.
- The SonarQube Cloud Free plan only analyses pull requests into `main` and `main` itself.
- GitHub Actions minutes are free for public repositories; the pipeline would need a budget if the repositories became
  private.

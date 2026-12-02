# ADR-017 Releasing without users noticing

**Status:** Accepted on 2 December 2026.

## Context

My teacher asked how to improve and release CareBridge without users noticing (user story nr 17). Patients and GPs may be using CareBridge while a new version is deployed; they should notice nothing, and get the new version the next time they open or reload it. A test (release watch) showed what happened before: a patient with CareBridge open clicked My data after a front-end release, and the page never appeared, because the old app asked for page files the new release no longer had. Three more risks: Azure moved traffic to a new version as soon as its port was open (no health probes), a database migration could break the version that was still running, and the Express environment's support for blue-green releases is unknown (changing it was not done in this story).

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| Blue-green with revision labels | New version tested on its own address, instant switch and rollback | Needs multiple revision mode, which could not be tested on the Express environment |
| Canary (a share of users first) | Limits the damage of a bad release | One replica per service and few users: no real share to split |
| "A new version is available, please refresh" | Simple | The user notices: the opposite of the goal |
| Keep the previous release's page files, retry short gaps in reads, health probes, a rule for database changes, and a maintenance page only for risky database changes | Open tabs keep working; traffic only moves when the new version is ready; old and new run side by side safely; risky changes are planned | Database changes need care (add first, remove later); a maintenance release needs approval |

## Decision

1. **Page files of the previous release stay available.** Every front-end image carries the page files of the release that is live while it is built (`PREVIOUS_IMAGE`, only that release's own files), so an open tab keeps working; `index.html` is never cached, so a reload gets the new version.
2. **Reads retry short gaps.** The front-end quietly retries a read (GET) up to twice after a connection error or a 502, 503 or 504. Requests that send or change something are never repeated.
3. **Health probes.** Every deploy sets startup, readiness and liveness probes (`scripts/deploy_app.py`), so Azure keeps the running version until the new one is ready. Should the environment refuse probes, the image is deployed as before, with a warning.
4. **The rule for database changes.** Adding (a table, a column that may be empty or has a default, an index) is safe in a normal release. Removing, renaming or changing columns and rewriting data are only allowed as a **maintenance release**: the pull request gets the label `maintenance-release`, the deploy waits for the developer's approval (environment `maintenance-window`), and the **maintenance page** is shown while it deploys. A migration that was applied is never changed. `scripts/check_migrations.py` checks every pull request.

## Consequences

A normal release is not noticed by someone using CareBridge, which the release watch proves (43 rounds in one open tab through a release, nothing noticed). Database changes are planned as "add first, remove later", which sometimes means two releases. Run over CareBridge's history, the rule finds 8 earlier migrations that would have needed a maintenance window, including both encryption migrations. Blue-green with an instant rollback remains possible later if the environment allows multiple revisions.

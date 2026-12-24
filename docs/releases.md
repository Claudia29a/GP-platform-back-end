# Releasing without users noticing

User story nr 17 (ADR-017). A patient or GP who is using CareBridge while a new version goes live notices nothing; they
get the new version the next time they open or reload CareBridge. Only a release with risky database changes is
different: it is planned, approved, and shows a maintenance page while it runs.

## A normal release

1. **The new version starts next to the running one.** The deploy (`scripts/deploy_app.py`) sets health probes, so
   Azure only moves traffic once the new version has started and its readiness check (`/actuator/health/readiness`,
   or `/healthz` for the front-end) says it is ready. Until then the running version serves everyone.
2. **Open tabs keep working.** Each front-end image also contains the page files of the release that is live while it
   is built, so a tab with the old app can still open every page. `index.html` is never cached, so a reload brings
   the new version.
3. **Short gaps are retried.** A read (GET) that hits a connection error or a 502, 503 or 504 is quietly tried again,
   up to twice. Requests that send or change something are never repeated.
4. **Old and new work together.** The back-end is merged first, so a new back-end must still work with the front-end
   that is open in browsers, and a database migration must work with both the old and the new service.

## The rule for database changes

| Safe in a normal release | Only in a maintenance release |
| --- | --- |
| A new table | Removing a table or column (`DROP`) |
| A new column that may be empty, or has a default | Renaming (`RENAME`) |
| A new index | Changing a column's type, or making it required |
| | A new required column without a default |
| | Rewriting data (`UPDATE`, `DELETE`, `TRUNCATE`, a Java migration) |

A migration that was already applied is never changed; add a new one. The pull-request check `migration-check.yml`
(`scripts/check_migrations.py`) enforces this. To remove or rename something safely, use two releases: first add the
new column and write to both, later remove the old one in a maintenance release.

## A maintenance release

1. Give the pull request the label `maintenance-release`; the migration check then passes.
2. After the merge, the deploy waits for your approval (GitHub environment `maintenance-window`): approve it at a quiet,
   announced time.
3. The deploy switches the maintenance page on (`MAINTENANCE_MODE=on` on the front-end), deploys, waits until the new
   version is ready, and switches it off again. The page says CareBridge is being updated, nothing sent is lost, and
   to call the practice or 112 when it is urgent; it refreshes itself every minute.

Try the maintenance page locally: `MAINTENANCE_MODE=on docker compose up -d frontend` (and without it to switch off).

## Proof: the release watch

`e2e-production/release-watch.prod.ts` (front-end) plays a patient with CareBridge open in one tab who keeps using it,
never reloading, while a release goes live, and counts everything a user would notice. Run it, then start a release
during phase 1:

`WATCH_RELEASE=1 SITE_URL=… SMOKE_TEST_EMAIL=… SMOKE_TEST_PASSWORD=… npx playwright test -c playwright.production.config.ts release-watch`

| Release | Result |
| --- | --- |
| Before user story 17 (local) | After the release, the patient clicked My data and the page never appeared |
| After user story 17 (local) | 43 rounds through CareBridge in one tab, nothing a user would notice |

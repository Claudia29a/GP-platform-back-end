# DORA metrics

User story nr 14. CareBridge measures its software delivery with the five DORA metrics (https://dora.dev/guides/dora-metrics/),
per service, as DORA advises. The weekly workflow `dora-metrics.yml` (back-end repository, Mondays 07:00 UTC, or run it by
hand under Actions) shows the report on its run page; `scripts/dora.py` calculates it and `scripts/test_dora.py` tests it.

| Metric (DORA group) | DORA's definition | How CareBridge measures it |
| --- | --- | --- |
| Deployment frequency (throughput) | The number of deployments over a period | Successful `deploy` jobs of runs on main, per service |
| Change lead time (throughput) | From a commit in version control to deployed in production | For every commit of the pull request behind a deployment: deploy finished minus commit time; the median |
| Failed deployment recovery time (throughput) | Time to recover from a deployment that needs immediate intervention | From the failed deployment to the rollback or the `hotfix` deployment that repaired it, whichever came first |
| Change fail rate (instability) | Share of deployments that need immediate intervention, such as a rollback or hotfix | Deployments whose smoke test failed right after the deploy (user story nr 16), whose next deployment of that service came from a pull request labelled `hotfix`, or that production was rolled back from with the `rollback` workflow (extra feature nr 4). A drill that puts the same version back afterwards is not counted |
| Deployment rework rate (instability) | Share of deployments that are unplanned, because of an incident in production | Deployments from a pull request labelled `hotfix` |

**Label `hotfix`:** a pull request that repairs something that went wrong in production gets the label `hotfix` (it exists in
both repositories). Without it, the instability metrics cannot see the repair.

**Rollbacks (extra feature nr 4):** experiment 3 showed that a release repaired only by a rollback was not counted, because its
smoke test was skipped and its hotfix never deployed. The report now also reads the runs of the `rollback` workflow:
their name says the app and the version put back (older runs: their log).

**Next to DORA:** "Stopped before production" counts runs on main that failed before deploying, for example when Maven
Central refused a download; they never reached users, so they are not failed deployments. "Needed a re-run" counts
deployments that only succeeded after running again.

**Thresholds:** DORA's guide gives no fixed numbers for good or bad, and warns against turning a metric into a target. The
report is used to compare CareBridge with itself over time; DORA's Quick Check (https://dora.dev/quickcheck/) compares it
with the industry.

Run it locally: `GITHUB_TOKEN=$(gh auth token) python3 scripts/dora.py`

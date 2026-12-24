"""
User story nr 14: CareBridge's DORA software delivery metrics, measured from GitHub (https://dora.dev/guides/dora-metrics/).

Per service, as DORA advises, for the last 30 and 90 days:
- Deployment frequency: successful `deploy` jobs of runs on main.
- Change lead time: for every commit of the pull request behind a deployment, from the commit to the end of the deploy.
- Change fail rate: deployments whose next deployment of the same service came from a pull request labelled `hotfix`,
  whose smoke test failed, or that production was rolled back from (extra feature nr 4).
- Deployment rework rate: deployments that came from a pull request labelled `hotfix`.
- Failed deployment recovery time: from the failed deployment to the rollback or the next deployment, whichever came first.
Also, outside DORA: runs on main that stopped before production, and runs that needed a re-run.

Extra feature nr 3, teacher's feedback ("validate if failing runs also are measured"): every attempt of a run is read,
so a re-run cannot hide a failure; the smoke test's own report is read, so a failed check counts even when the job
ended green; a deploy that failed at the Azure step counts as a failed deployment, also from the rollback workflow;
and the report lists every run with how it was counted.

Run locally:  GITHUB_TOKEN=$(gh auth token) python3 scripts/dora.py
The weekly workflow `dora-metrics.yml` runs it and shows the report on the run page.
"""

import argparse
import json
import os
import re
import statistics
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone

import smoke_test

OWNER = os.environ.get("GITHUB_REPOSITORY_OWNER", "Claudia29a")
# (repository, workflow file, service name): one row per deployable part of CareBridge.
SERVICES = [
    (f"{OWNER}/GP-platform-back-end", "account-service.yml", "account-service"),
    (f"{OWNER}/GP-platform-back-end", "intake-service.yml", "intake-service"),
    (f"{OWNER}/GP-platform-back-end", "messaging-service.yml", "messaging-service"),
    (f"{OWNER}/GP-platform-front-end", "frontend.yml", "frontend"),
]
DEPLOY_JOB = "deploy"
# The steps that change production; a failure there means the change reached Azure (extra feature nr 3).
DEPLOY_STEP = "Deploy to Azure Container Apps"
ROLLBACK_STEP = "Deploy the earlier version"
# Extra feature nr 4: the rollback workflow, for every app. Its runs are named "rollback <app> to <version>"; older
# runs, from before that name, show the app and the version in their log.
ROLLBACK = (f"{OWNER}/GP-platform-back-end", "rollback.yml")
ROLLBACK_NAME = re.compile(r"^rollback (\S+) to (\S+)$")
HOTFIX_LABEL = "hotfix"


@dataclass
class Deployment:
    service: str
    finished: datetime
    sha: str
    commit_times: list = field(default_factory=list)
    hotfix: bool = False
    smoke_failed: bool = False  # user story nr 16: the smoke test right after the deploy failed
    deployed: bool = True  # False: every deploy of this change failed (extra feature nr 3)
    deploy_failed: bool = False  # a deploy of this change failed at the Azure step, in any attempt
    failed_at: datetime | None = None  # when that failed deploy ended, if a later attempt then deployed it
    smoke_blocked: bool = False  # the smoke test failed only because another app was stopped on purpose


@dataclass
class Rollback:
    service: str
    finished: datetime
    version: str  # the commit that was put back


@dataclass
class Stopped:
    service: str
    at: datetime
    reason: str  # "failed": never reached production; "re-run": reached it only after running again


@dataclass
class Result:
    deployments: int
    per_week: float
    median_lead_time: timedelta | None
    change_fail_rate: float | None
    rework_rate: float | None
    median_recovery_time: timedelta | None
    stopped: int
    re_runs: int
    smoke_blocked: int = 0


def rolled_back_after(deployment: Deployment, rollbacks: list) -> timedelta | None:
    """How long after `deployment` production was rolled back from it, or None. `rollbacks` are those of the same
    service before its next deployment. A drill, where the same version is put back afterwards, is no failure."""
    ordered = sorted(rollbacks, key=lambda r: r.finished)
    away = next((r for r in ordered if r.version != deployment.sha), None)
    if away is None or any(r.version == deployment.sha for r in ordered if r.finished > away.finished):
        return None
    return away.finished - deployment.finished


def metrics(deploys: list, stopped: list, days: int, end: datetime, rollbacks: list = ()) -> Result:
    """The DORA metrics of one service over the `days` before `end`. `deploys` may reach back further, so a
    deployment just before the period can still be matched with its hotfix or rollback."""
    start = end - timedelta(days=days)
    ordered = sorted(deploys, key=lambda d: d.finished)
    attempted = [d for d in ordered if start <= d.finished <= end]  # also the deploys that failed (fail rate)
    in_period = [d for d in attempted if d.deployed]  # what reached production (frequency, lead time, rework)
    recovery = {}  # failed deployment's place in `ordered` -> time until production was repaired
    for i, previous in enumerate(ordered):
        following = ordered[i + 1] if i + 1 < len(ordered) else None
        times = []
        if following and (following.hotfix or previous.smoke_failed or (previous.deploy_failed and not previous.deployed)):
            times.append(following.finished - previous.finished)
        if previous.deploy_failed and previous.deployed:
            times.append(previous.finished - (previous.failed_at or previous.finished))
        before_next = [r for r in rollbacks if r.finished > previous.finished and (not following or r.finished < following.finished)]
        if (rolled := rolled_back_after(previous, before_next)) is not None:
            times.append(rolled)
        if times:
            recovery[i] = min(times)
    failed = sum(1 for i in recovery if start <= ordered[i].finished <= end)
    recoveries = [took for i, took in recovery.items() if start <= ordered[i].finished + took <= end]
    lead_times = [d.finished - commit for d in in_period for commit in d.commit_times]
    count = len(in_period)
    return Result(
        deployments=count,
        per_week=count / (days / 7),
        median_lead_time=statistics.median(lead_times) if lead_times else None,
        change_fail_rate=failed / len(attempted) if attempted else None,
        rework_rate=sum(d.hotfix for d in in_period) / count if count else None,
        median_recovery_time=statistics.median(recoveries) if recoveries else None,
        stopped=sum(1 for s in stopped if s.reason == "failed" and start <= s.at <= end),
        re_runs=sum(1 for s in stopped if s.reason == "re-run" and start <= s.at <= end),
        smoke_blocked=sum(1 for d in in_period if d.smoke_blocked),
    )


# Extra feature nr 3: the answer levels of DORA's 2025 survey (2025 DORA State of AI-assisted Software Development,
# figures 11-15, pages 20-21), best level first, each with the share of respondents at that level or better ("top %").
# Each entry: (the worst value still in this level, the level's words, top %). Frequency is in deployments per week.
DAY, WEEK, MONTH = timedelta(days=1), timedelta(weeks=1), timedelta(days=30)
SURVEY_2025 = {
    "frequency": [(14, "On demand (multiple deploys per day)", 16.2), (7, "Between once per hour and once per day", 22.7),
                  (1, "Between once per day and once per week", 44.6), (12 / 52, "Between once per week and once per month", 76.1),
                  (1 / 26, "Between once per month and once every six months", 96.4), (0, "Fewer than once per six months", 100.0)],
    "lead_time": [(timedelta(hours=1), "Less than one hour", 9.4), (DAY, "Less than one day", 24.4),
                  (WEEK, "Between one day and one week", 56.4), (MONTH, "Between one week and one month", 84.7),
                  (6 * MONTH, "Between one month and six months", 98.0), (None, "More than six months", 100.0)],
    "recovery": [(timedelta(hours=1), "Less than one hour", 21.3), (DAY, "Less than one day", 56.5),
                 (WEEK, "Between one day and one week", 84.5), (MONTH, "Between one week and one month", 93.9),
                 (6 * MONTH, "Between one month and six months", 98.8), (None, "More than six months", 100.0)],
    "change_fail_rate": [(0.02, "0%-2%", 8.5), (0.04, "2%-4%", 16.7), (0.08, "4%-8%", 36.2), (0.16, "8%-16%", 62.2),
                         (0.32, "16%-32%", 81.6), (0.64, "32%-64%", 94.1), (None, ">64%", 100.0)],
    "rework_rate": [(0.02, "0%-2%", 6.9), (0.04, "2%-4%", 12.8), (0.08, "4%-8%", 26.5), (0.16, "8%-16%", 52.6),
                    (0.32, "16%-32%", 77.3), (0.64, "32%-64%", 92.7), (None, ">64%", 100.0)],
}


def benchmark(metric: str, value) -> tuple | None:
    """(level, top %) of a value in DORA's 2025 survey, or None when there is no value. Frequency counts down (more is
    better), the others count up (less is better)."""
    if value is None:
        return None
    for limit, words, top in SURVEY_2025[metric]:
        if metric == "frequency":
            if value >= limit:
                return words, top
        elif limit is None or value < limit:
            return words, top
    return None


def compared(metric: str, value) -> str:
    found = benchmark(metric, value)
    return "n/a" if found is None else f"{found[0]} (top {round(found[1])}%)"


def parse_time(text: str) -> datetime:
    return datetime.fromisoformat(text.replace("Z", "+00:00"))


def deploy_job(jobs: list) -> dict | None:
    return next((job for job in jobs if job.get("name") == DEPLOY_JOB), None)


def failed_at_step(job: dict | None, step: str) -> bool:
    return bool(job) and job.get("conclusion") == "failure" and any(
        s.get("name") == step and s.get("conclusion") == "failure" for s in job.get("steps", []))


def failed_checks(log: str) -> list:
    """The reason of every check the smoke test's report marks as failed ("| ❌ | <check> | <reason> |")."""
    return [line.split("| ❌ |", 1)[1].split("|")[1].strip() for line in log.splitlines() if "| ❌ |" in line]


def smoke_verdict(jobs: list, logs: dict) -> tuple:
    """(failed, blocked) over the smoke-test jobs of every attempt. Failed: a check failed, read from the report, so a
    green job with a failed check counts; a failed job without a readable report counts too. Blocked: only checks of
    an app that was stopped on purpose failed, which says nothing about the release."""
    failed = blocked = False
    for job in jobs:
        if not job.get("name", "").startswith("smoke-test") or job.get("conclusion") not in ("success", "failure"):
            continue
        log = logs.get(job.get("id"))
        reasons = failed_checks(log) if log else []
        if any(r != smoke_test.STOPPED for r in reasons) or (job["conclusion"] == "failure" and not reasons):
            failed = True
        elif reasons:
            blocked = True
    return failed, blocked and not failed


def deployment_from(service: str, run: dict, jobs: list, pull: dict | None, commits: list,
                    earlier: list = (), logs: dict | None = None) -> Deployment | None:
    """A run on main is a deployment when a deploy job succeeded or failed at the Azure step. `jobs` are those of the
    run's last attempt, `earlier` the jobs of each earlier attempt, `logs` the smoke-test logs by job id. Merge commits
    are left out of the lead time."""
    every = [job for attempt in [*earlier, jobs] for job in attempt]
    deploys = [job for job in every if job.get("name") == DEPLOY_JOB]
    done = next((job for job in reversed(deploys) if job.get("conclusion") == "success"), None)
    broke = [job for job in deploys if failed_at_step(job, DEPLOY_STEP)]
    if not done and not broke:
        return None
    smoke_failed, smoke_blocked = smoke_verdict(every, logs or {})
    own_commits = [c for c in commits if len(c.get("parents", [])) <= 1]
    return Deployment(
        service=service,
        finished=parse_time((done or broke[-1])["completed_at"]),
        sha=run["head_sha"],
        commit_times=[parse_time(c["commit"]["committer"]["date"]) for c in own_commits],
        hotfix=bool(pull) and any(label.get("name") == HOTFIX_LABEL for label in pull.get("labels", [])),
        smoke_failed=smoke_failed,
        deployed=done is not None,
        deploy_failed=bool(broke),
        failed_at=parse_time(broke[0]["completed_at"]) if broke and done else None,
        smoke_blocked=smoke_blocked,
    )


def failed_rollback_from(run: dict, jobs: list, log: str) -> Deployment | None:
    """A rollback run that failed while deploying: the version it put on Azure did not work, so it is a failed
    deployment (extra feature nr 4, experiment 3's proof). A run that failed before deploying changed nothing."""
    job = next((j for j in jobs if j.get("name") == "rollback"), None)
    if run.get("conclusion") != "failure" or not failed_at_step(job, ROLLBACK_STEP):
        return None
    target = app_and_version(run, log)
    if target is None:
        return None
    return Deployment(service=target[0], finished=parse_time(job["completed_at"]), sha=target[1], deployed=False, deploy_failed=True)


def app_and_version(run: dict, log: str) -> tuple | None:
    if named := ROLLBACK_NAME.match(run.get("display_title", "")):
        return named.groups()
    app, version = re.search(r"\bAPP: (\S+)", log), re.search(r"\bVERSION: (\S+)", log)
    return (app.group(1), version.group(1)) if app and version else None


def rollback_from(run: dict, log: str) -> Rollback | None:
    """A successful run of the rollback workflow, with the app and version from its name or else from its log."""
    if run.get("conclusion") != "success" or (target := app_and_version(run, log)) is None:
        return None
    return Rollback(service=target[0], finished=parse_time(run["updated_at"]), version=target[1])


def stopped_from(service: str, run: dict, jobs: list) -> Stopped | None:
    """A run on main that never deployed, or that deployed only after a re-run."""
    job = deploy_job(jobs)
    deployed = bool(job) and job.get("conclusion") == "success"
    when = parse_time(run["updated_at"])
    if not deployed and run.get("conclusion") in ("failure", "timed_out", "cancelled"):
        return Stopped(service=service, at=when, reason="failed")
    if deployed and run.get("run_attempt", 1) > 1:
        return Stopped(service=service, at=when, reason="re-run")
    return None


def duration(value: timedelta | None) -> str:
    if value is None:
        return "n/a"
    minutes = value.total_seconds() / 60
    if minutes < 60:
        return f"{round(minutes)} min"
    if minutes < 48 * 60:
        return f"{minutes / 60:.1f} h"
    return f"{minutes / 1440:.1f} days"


def percent(value: float | None) -> str:
    return "n/a" if value is None else f"{value:.0%}"


def rolled_back(deploys: list, rollbacks: list) -> list:
    """The deployments of one service that production was rolled back from (the rule of `metrics`)."""
    ordered = sorted(deploys, key=lambda d: d.finished)
    found = []
    for i, deployment in enumerate(ordered):
        following = ordered[i + 1] if i + 1 < len(ordered) else None
        before_next = [r for r in rollbacks if r.finished > deployment.finished and (not following or r.finished < following.finished)]
        if rolled_back_after(deployment, before_next) is not None:
            found.append(deployment)
    return found


def counted_as(deployment: Deployment | None, halt: Stopped | None, rolled_back: bool = False) -> str:
    """How the report counted one run, in words, for the list of every run."""
    if deployment is None:
        return "stopped before production" if halt and halt.reason == "failed" else "not counted (nothing deployed)"
    words = ["deployment" if deployment.deployed else "failed deployment (the deploy to Azure failed)"]
    if deployment.deployed and deployment.deploy_failed:
        words.append("failed deployment: a deploy to Azure failed before the re-run")
    if deployment.smoke_failed:
        words.append("failed deployment: smoke test failed")
    if rolled_back:
        words.append("failed deployment: rolled back")
    if deployment.smoke_blocked:
        words.append("smoke test blocked by a stopped app")
    if deployment.hotfix:
        words.append("hotfix (rework)")
    if halt and halt.reason == "re-run":
        words.append("needed a re-run")
    return "; ".join(words)


def report(periods: dict, end: datetime, ledger: list = ()) -> str:
    """Markdown for the workflow's run page: one table per period, one row per service."""
    lines = [
        "# DORA metrics for CareBridge",
        "",
        f"Measured on {end:%d %B %Y, %H:%M} UTC from the GitHub pipelines, per service (https://dora.dev/guides/dora-metrics/).",
        "",
    ]
    for days, per_service in periods.items():
        lines += [
            f"## Last {days} days",
            "",
            "| Service | Deployments | Per week | Median change lead time | Change fail rate | Deployment rework rate "
            "| Median failed deployment recovery time | Stopped before production | Needed a re-run "
            "| Smoke test blocked by a stopped app |",
            "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
        ]
        for service, r in per_service.items():
            lines.append(
                f"| {service} | {r.deployments} | {r.per_week:.1f} | {duration(r.median_lead_time)} | {percent(r.change_fail_rate)} "
                f"| {percent(r.rework_rate)} | {duration(r.median_recovery_time)} | {r.stopped} | {r.re_runs} | {r.smoke_blocked} |"
            )
        lines.append("")
    first = min(periods)
    lines += [
        f"## Compared with DORA's 2025 survey (last {first} days)",
        "",
        "Each number placed in the answer levels of DORA's 2025 survey of nearly 5,000 professionals; \"top 9%\" means 9% of",
        "the respondents are at this level or better. It shows where CareBridge stands, and is not a target: DORA warns",
        "that turning these metrics into goals invites gaming them (https://dora.dev/guides/dora-metrics/).",
        "",
        "| Service | Deployment frequency | Change lead time | Change fail rate | Deployment rework rate | Failed deployment recovery time |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    for service, r in periods[first].items():
        lines.append(
            f"| {service} | {compared('frequency', r.per_week)} | {compared('lead_time', r.median_lead_time)} "
            f"| {compared('change_fail_rate', r.change_fail_rate)} | {compared('rework_rate', r.rework_rate)} "
            f"| {compared('recovery', r.median_recovery_time)} |"
        )
    lines.append("")
    lines += [
        "**How to read this:** a deployment is a successful `deploy` job on main. A deployment counts as failed when its smoke",
        f"test failed, or when the next deployment of that service came from a pull request labelled `{HOTFIX_LABEL}` (that pull",
        "request is the rework), or when production was rolled back from it (not a drill that put the same version back);",
        "the time until the rollback or the next deployment, whichever came first, is the recovery time. \"Stopped before production\" are runs on main that failed before deploying",
        "(they never reached users, so they are not failed deployments); \"Needed a re-run\" deployed only after running again.",
        "Every attempt of a run is read, so a re-run cannot hide a failure, and the smoke test's own report is read, so a failed",
        "check counts even when its job ended green. A deploy that failed at the Azure step counts as a failed deployment (in the",
        "change fail rate, not in the frequency). \"Smoke test blocked by a stopped app\": only checks of an app that was stopped",
        "on purpose failed; that is not a failure of the release, so it is shown here instead of in the change fail rate.",
    ]
    if ledger:
        lines += ["", "<details><summary>Every run, and how it was counted</summary>", "",
                  "| Service | Run | Date (UTC) | Counted as |", "| --- | --- | --- | --- |"]
        lines += [f"| {service} | [{url.rsplit('/', 1)[-1]}]({url}) | {when:%Y-%m-%d %H:%M} | {words} |"
                  for service, url, when, words in sorted(ledger, key=lambda row: row[2], reverse=True)]
        lines += ["", "</details>"]
    return "\n".join(lines)


class GitHub:
    """A small, read-only client for the public GitHub API."""

    def __init__(self, token: str | None):
        self.token = token

    def get(self, path: str, **params) -> dict | list:
        url = f"https://api.github.com{path}"
        if params:
            url += "?" + urllib.parse.urlencode(params)
        request = urllib.request.Request(url, headers={"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"})
        if self.token:
            request.add_header("Authorization", f"Bearer {self.token}")
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)

    def runs(self, repo: str, workflow: str, since: datetime) -> list:
        found, page = [], 1
        while True:
            # Every event on main (pushes and runs started by hand), except pull requests, which never deploy.
            batch = self.get(f"/repos/{repo}/actions/workflows/{workflow}/runs", branch="main", status="completed",
                             created=f">={since:%Y-%m-%d}", per_page=100, page=page)["workflow_runs"]
            found += [run for run in batch if run.get("event") != "pull_request"]
            if len(batch) < 100:
                return found
            page += 1

    def jobs(self, repo: str, run_id: int) -> list:
        return self.get(f"/repos/{repo}/actions/runs/{run_id}/jobs", per_page=100)["jobs"]

    def earlier_attempts(self, repo: str, run: dict) -> list:
        """The jobs of every attempt before the last one."""
        return [self.get(f"/repos/{repo}/actions/runs/{run['id']}/attempts/{n}/jobs", per_page=100)["jobs"]
                for n in range(1, run.get("run_attempt", 1))]

    def smoke_logs(self, repo: str, jobs: list) -> dict:
        """The logs of the smoke-test jobs, by job id. Reading logs needs a token; without one there are none."""
        logs = {}
        for job in jobs:
            if job.get("name", "").startswith("smoke-test") and job.get("conclusion") in ("success", "failure"):
                if text := self.log(repo, job["id"]):
                    logs[job["id"]] = text
        return logs

    def log(self, repo: str, job_id: int) -> str:
        """A job's log, or "" when GitHub has none to give (no token, or the log has expired)."""
        try:
            return self.text(f"/repos/{repo}/actions/jobs/{job_id}/logs")
        except urllib.error.HTTPError:
            return ""

    def text(self, path: str) -> str:
        """A plain-text answer, such as a job log; the token is not sent on to where GitHub redirects."""
        request = urllib.request.Request(f"https://api.github.com{path}")
        if self.token:
            request.add_unredirected_header("Authorization", f"Bearer {self.token}")
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.read().decode("utf-8", "replace")

    def rollbacks(self, since: datetime) -> list:
        repo, workflow = ROLLBACK
        runs = self.get(f"/repos/{repo}/actions/workflows/{workflow}/runs", status="completed",
                        created=f">={since:%Y-%m-%d}", per_page=100)["workflow_runs"]
        found, failed = [], []
        for run in runs:
            if run.get("conclusion") not in ("success", "failure"):
                continue
            jobs = self.jobs(repo, run["id"])
            log = ""
            if not ROLLBACK_NAME.match(run.get("display_title", "")):
                job = next((j for j in jobs if j.get("name") == "rollback"), None)
                log = self.log(repo, job["id"]) if job else ""
            if (rollback := rollback_from(run, log)) is not None:
                found.append(rollback)
            if (broken := failed_rollback_from(run, jobs, log)) is not None:
                failed.append((broken, run["html_url"]))
        return found, failed

    def pull_and_commits(self, repo: str, sha: str) -> tuple:
        pulls = self.get(f"/repos/{repo}/commits/{sha}/pulls")
        pull = next((p for p in pulls if p.get("merge_commit_sha") == sha), pulls[0] if pulls else None)
        if pull:
            return pull, self.get(f"/repos/{repo}/pulls/{pull['number']}/commits", per_page=100)
        return None, [self.get(f"/repos/{repo}/commits/{sha}")]


def collect(github: GitHub, since: datetime) -> tuple:
    """Deployments, stopped runs and rollbacks per service, and the ledger: every run with how it was counted."""
    deploys, stopped, ledger = {}, {}, []
    for repo, workflow, service in SERVICES:
        deploys[service], stopped[service] = [], []
        for run in github.runs(repo, workflow, since):
            jobs = github.jobs(repo, run["id"])
            earlier = github.earlier_attempts(repo, run)
            found = None
            if any(job.get("name") == DEPLOY_JOB and job.get("conclusion") in ("success", "failure") for a in [*earlier, jobs] for job in a):
                pull, commits = github.pull_and_commits(repo, run["head_sha"])
                logs = github.smoke_logs(repo, [job for attempt in [*earlier, jobs] for job in attempt])
                found = deployment_from(service, run, jobs, pull, commits, earlier=earlier, logs=logs)
            if found is not None:
                deploys[service].append(found)
            halt = stopped_from(service, run, jobs) if found is None or found.deployed else None
            if halt is not None:
                stopped[service].append(halt)
            ledger.append((service, run["html_url"], parse_time(run["created_at"]), found, halt))
    rollbacks = {}
    done, failed = github.rollbacks(since)
    for rollback in done:
        rollbacks.setdefault(rollback.service, []).append(rollback)
    for broken, url in failed:
        deploys.setdefault(broken.service, []).append(broken)
    back = [id(d) for s in deploys for d in rolled_back(deploys[s], rollbacks.get(s, []))]
    rows = [(s, url, when, counted_as(found, halt, rolled_back=id(found) in back)) for s, url, when, found, halt in ledger]
    rows += [(b.service, url, b.finished, "failed deployment (a rollback run deployed a version that did not work)") for b, url in failed]
    return deploys, stopped, rollbacks, rows


def main() -> int:
    parser = argparse.ArgumentParser(description="CareBridge's DORA metrics from GitHub.")
    parser.add_argument("--days", type=int, action="append", help="period in days (default: 30 and 90)")
    parser.add_argument("--json", help="also write the numbers to this file")
    args = parser.parse_args()
    periods = args.days or [30, 90]
    end = datetime.now(timezone.utc)
    # A month extra, so a failed deployment just before the period still finds its hotfix.
    deploys, stopped, rollbacks, ledger = collect(GitHub(os.environ.get("GITHUB_TOKEN")), end - timedelta(days=max(periods) + 30))
    results = {days: {s: metrics(deploys[s], stopped.get(s, []), days, end, rollbacks.get(s, [])) for s in deploys} for days in periods}
    start = end - timedelta(days=max(periods))
    print(report(results, end, [row for row in ledger if row[2] >= start]))
    if args.json:
        with open(args.json, "w", encoding="utf-8") as file:
            json.dump({str(days): {s: {k: str(v) for k, v in vars(r).items()} for s, r in per.items()} for days, per in results.items()},
                      file, indent=2)
    return 0


if __name__ == "__main__":
    sys.exit(main())

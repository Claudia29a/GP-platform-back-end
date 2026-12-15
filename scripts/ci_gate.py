"""
Extra feature nr 1: the gate. GitHub can require checks before a pull request may be merged, but the service
pipelines only run when their own folder changed, and a required check that never runs blocks the merge forever. So
GitHub requires one check, the gate, which always runs: it waits until every other pipeline of the pull request's
commit has finished, and passes only when none of them failed.

Run locally:  GITHUB_TOKEN=$(gh auth token) python3 scripts/ci_gate.py --repo Claudia29a/GP-platform-back-end --sha <commit>
The workflow `ci-gate.yml` runs it on every pull request (in the front-end repository through the same workflow).
"""

import argparse
import json
import os
import sys
import time
import urllib.request

PASSED = {"success", "skipped", "neutral"}


def newest_per_pipeline(runs: list) -> list:
    """Each pipeline counts with its newest run only, so a failure that a later commit or a re-run fixed no longer counts."""
    newest = {}
    for run in runs:
        key = run["workflow_id"]
        if key not in newest or run["run_number"] > newest[key]["run_number"]:
            newest[key] = run
    return list(newest.values())


def verdict(runs: list, own_run_id: int) -> tuple:
    """("wait" | "pass" | "fail", message) for the pipelines of one commit, leaving out the gate's own runs: also an
    earlier one, cancelled when a label started a new gate run (extra feature nr 4)."""
    own_workflow = next((r["workflow_id"] for r in runs if r["id"] == own_run_id), None)
    others = newest_per_pipeline([r for r in runs if r["id"] != own_run_id and r["workflow_id"] != own_workflow
                                  and r.get("event") == "pull_request"])
    running = [r["name"] for r in others if r["status"] != "completed"]
    if running:
        return "wait", "Waiting for: " + ", ".join(sorted(running))
    failed = [f"{r['name']} ({r['conclusion']})" for r in others if r["conclusion"] not in PASSED]
    if failed:
        return "fail", "Failed: " + ", ".join(sorted(failed))
    names = ", ".join(sorted(r["name"] for r in others)) or "none (nothing else had to run)"
    return "pass", "Passed: " + names


def runs_for(repo: str, sha: str, token: str | None) -> list:
    request = urllib.request.Request(f"https://api.github.com/repos/{repo}/actions/runs?head_sha={sha}&per_page=100",
                                     headers={"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"})
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)["workflow_runs"]


def main() -> int:
    parser = argparse.ArgumentParser(description="Wait for every pipeline of a commit and pass only if they all passed.")
    parser.add_argument("--repo", required=True)
    parser.add_argument("--sha", required=True)
    parser.add_argument("--own-run-id", type=int, default=0)
    parser.add_argument("--start-delay", type=int, default=30, help="seconds to wait first, so every pipeline has started")
    parser.add_argument("--interval", type=int, default=20)
    parser.add_argument("--timeout", type=int, default=45 * 60)
    args = parser.parse_args()
    token = os.environ.get("GITHUB_TOKEN")
    time.sleep(args.start_delay)
    deadline = time.monotonic() + args.timeout
    while True:
        state, message = verdict(runs_for(args.repo, args.sha, token), args.own_run_id)
        print(message, flush=True)
        if state != "wait":
            return 0 if state == "pass" else 1
        if time.monotonic() > deadline:
            print("::error::The other pipelines did not finish in time.")
            return 1
        time.sleep(args.interval)


if __name__ == "__main__":
    sys.exit(main())

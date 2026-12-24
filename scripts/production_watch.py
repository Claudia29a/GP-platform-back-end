"""
Extra feature nr 4: the production watch. Breaking the database on purpose showed that nobody was told: the site was
half down for 14 minutes and no check ran. The workflow `production-watch.yml` runs this every 15 minutes. It only asks
Azure how things stand (it never calls the apps, so it never wakes them and costs no Azure compute):

- the database is not Ready while an app is running;
- a running app that is not running (Azure: NotRunning) or keeps restarting without becoming ready;
- the last change to an app failed;
- one app stopped while the others run (the apps are only switched off all together).

A problem fails the run, and GitHub emails the repository owner. Everything switched off on purpose (apps stopped to
save the free credit) is not a problem.

Run locally (after az login):  python3 scripts/production_watch.py --group rg-carebridge --database <server name>
"""

import argparse
import json
import os
import subprocess
import sys
from dataclasses import dataclass

# A replica that is not ready and restarted this often is in a crash loop, not starting normally.
RESTARTS_FOR_CRASH_LOOP = 2


@dataclass
class Replica:
    ready: bool
    restarts: int
    state: str


@dataclass
class App:
    name: str
    status: str
    provisioning: str
    replicas: list


def problems(database_state: str, apps: list) -> list:
    """What is wrong in production now, as sentences; empty when all is well or everything is switched off."""
    running = [a for a in apps if a.status == "Running"]
    found = []
    if running and database_state != "Ready":
        found.append(f"The database is {database_state}, while {', '.join(a.name for a in running)} run.")
    # The apps are switched off all together (docs/deployment.md); one stopped while others run is part of the site down.
    if running:
        names = ", ".join(a.name for a in running)
        found += [f"{a.name} is stopped while {names} run: part of CareBridge is down."
                  for a in apps if a.status == "Stopped"]
    for a in running:
        if a.provisioning == "Failed":
            found.append(f"{a.name}: the last change to the app failed (Azure: Failed).")
        for r in a.replicas:
            if r.ready:
                continue
            if r.state == "NotRunning":
                found.append(f"{a.name} is not running (Azure: NotRunning).")
            elif r.restarts >= RESTARTS_FOR_CRASH_LOOP:
                found.append(f"{a.name} keeps restarting and is not ready ({r.restarts} restarts).")
    return found


def parse_app(shown: dict, replicas: list) -> App:
    """From `az containerapp show` and `az containerapp replica list` to an App."""
    props = shown.get("properties", {})
    parsed = []
    for r in replicas:
        rp = r.get("properties", {})
        container = (rp.get("containers") or [{}])[0]
        parsed.append(Replica(bool(container.get("ready", False)), int(container.get("restartCount") or 0),
                              rp.get("runningState") or "Unknown"))
    return App(shown["name"], props.get("runningStatus") or "Unknown", props.get("provisioningState") or "Unknown", parsed)


def report(database_state: str, apps: list, found: list) -> str:
    lines = ["## Production watch", "", f"Database: {database_state}", ""]
    lines += [f"- {a.name}: {a.status}, {len(a.replicas)} replica(s) "
              f"({sum(r.ready for r in a.replicas)} ready)" for a in apps]
    lines.append("")
    if found:
        lines += ["**Problems:**", ""] + [f"- {p}" for p in found]
        lines += ["", "What to do: docs/deployment.md, section on repairing production."]
    else:
        lines.append("No problems found.")
    return "\n".join(lines) + "\n"


def az(*args: str):
    out = subprocess.run(["az", *args, "-o", "json"], check=True, capture_output=True, text=True).stdout
    return json.loads(out or "null")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[1])
    parser.add_argument("--group", required=True)
    parser.add_argument("--database", required=True)
    options = parser.parse_args()

    database_state = az("postgres", "flexible-server", "show", "-g", options.group, "-n", options.database)["state"]
    apps = []
    for shown in az("containerapp", "list", "-g", options.group):
        replicas = az("containerapp", "replica", "list", "-g", options.group, "-n", shown["name"]) \
            if shown.get("properties", {}).get("runningStatus") == "Running" else []
        apps.append(parse_app(shown, replicas or []))

    found = problems(database_state, apps)
    text = report(database_state, apps, found)
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text)
    for p in found:
        print(f"::error::{p}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())

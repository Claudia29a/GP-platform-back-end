"""
Extra feature nr 4, teacher's feedback: the "break it on purpose" experiments of 15 December, repeated automatically
every week (chaos engineering). The workflow `chaos.yml` starts the whole platform in Docker on a GitHub runner, then
this script breaks one part at a time and checks, from outside through the front-end as a user's requests go:
1. the failure is reported within DETECT_LIMIT seconds (the service says it is not ready, instead of hanging);
2. it does not spread: the other services and the site keep working;
3. after the fault is undone, everything is back to normal within RECOVERY_LIMIT seconds.
A fault is always undone, also when a check breaks, and nothing is broken while the platform is not in its normal state.
Production is left alone on purpose: one replica per service means a fault there is a fault for users (see
docs/chaos-engineering.md); the production watch keeps an eye on production.
Run locally (after `docker compose up -d --wait`):  python3 scripts/chaos.py --site http://localhost:4200
"""
import argparse
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field

# How each service is reached through the front-end (nginx/default.conf.template in the front-end repository).
ROUTES = {"intake-service": "/api/", "account-service": "/api/account/", "messaging-service": "/api/messaging/"}
SITE_PATH = "/"
DETECT_LIMIT = 10      # seconds: a failure must be reported this fast (experiment 1 found 14 minutes of silence)
OBSERVE = 20           # seconds: how long the other services are watched while one part is broken
RECOVERY_LIMIT = 180   # seconds: back to normal after the fault is undone (a Java service starts in about 30-60 s)
STEADY_LIMIT = 180     # seconds: how long to wait for the normal state before an experiment
ANSWER_TIMEOUT = 5     # seconds: a request that takes longer counts as no answer
POLL = 2               # seconds between checks


def database_of(service: str) -> str:
    return service.replace("-service", "-db")


def service_of(path: str) -> str:
    """The service a path through the front-end goes to: the longest matching route."""
    return max((s for s, route in ROUTES.items() if path.startswith(route)), key=lambda s: len(ROUTES[s]))


def readiness(service: str) -> str:
    return ROUTES[service] + "actuator/health/readiness"


def liveness(service: str) -> str:
    return ROUTES[service] + "actuator/health/liveness"


@dataclass
class Experiment:
    name: str
    hypothesis: str
    target: str            # the service whose failure must be reported
    fault: tuple           # (docker compose action, container)
    undo: tuple
    stays_alive: bool      # the target must not look dead (liveness), so the platform does not restart it needlessly
    must_answer: bool      # the user must get an error, not a request that hangs (a hanging service itself cannot)


@dataclass
class Result:
    name: str
    hypothesis: str
    passed: bool
    detected_after: float = None
    recovered_after: float = None
    problems: list = field(default_factory=list)


def experiments() -> list:
    found = []
    for s in ROUTES:
        db = database_of(s)
        found.append(Experiment(f"database-outage {s}", f"Without {db}, {s} says it is not ready; the rest keeps working.",
                                s, ("stop", db), ("start", db), stays_alive=True, must_answer=True))
        found.append(Experiment(f"service-outage {s}", f"Without {s}, only its own pages fail; the rest keeps working.",
                                s, ("stop", s), ("start", s), stays_alive=False, must_answer=True))
        found.append(Experiment(f"hanging-service {s}", f"When {s} hangs, the rest keeps answering within "
                                f"{ANSWER_TIMEOUT} s.", s, ("pause", s), ("unpause", s), stays_alive=False,
                                must_answer=False))
    return found


def answer(platform, path, timeout=ANSWER_TIMEOUT):
    try:
        return platform.get(path, timeout)
    except Exception:  # a check that breaks is no answer
        return None


def wait_until(check, limit, clock):
    """Seconds until check() was true, or None when it was not within the limit."""
    start = clock.time()
    while True:
        if check():
            return clock.time() - start
        if clock.time() - start >= limit:
            return None
        clock.sleep(POLL)


def normal(platform):
    return answer(platform, SITE_PATH) == 200 and all(answer(platform, readiness(s)) == 200 for s in ROUTES)


def run_one(e: Experiment, platform, clock) -> Result:
    result = Result(e.name, e.hypothesis, passed=False)
    if wait_until(lambda: normal(platform), STEADY_LIMIT, clock) is None:
        result.problems.append("The platform was not in its normal state before the experiment, so nothing was broken.")
        return result
    others = [s for s in ROUTES if s != e.target]
    try:
        platform.act(*e.fault)
        if e.must_answer:
            # An error the user sees: a status other than 200, given within the limit (no answer is no error).
            seen = []
            result.detected_after = wait_until(
                lambda: seen.append(answer(platform, readiness(e.target), DETECT_LIMIT)) or seen[-1] not in (200, None),
                DETECT_LIMIT, clock)
            if result.detected_after is None and None in seen and 200 not in seen[-1:]:
                result.problems.append(f"Requests to {e.target} hung: no error within {DETECT_LIMIT} s.")
            elif result.detected_after is None:
                result.problems.append(f"{e.target} was still ready {DETECT_LIMIT} s after the fault.")
        else:
            result.detected_after = wait_until(lambda: answer(platform, readiness(e.target)) != 200, DETECT_LIMIT, clock)
            if result.detected_after is None:
                result.problems.append(f"{e.target} was still ready {DETECT_LIMIT} s after the fault.")
        if e.stays_alive and answer(platform, liveness(e.target)) != 200:
            result.problems.append(f"{e.target} looked dead, so the platform would restart it for nothing.")
        watched = 0
        while watched < OBSERVE:
            for s in others:
                status = answer(platform, readiness(s))
                if status != 200 and not any(s in p for p in result.problems):
                    result.problems.append(f"{s} failed too ({status or 'no answer'}): the failure spread.")
            if answer(platform, SITE_PATH) != 200 and not any("site" in p for p in result.problems):
                result.problems.append("The site itself stopped answering: the failure spread.")
            clock.sleep(POLL)
            watched += POLL
    except Exception as error:
        result.problems.append(f"The experiment broke: {error}")
    finally:
        try:
            platform.act(*e.undo)
        except Exception as error:
            result.problems.append(f"Undoing the fault failed: {error}. Repair by hand: docker compose {' '.join(e.undo)}")
    result.recovered_after = wait_until(lambda: normal(platform), RECOVERY_LIMIT, clock)
    if result.recovered_after is None:
        result.problems.append(f"The platform was not back to normal {RECOVERY_LIMIT} s after the fault was undone.")
    result.passed = not result.problems
    return result


def run_all(chosen: list, platform, clock) -> list:
    results = []
    for e in chosen:
        r = run_one(e, platform, clock)
        results.append(r)
        if r.detected_after is None and r.recovered_after is None and not r.passed and "normal state" in r.problems[0]:
            # Stop: breaking more on a platform that is already broken teaches nothing.
            results += [Result(x.name, x.hypothesis, False, problems=["Not run: the platform was not in its normal state."])
                        for x in chosen[len(results):]]
            break
    return results


def seconds(value):
    return "-" if value is None else f"{value:.0f} s"


def report(results: list) -> str:
    lines = ["## Chaos experiments", "",
             f"Limits: failure reported within {DETECT_LIMIT} s, the rest watched for {OBSERVE} s, "
             f"back to normal within {RECOVERY_LIMIT} s.", "",
             "| Experiment | Hypothesis | Result | Failure reported after | Back to normal after | Problems |",
             "| --- | --- | --- | --- | --- | --- |"]
    for r in results:
        lines.append(f"| {r.name} | {r.hypothesis} | {'passed' if r.passed else 'FAILED'} | {seconds(r.detected_after)} "
                     f"| {seconds(r.recovered_after)} | {' '.join(r.problems) or '-'} |")
    failed = [r for r in results if not r.passed]
    lines += ["", f"{len(failed)} of {len(results)} experiments failed." if failed else "All experiments passed."]
    return "\n".join(lines) + "\n"


class Compose:
    def __init__(self, directory):
        self.directory = directory

    def act(self, action, container):
        subprocess.run(["docker", "compose", action, container], cwd=self.directory, check=True, capture_output=True)


class Site:
    def __init__(self, base):
        self.base = base.rstrip("/")

    def get(self, path, timeout):
        try:
            with urllib.request.urlopen(self.base + path, timeout=timeout) as response:
                return response.status
        except urllib.error.HTTPError as error:
            return error.code
        except (urllib.error.URLError, OSError):
            return None


class Clock:
    def time(self):
        return time.monotonic()

    def sleep(self, seconds_to_wait):
        time.sleep(seconds_to_wait)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[1])
    parser.add_argument("--site", required=True, help="the front-end, e.g. http://localhost:4200")
    parser.add_argument("--compose-dir", default=os.path.join(os.path.dirname(__file__), ".."))
    parser.add_argument("--only", help="run only experiments whose name contains this text")
    options = parser.parse_args()
    chosen = [e for e in experiments() if not options.only or options.only in e.name]
    platform = Platform(Compose(options.compose_dir), Site(options.site))
    results = run_all(chosen, platform, Clock())
    text = report(results)
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text)
    for r in results:
        for p in r.problems:
            print(f"::error::{r.name}: {p}")
    return 0 if all(r.passed for r in results) else 1


class Platform:
    """The real platform: faults through Docker Compose, checks through the front-end."""

    def __init__(self, compose, site):
        self.compose, self.site = compose, site

    def act(self, action, container):
        self.compose.act(action, container)

    def get(self, path, timeout):
        return self.site.get(path, timeout)


if __name__ == "__main__":
    sys.exit(main())

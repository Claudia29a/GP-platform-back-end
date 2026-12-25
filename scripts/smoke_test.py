"""
User story nr 16: the smoke test that runs right after every deploy, against the live site. It only reads: nothing is
created, changed or emailed. It checks that the front-end loads with its security headers, that every service is
healthy, that a service refuses a call that did not come through the website (gateway secret, ADR-013), and that the
API refuses a request that is not signed in.

Run:  SITE_URL=… ACCOUNT_URL=… INTAKE_URL=… MESSAGING_URL=… [EXPECTED_VERSION=<commit>] python3 scripts/smoke_test.py
The workflow smoke-test.yml runs it after each deploy; a failing check fails the run.
"""

import os
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field


# Extra feature nr 3: the DORA report reads this in the smoke test's log, to tell a stopped app from a broken release.
STOPPED = "the app is stopped (Azure: Failed to resolve route)"

@dataclass
class Answer:
    status: int
    body: str = ""
    headers: dict = field(default_factory=dict)


@dataclass
class Check:
    name: str
    target: str
    path: str
    expect_status: int
    expect_headers: dict = field(default_factory=dict)
    expect_body: str | None = None
    method: str = "GET"

    def problem(self, answer: Answer) -> str | None:
        """None when the answer is right, otherwise what is wrong, in words."""
        if answer.status == 502 and "Failed to resolve route" in answer.body:
            return STOPPED
        # The front-end's own environment (custom domain, 25 Dec 2026) answers a stopped app with Azure's 404 page.
        if answer.status == 404 and "This Container App is stopped or does not exist" in answer.body:
            return STOPPED
        if answer.status != self.expect_status:
            return f"expected status {self.expect_status}, got {answer.status}"
        for name, start in self.expect_headers.items():
            if not answer.headers.get(name, "").startswith(start):
                return f"header {name} missing or wrong"
        if self.expect_body and self.expect_body not in answer.body:
            return f"expected {self.expect_body} in the answer"
        return None


@dataclass
class Result:
    check: Check
    passed: bool
    detail: str


CHECKS = [
    Check("Front-end loads, with its security headers", "site", "/", 200,
          {"x-content-type-options": "nosniff", "x-frame-options": "DENY", "content-security-policy": "default-src 'self'"}),
    Check("Account Service is healthy", "account", "/actuator/health", 200, expect_body='"UP"'),
    Check("Intake Service is healthy", "intake", "/actuator/health", 200, expect_body='"UP"'),
    Check("Messaging Service is healthy", "messaging", "/actuator/health", 200, expect_body='"UP"'),
    Check("Account Service refuses a direct call without the gateway secret", "account", "/accounts/me", 403),
    Check("Intake Service refuses a direct call without the gateway secret", "intake", "/queue", 403),
    Check("Messaging Service refuses a direct call without the gateway secret", "messaging", "/appointments/free", 403),
    Check("Through the website, the Account Service needs a sign-in", "site", "/api/account/accounts/me", 401),
    Check("Through the website, the Intake Service needs a sign-in", "site", "/api/queue", 401),
    Check("Through the website, the Messaging Service needs a sign-in", "site", "/api/messaging/appointments/free", 401),
]


def checks(expected_version: str | None) -> list:
    """Extra feature nr 3: given the commit that was just deployed, also check that the live front-end runs exactly that
    version (`/version.json`), so a deploy that silently kept the old version fails the smoke test."""
    if not expected_version:
        return CHECKS
    return CHECKS + [Check("The live front-end is the version just deployed", "site", "/version.json", 200,
                           expect_body=f'"{expected_version}"')]


def fetch(url: str, headers: dict) -> Answer:
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=90) as response:
            return Answer(response.status, response.read().decode("utf-8", "replace"), {k.lower(): v for k, v in response.headers.items()})
    except urllib.error.HTTPError as error:
        return Answer(error.code, error.read().decode("utf-8", "replace"), {k.lower(): v for k, v in error.headers.items()})
    except (urllib.error.URLError, TimeoutError) as error:
        return Answer(0, str(error))


def run(checks: list, bases: dict, fetch=fetch, attempts: int = 6, pause: float = 15) -> list:
    """Each check is tried a few times, because an app that just started or slept may still be waking up."""
    results = []
    for check in checks:
        problem = "not tried"
        for attempt in range(attempts):
            problem = check.problem(fetch(bases[check.target] + check.path, {"User-Agent": "CareBridge smoke test"}))
            if problem is None or "stopped" in problem:
                break
            if attempt < attempts - 1:
                time.sleep(pause)
        results.append(Result(check, problem is None, problem or "ok"))
    return results


def report(results: list) -> str:
    lines = ["## Smoke test after the deploy", "", "Read-only checks against the live site.", "", "| | Check | Result |", "| --- | --- | --- |"]
    lines += [f"| {'✅' if r.passed else '❌'} | {r.check.name} | {r.detail} |" for r in results]
    return "\n".join(lines)


def exit_code(results: list) -> int:
    return 0 if all(r.passed for r in results) else 1


def main() -> int:
    bases = {"site": os.environ["SITE_URL"], "account": os.environ["ACCOUNT_URL"], "intake": os.environ["INTAKE_URL"],
             "messaging": os.environ["MESSAGING_URL"]}
    results = run(checks(os.environ.get("EXPECTED_VERSION")), {k: v.rstrip("/") for k, v in bases.items()})
    print(report(results))
    return exit_code(results)


if __name__ == "__main__":
    sys.exit(main())

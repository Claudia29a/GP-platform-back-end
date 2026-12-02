"""
User story nr 17: the rule for database changes. Adding something new (a table, a column that may be empty or has a
default, an index) is safe in a normal release, because the version that is still running ignores it. Removing,
renaming or changing columns, and rewriting data, can break the running version or lose data: such a release needs an
approved maintenance window with a maintenance page (pull request label `maintenance-release`). A migration that was
already applied is never changed, because Flyway would refuse to start.

Run in a pull request:  python3 scripts/check_migrations.py <base commit> [--maintenance]
"""

import re
import subprocess
import sys
from dataclasses import dataclass

MIGRATIONS = re.compile(r"(^|/)db/migration/V\d+__[^/]+\.sql$|/V\d+__[^/]+\.java$")
RISKY = [
    (re.compile(r"\bDROP\b", re.I), "removes something"),
    (re.compile(r"\bRENAME\b", re.I), "renames something"),
    (re.compile(r"\bALTER\s+COLUMN\b[^;]*\b(TYPE|SET\s+NOT\s+NULL|DROP\s+DEFAULT)\b", re.I), "changes a column"),
    (re.compile(r"\bADD\s+COLUMN\b(?![^;]*\bDEFAULT\b)[^;]*\bNOT\s+NULL\b", re.I), "adds a required column without a default"),
    (re.compile(r"\b(UPDATE|DELETE\s+FROM|TRUNCATE)\b", re.I), "rewrites data"),
]
LABEL = "maintenance-release"


@dataclass
class Finding:
    file: str
    why: str


def risks_in(name: str, text: str) -> list:
    """What makes this migration risky, in words; empty when it only adds."""
    if name.endswith(".java"):
        return ["a Java migration rewrites data in code"]
    sql = re.sub(r"--[^\n]*", "", text)
    return [why for pattern, why in RISKY if pattern.search(sql)]


def verdict(findings: list, changed_existing: list, maintenance: bool) -> tuple:
    lines = ["## Database changes in this release", ""]
    code = 0
    for name in changed_existing:
        lines.append(f"- ❌ `{name}` was already applied and must never change; add a new migration instead.")
        code = 1
    for finding in findings:
        lines.append(f"- ⚠️ `{finding.file}` {finding.why}.")
    if findings and not maintenance:
        lines += ["", f"❌ This needs a maintenance window: add the label `{LABEL}` to the pull request. The deploy then waits",
                  "for approval and shows the maintenance page while it runs."]
        code = 1
    elif findings:
        lines += ["", f"🛠️ Maintenance release (label `{LABEL}`): the deploy waits for approval and shows the maintenance page."]
    elif not changed_existing:
        lines.append("✅ Only safe changes (or none): this release can go out while people use CareBridge.")
    return code, "\n".join(lines)


def changed_migrations(base: str) -> tuple:
    out = subprocess.run(["git", "diff", "--name-status", f"{base}...HEAD"], capture_output=True, text=True, check=True).stdout
    added, modified = [], []
    for line in out.splitlines():
        status, *paths = line.split("\t")
        path = paths[-1]
        if MIGRATIONS.search(path):
            (added if status.startswith("A") else modified).append(path)
    return added, modified


def main() -> int:
    base = sys.argv[1]
    maintenance = "--maintenance" in sys.argv
    added, modified = changed_migrations(base)
    findings = [Finding(path.split("/")[-1], why) for path in added for why in risks_in(path, open(path, encoding="utf-8").read())]
    code, text = verdict(findings, [path.split("/")[-1] for path in modified], maintenance)
    print(text)
    return code


if __name__ == "__main__":
    sys.exit(main())

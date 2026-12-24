"""
Extra feature nr 2: what a rollback deploys. The workflow `rollback.yml` asks for an app and an earlier version (the full
commit hash its image is tagged with); this script checks both and works out the image and the health check, so a
typo is refused before Azure is touched. The deploy itself is the normal one (`deploy_app.py`), so a rollback also
gets the health probes and waits until the old version is ready.

Run locally:  SITE_URL=… INTAKE_URL=… python3 scripts/rollback.py --app intake-service --version <commit> --prefix ghcr.io/claudia29a
"""

import argparse
import os
import re
import sys
from dataclasses import dataclass

# app -> (kind for deploy_app.py, the repository variable with its address, its health path)
APPS = {
    "account-service": ("service", "ACCOUNT_URL", "/actuator/health/readiness"),
    "intake-service": ("service", "INTAKE_URL", "/actuator/health/readiness"),
    "messaging-service": ("service", "MESSAGING_URL", "/actuator/health/readiness"),
    "frontend": ("frontend", "SITE_URL", "/healthz"),
}
FULL_HASH = re.compile(r"[0-9a-f]{40}")


@dataclass
class Target:
    app: str
    image: str
    kind: str
    health_url: str


def target(app: str, version: str, prefix: str, urls: dict) -> Target:
    if app not in APPS:
        raise ValueError(f"Unknown app {app!r}; choose one of {', '.join(APPS)}.")
    if not FULL_HASH.fullmatch(version):
        raise ValueError("The version must be the full commit hash (40 characters) that the image is tagged with.")
    kind, variable, path = APPS[app]
    if not urls.get(variable):
        raise ValueError(f"The repository variable {variable} is not set, so the rollback cannot check the app.")
    return Target(app=app, image=f"{prefix}/carebridge-{app}:{version}", kind=kind, health_url=urls[variable] + path)


def main() -> int:
    parser = argparse.ArgumentParser(description="Work out what a rollback deploys.")
    parser.add_argument("--app", required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--prefix", required=True, help="the image prefix, for example ghcr.io/claudia29a")
    args = parser.parse_args()
    try:
        chosen = target(args.app, args.version.strip(), args.prefix, os.environ)
    except ValueError as problem:
        print(f"::error::{problem}")
        return 1
    lines = [f"image={chosen.image}", f"kind={chosen.kind}", f"health_url={chosen.health_url}"]
    print("\n".join(lines))
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write("\n".join(lines) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())

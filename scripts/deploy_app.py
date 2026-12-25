"""
User story nr 17: replaces one app on Azure Container Apps without users noticing.

- Health probes: Azure only moves traffic to the new version once it has started and is ready (startup and readiness
  probes); the version that runs now keeps serving until then. Set together with the new image, in one change.
- Maintenance releases (pull request label maintenance-release, risky database changes): the maintenance page is
  switched on before the deploy and off once the new version is ready. Normal releases never show it.
- Extra feature nr 4: "ready" means a replica started after the deploy is ready. Before, any answer of the health check
  counted, so the old replica answered for a new version that could not start (experiment 3). A new replica that
  keeps restarting without becoming ready fails the deploy at once.

Run in a deploy job (after az login):
  python3 scripts/deploy_app.py --app intake-service --kind service --image ghcr.io/…:sha --health-url https://…/actuator/health/readiness
  add --maintenance-from-commit <sha> --repo owner/name to switch the maintenance page on when that commit's pull request is labelled.
"""

import argparse
import copy
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone

MAINTENANCE_LABEL = "maintenance-release"
# A new replica that is not ready and restarted this often cannot start (a normal cold start does not restart).
RESTARTS_FOR_FAILED = 2


def probes(kind: str) -> list:
    """Spring Boot's own probe endpoints for a service, /healthz for the front-end. A cold start may take up to 2 minutes."""
    if kind == "frontend":
        path, port = "/healthz", 8080
        return [
            {"type": "Startup", "httpGet": {"path": path, "port": port}, "periodSeconds": 2, "failureThreshold": 60, "timeoutSeconds": 3},
            {"type": "Readiness", "httpGet": {"path": path, "port": port}, "periodSeconds": 5, "failureThreshold": 3, "timeoutSeconds": 3},
            {"type": "Liveness", "httpGet": {"path": path, "port": port}, "periodSeconds": 10, "failureThreshold": 3, "timeoutSeconds": 3},
        ]
    return [
        {"type": "Startup", "httpGet": {"path": "/actuator/health/liveness", "port": 8080}, "periodSeconds": 2, "failureThreshold": 60, "timeoutSeconds": 3},
        {"type": "Readiness", "httpGet": {"path": "/actuator/health/readiness", "port": 8080}, "periodSeconds": 5, "failureThreshold": 3, "timeoutSeconds": 3},
        {"type": "Liveness", "httpGet": {"path": "/actuator/health/liveness", "port": 8080}, "periodSeconds": 10, "failureThreshold": 3, "timeoutSeconds": 3},
    ]


# The fields Azure's update accepts (api-version below). Its GET also shows read-only ones, such as `imageType`,
# that the update refuses with 400 Bad Request, so only these are sent back.
TEMPLATE_FIELDS = {"containers", "initContainers", "scale", "volumes", "serviceBinds", "terminationGracePeriodSeconds"}
CONTAINER_FIELDS = {"name", "image", "env", "resources", "probes", "command", "args", "volumeMounts"}


def template(current: dict, image: str, new_probes: list | None) -> dict:
    """A copy of the app's template with only the image (and the probes) changed; settings and secrets stay."""
    updated = {k: v for k, v in copy.deepcopy(current).items() if k in TEMPLATE_FIELDS and v is not None}
    updated["containers"] = [{k: v for k, v in c.items() if k in CONTAINER_FIELDS and v is not None} for c in updated["containers"]]
    container = updated["containers"][0]
    container["image"] = image
    if new_probes is not None:
        container["probes"] = new_probes
    return updated


def is_maintenance(pulls: list) -> bool:
    return any(label.get("name") == MAINTENANCE_LABEL for pull in pulls for label in pull.get("labels", []))


def az(*args: str) -> str:
    return subprocess.run(["az", *args], capture_output=True, text=True, check=True).stdout


def status(url: str) -> int:
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "CareBridge deploy"}), timeout=30) as response:
            return response.status
    except urllib.error.HTTPError as error:
        return error.code
    except (urllib.error.URLError, TimeoutError):
        return 0


def wait_for(url: str, expected: int, minutes: int = 6) -> bool:
    deadline = time.time() + minutes * 60
    while time.time() < deadline:
        if status(url) == expected:
            return True
        time.sleep(5)
    return False


def parse_time(text: str) -> datetime:
    """Azure's and GitHub's times, such as 2026-12-15T14:02:37.760222Z."""
    return datetime.fromisoformat(text.replace("Z", "+00:00"))


def new_version_state(replicas: list, deployed_at: datetime) -> str:
    """"ready", "failed" or "waiting", judged only on replicas started after the deploy."""
    new = []
    for r in replicas:
        props = r.get("properties", {})
        created = props.get("createdTime")
        if created and parse_time(created) >= deployed_at:
            new.append(props)
    for props in new:
        container = (props.get("containers") or [{}])[0]
        if container.get("ready"):
            return "ready"
    for props in new:
        container = (props.get("containers") or [{}])[0]
        if int(container.get("restartCount") or 0) >= RESTARTS_FOR_FAILED:
            return "failed"
    return "waiting"


def wait_for_new_version(app: str, group: str, health_url: str, deployed_at: datetime, minutes: int = 6) -> bool:
    """Calls the health check (which wakes an app that scaled to zero) and asks Azure about the replicas."""
    deadline = time.time() + minutes * 60
    while time.time() < deadline:
        status(health_url)
        replicas = json.loads(az("containerapp", "replica", "list", "-n", app, "-g", group, "-o", "json") or "[]")
        state = new_version_state(replicas, deployed_at)
        if state == "ready":
            return True
        if state == "failed":
            print("::error::The new version keeps restarting and never became ready; see its logs in Log Analytics.")
            return False
        time.sleep(5)
    return False


def pulls_of(repo: str, sha: str) -> list:
    request = urllib.request.Request(f"https://api.github.com/repos/{repo}/commits/{sha}/pulls",
                                     headers={"Accept": "application/vnd.github+json", "Authorization": f"Bearer {os.environ['GITHUB_TOKEN']}"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def set_maintenance(group: str, on: bool, site_url: str) -> None:
    az("containerapp", "update", "-n", "frontend", "-g", group, "--set-env-vars", f"MAINTENANCE_MODE={'on' if on else 'off'}", "-o", "none")
    if not wait_for(site_url + "/", 503 if on else 200):
        print(f"::warning::The site did not show {'the maintenance page' if on else 'CareBridge again'} in time.")


def probe_paths(probes_list: list) -> set:
    return {(p.get("type"), p.get("httpGet", {}).get("path")) for p in probes_list or []}


def already_live(current_template: dict, image: str, kind: str) -> bool:
    """The app runs this image with these probes already: Azure would start no new replica, so there is nothing to wait for."""
    container = current_template["containers"][0]
    return container.get("image") == image and probe_paths(container.get("probes")) == probe_paths(probes(kind))


def deploy(app: str, group: str, image: str, kind: str) -> bool:
    """Deploys the image; False when that version was already live (nothing changed)."""
    current = json.loads(az("containerapp", "show", "-n", app, "-g", group, "-o", "json"))
    if already_live(current["properties"]["template"], image, kind):
        print(f"{image} is already live; nothing to deploy.")
        return False
    url = f"https://management.azure.com{current['id']}?api-version=2025-01-01"
    try:
        body = {"properties": {"template": template(current["properties"]["template"], image, probes(kind))}}
        az("rest", "--method", "patch", "--url", url, "--body", json.dumps(body), "-o", "none")
        print(f"Deployed {image} with health probes")
        return True
    except subprocess.CalledProcessError as error:
        # Should the environment refuse probes, the release still goes out, as before.
        print(f"::warning::Health probes were refused ({error.stderr.strip()[:200]}); deploying the image without them.")
        az("containerapp", "update", "-n", app, "-g", group, "--image", image, "-o", "none")
        print(f"Deployed {image}")
        return True


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app", required=True)
    parser.add_argument("--kind", choices=["service", "frontend"], required=True)
    parser.add_argument("--image", required=True)
    parser.add_argument("--group", default=os.environ.get("RESOURCE_GROUP", "rg-carebridge"))
    parser.add_argument("--health-url", required=True)
    parser.add_argument("--site-url", default=os.environ.get("SITE_URL", ""))
    parser.add_argument("--maintenance-from-commit")
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    args = parser.parse_args()

    maintenance = bool(args.maintenance_from_commit) and is_maintenance(pulls_of(args.repo, args.maintenance_from_commit))
    if maintenance:
        print("Maintenance release: switching the maintenance page on.")
        set_maintenance(args.group, True, args.site_url)
    ready = False
    try:
        deployed_at = datetime.now(timezone.utc)
        if deploy(args.app, args.group, args.image, args.kind):
            ready = wait_for_new_version(args.app, args.group, args.health_url, deployed_at)
        else:
            # Nothing changed, so no new replica comes: the live version only has to answer its health check.
            ready = wait_for(args.health_url, 200)
        print("The new version is ready." if ready else "::error::The new version did not become ready in time.")
    finally:
        if maintenance:
            print("Switching the maintenance page off.")
            set_maintenance(args.group, False, args.site_url)
    return 0 if ready else 1


if __name__ == "__main__":
    sys.exit(main())

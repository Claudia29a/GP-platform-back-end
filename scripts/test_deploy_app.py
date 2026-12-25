"""[unit] User story nr 17: how a deploy replaces an app on Azure without users noticing.
Run: python3 -m unittest scripts/test_deploy_app.py"""

import json
import re
import sys
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))

import deploy_app  # noqa: E402  (the module sits next to this test)

TEMPLATE = {
    "containers": [{"name": "intake-service", "image": "ghcr.io/x/intake:old", "env": [{"name": "INTAKE_DATA_KEY", "secretRef": "intake-data-key"}],
                    "resources": {"cpu": 0.5, "memory": "1Gi"}}],
    "scale": {"minReplicas": 0, "maxReplicas": 1},
}


class TemplateTest(unittest.TestCase):
    """[unit] The new template changes only the image and the probes; settings and secrets stay as they are."""

    def test_a_service_gets_the_new_image_and_health_probes(self):
        new = deploy_app.template(TEMPLATE, "ghcr.io/x/intake:new", deploy_app.probes("service"))

        container = new["containers"][0]
        self.assertEqual(container["image"], "ghcr.io/x/intake:new")
        self.assertEqual(container["env"], TEMPLATE["containers"][0]["env"])
        self.assertEqual(container["resources"], TEMPLATE["containers"][0]["resources"])
        self.assertEqual(new["scale"], TEMPLATE["scale"])
        kinds = {probe["type"]: probe["httpGet"]["path"] for probe in container["probes"]}
        self.assertEqual(kinds, {"Startup": "/actuator/health/liveness", "Readiness": "/actuator/health/readiness",
                                 "Liveness": "/actuator/health/liveness"})

    def test_the_old_template_is_not_changed(self):
        deploy_app.template(TEMPLATE, "ghcr.io/x/intake:new", deploy_app.probes("service"))

        self.assertEqual(TEMPLATE["containers"][0]["image"], "ghcr.io/x/intake:old")
        self.assertNotIn("probes", TEMPLATE["containers"][0])

    def test_read_only_fields_that_azure_shows_are_not_sent_back(self):
        """Azure's GET returns fields (like imageType) that its update refuses with 400 Bad Request."""
        shown = dict(TEMPLATE, customMetricsSettings=None, revisionSuffix="",
                     containers=[dict(TEMPLATE["containers"][0], imageType="ContainerImage")])

        new = deploy_app.template(shown, "ghcr.io/x/intake:new", deploy_app.probes("service"))

        self.assertNotIn("imageType", new["containers"][0])
        self.assertNotIn("customMetricsSettings", new)
        self.assertNotIn("revisionSuffix", new)
        self.assertEqual(new["containers"][0]["env"], TEMPLATE["containers"][0]["env"])

    def test_the_front_end_is_probed_on_its_own_health_page(self):
        paths = {probe["httpGet"]["path"] for probe in deploy_app.probes("frontend")}

        self.assertEqual(paths, {"/healthz"})

    def test_a_slow_cold_start_is_allowed(self):
        startup = next(probe for probe in deploy_app.probes("service") if probe["type"] == "Startup")

        self.assertGreaterEqual(startup["periodSeconds"] * startup["failureThreshold"], 120)


class MaintenanceTest(unittest.TestCase):
    """[unit] Only a pull request labelled maintenance-release gets the maintenance page."""

    def test_recognises_the_label(self):
        self.assertTrue(deploy_app.is_maintenance([{"labels": [{"name": "maintenance-release"}]}]))
        self.assertFalse(deploy_app.is_maintenance([{"labels": [{"name": "hotfix"}]}]))
        self.assertFalse(deploy_app.is_maintenance([]))


if __name__ == "__main__":
    unittest.main()


def replica(created, ready, restarts=0, state="Running"):
    return {"properties": {"createdTime": created, "runningState": state,
                           "containers": [{"ready": ready, "restartCount": restarts}]}}


class NewVersionTest(unittest.TestCase):
    """[unit] Extra feature nr 4, experiment 3: the deploy said "The new version is ready" because the OLD replica
    answered the health check, while the new one could not start. Only a replica started after the deploy counts."""

    DEPLOYED = deploy_app.parse_time("2026-12-15T14:02:28Z")

    def test_only_the_old_replica_answering_is_not_ready_yet(self):
        old = replica("2026-12-15T13:31:58.000000Z", ready=True)
        self.assertEqual(deploy_app.new_version_state([old], self.DEPLOYED), "waiting")

    def test_a_ready_replica_started_after_the_deploy_is_the_new_version(self):
        new = replica("2026-12-15T14:02:37.760222Z", ready=True)
        self.assertEqual(deploy_app.new_version_state([new], self.DEPLOYED), "ready")

    def test_a_new_replica_that_is_still_starting_is_waited_for(self):
        new = replica("2026-12-15T14:02:37.760222Z", ready=False, restarts=0)
        self.assertEqual(deploy_app.new_version_state([new], self.DEPLOYED), "waiting")

    def test_a_new_replica_that_keeps_restarting_has_failed(self):
        # As on Azure: "Application run failed" at 14:02:43, 14:03:00, 14:03:27.
        new = replica("2026-12-15T14:02:37.760222Z", ready=False, restarts=2)
        self.assertEqual(deploy_app.new_version_state([new], self.DEPLOYED), "failed")

    def test_no_replica_yet_is_waited_for(self):
        self.assertEqual(deploy_app.new_version_state([], self.DEPLOYED), "waiting")


class AlreadyLiveTest(unittest.TestCase):
    """[unit] Deploying the version that is already live (a pipeline run again on the same commit, 25 December 2026):
    Azure starts no new replica for an unchanged app, so waiting for one failed the deploy although nothing was wrong."""

    def live(self, image, kind="frontend"):
        container = {"name": "frontend", "image": image, "probes": deploy_app.probes(kind)}
        return {"id": "/subscriptions/s/resourceGroups/g/providers/Microsoft.App/containerApps/frontend",
                "properties": {"template": {"containers": [container], "scale": {"minReplicas": 0, "maxReplicas": 1}}}}

    def test_the_same_image_with_its_probes_is_already_live(self):
        self.assertTrue(deploy_app.already_live(self.live("ghcr.io/x/web:abc")["properties"]["template"], "ghcr.io/x/web:abc", "frontend"))

    def test_a_new_image_or_missing_probes_is_a_real_change(self):
        template = self.live("ghcr.io/x/web:abc")["properties"]["template"]
        self.assertFalse(deploy_app.already_live(template, "ghcr.io/x/web:def", "frontend"))
        template["containers"][0].pop("probes")
        self.assertFalse(deploy_app.already_live(template, "ghcr.io/x/web:abc", "frontend"))

    def test_deploying_the_live_version_changes_nothing_and_says_so(self):
        calls = []

        def fake_az(*args):
            calls.append(args)
            return json.dumps(self.live("ghcr.io/x/web:abc")) if args[:2] == ("containerapp", "show") else ""

        with mock.patch.object(deploy_app, "az", fake_az):
            changed = deploy_app.deploy("frontend", "g", "ghcr.io/x/web:abc", "frontend")
        self.assertFalse(changed)
        self.assertEqual([("containerapp", "show")], [c[:2] for c in calls])


class SmokeTestRunsTest(unittest.TestCase):
    """[unit] Extra feature nr 4, experiment 3: since 2 December the smoke test was skipped after every service deploy,
    because a skipped job before it (approve-maintenance) makes GitHub skip the jobs after it, unless told otherwise."""

    def test_every_service_pipeline_runs_the_smoke_test_after_a_successful_deploy(self):
        workflows = Path(__file__).parent.parent / ".github" / "workflows"
        for name in ("account-service.yml", "intake-service.yml", "messaging-service.yml"):
            text = (workflows / name).read_text(encoding="utf-8")
            # The smoke-test job: from its name to the next job (a line with two spaces and a name) or the end.
            job = re.search(r"\n  smoke-test:\n(.*?)(?=\n  \S|\Z)", text, re.S).group(1)
            with self.subTest(workflow=name):
                self.assertIn("always()", job)
                self.assertIn("needs.deploy.result == 'success'", job)

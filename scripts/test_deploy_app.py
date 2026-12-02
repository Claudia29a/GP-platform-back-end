"""[unit] User story nr 17: how a deploy replaces an app on Azure without users noticing.
Run: python3 -m unittest scripts/test_deploy_app.py"""

import sys
import unittest
from pathlib import Path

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

"""[unit] Extra feature nr 2: choosing what a rollback deploys. Run: python3 -m unittest scripts/test_rollback.py"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import rollback  # noqa: E402  (the module sits next to this test)

SHA = "4d43fc18de091115cbe1033b075852bcbe90119a"
URLS = {"SITE_URL": "https://site.example", "ACCOUNT_URL": "https://account.example", "INTAKE_URL": "https://intake.example",
        "MESSAGING_URL": "https://messaging.example"}


class TargetTest(unittest.TestCase):
    """[unit] A rollback names one app and one earlier version; everything else is refused before Azure is touched."""

    def test_a_service_rolls_back_to_the_image_of_that_commit_and_waits_for_its_readiness(self):
        target = rollback.target("intake-service", SHA, "ghcr.io/claudia29a", URLS)

        self.assertEqual(target.image, f"ghcr.io/claudia29a/carebridge-intake-service:{SHA}")
        self.assertEqual(target.kind, "service")
        self.assertEqual(target.health_url, "https://intake.example/actuator/health/readiness")

    def test_the_front_end_waits_for_its_own_health_page(self):
        target = rollback.target("frontend", SHA, "ghcr.io/claudia29a", URLS)

        self.assertEqual(target.image, f"ghcr.io/claudia29a/carebridge-frontend:{SHA}")
        self.assertEqual(target.kind, "frontend")
        self.assertEqual(target.health_url, "https://site.example/healthz")

    def test_an_unknown_app_is_refused(self):
        with self.assertRaisesRegex(ValueError, "Unknown app"):
            rollback.target("database", SHA, "ghcr.io/claudia29a", URLS)

    def test_a_version_must_be_a_full_commit_hash(self):
        """Images are tagged with the full hash; `latest` or a short hash could point at something else."""
        for version in ("latest", "4d43fc1", SHA.upper(), SHA + "0", ""):
            with self.subTest(version=version), self.assertRaisesRegex(ValueError, "full commit hash"):
                rollback.target("intake-service", version, "ghcr.io/claudia29a", URLS)

    def test_a_missing_address_is_refused_instead_of_checking_the_wrong_place(self):
        with self.assertRaisesRegex(ValueError, "INTAKE_URL"):
            rollback.target("intake-service", SHA, "ghcr.io/claudia29a", {"SITE_URL": "https://site.example"})


if __name__ == "__main__":
    unittest.main()

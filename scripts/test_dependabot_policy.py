"""[unit] Extra feature nr 1, teacher's feedback ("what happens if your tools update?"): the rules for Dependabot's
update pull requests, learnt from the updates of 24 December 2026. Run: python3 -m unittest scripts/test_dependabot_policy.py"""

import re
import unittest
from pathlib import Path

CONFIG = Path(__file__).parent.parent / ".github" / "dependabot.yml"


def blocks() -> dict:
    """The text of each `- package-ecosystem:` entry, by ecosystem."""
    parts = re.split(r"\n  - package-ecosystem: ", CONFIG.read_text(encoding="utf-8"))[1:]
    return {part.split("\n", 1)[0].strip(): part for part in parts}


class DependabotPolicyTest(unittest.TestCase):

    def test_small_updates_are_grouped_and_big_ones_come_alone(self):
        # Front-end #15: one major update (TypeScript 7) in a group of 17 blocked the 16 small ones, a security fix too.
        for ecosystem, text in blocks().items():
            with self.subTest(ecosystem=ecosystem):
                self.assertRegex(text, r"update-types: \[minor, patch\]")
                self.assertNotIn("patterns: ['*'] } }", text, "a group of everything also holds the major updates")

    def test_security_fixes_get_their_own_group(self):
        for ecosystem, text in blocks().items():
            with self.subTest(ecosystem=ecosystem):
                self.assertIn("applies-to: security-updates", text)

    def test_the_java_version_is_not_changed_in_the_dockerfiles_alone(self):
        # Back-end #7 and #8: Java 21 -> 25 in the Dockerfile only, while Gradle's toolchain and the pipeline asked
        # for 21, so the build failed. A Java upgrade changes all three places in one pull request, by hand.
        docker = blocks()["docker"]
        self.assertIn("dependency-name: eclipse-temurin", docker)
        self.assertIn("version-update:semver-major", docker)

    def test_every_service_is_watched(self):
        services = sorted(p.parent.name for p in CONFIG.parent.parent.glob("*-service/build.gradle"))
        for ecosystem in ("gradle", "docker"):
            with self.subTest(ecosystem=ecosystem):
                for service in services:
                    self.assertIn(f"'/{service}'", blocks()[ecosystem])


if __name__ == "__main__":
    unittest.main()

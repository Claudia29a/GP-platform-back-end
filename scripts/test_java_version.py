"""[unit] Extra feature nr 1, teacher's feedback ("what happens if your tools update?"): Java is set in three places per
service (Gradle's toolchain, the pipeline's setup-java, the Dockerfile's build and runtime images). Back-end #7 and #8
changed only the Dockerfile and the build failed, so a Java upgrade changes all of them in one pull request.
Run: python3 -m unittest scripts/test_java_version.py"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
# The Java version CareBridge runs on: the newest long-term-support release (Java 25, September 2025).
JAVA = 25
SERVICES = sorted(p.parent.name for p in ROOT.glob("*-service/build.gradle"))


def versions(service: str) -> dict:
    """Every Java version written for one service, by where it is written."""
    gradle = (ROOT / service / "build.gradle").read_text(encoding="utf-8")
    docker = (ROOT / service / "Dockerfile").read_text(encoding="utf-8")
    workflow = (ROOT / ".github" / "workflows" / f"{service}.yml").read_text(encoding="utf-8")
    found = {"Gradle toolchain": re.findall(r"JavaLanguageVersion\.of\((\d+)\)", gradle),
             "Dockerfile images": re.findall(r"eclipse-temurin:(\d+)-", docker),
             "pipeline setup-java": re.findall(r"java-version: '(\d+)'", workflow)}
    return {place: [int(v) for v in found_versions] for place, found_versions in found.items()}


class JavaVersionTest(unittest.TestCase):

    def test_every_place_names_a_java_version(self):
        for service in SERVICES:
            for place, found in versions(service).items():
                with self.subTest(service=service, place=place):
                    self.assertTrue(found, f"no Java version found in the {place}")

    def test_every_place_uses_the_same_java_version(self):
        for service in SERVICES:
            for place, found in versions(service).items():
                with self.subTest(service=service, place=place):
                    self.assertEqual(set(found), {JAVA}, f"the {place} uses Java {found}, not {JAVA}")

    def test_the_documentation_names_the_same_java_version(self):
        doc = (ROOT / "docs" / "ci-pipeline.md").read_text(encoding="utf-8")
        self.assertTrue(f"Java {JAVA}," in doc and f"eclipse-temurin:{JAVA}-jre" in doc,
                        f"docs/ci-pipeline.md does not name Java {JAVA} and its runtime image")


if __name__ == "__main__":
    unittest.main()

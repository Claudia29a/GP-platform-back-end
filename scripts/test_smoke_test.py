"""[unit] User story nr 16: the decisions of the after-deploy smoke test, without the network.
Run: python3 -m unittest scripts/test_smoke_test.py"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import smoke_test  # noqa: E402  (the module sits next to this test)


def answer(status=200, body="", **headers):
    return smoke_test.Answer(status=status, body=body, headers={k.lower().replace("_", "-"): v for k, v in headers.items()})


class CheckTest(unittest.TestCase):
    """[unit] One check passes only with the expected status, and with the expected headers and body."""

    def test_passes_with_the_expected_status(self):
        check = smoke_test.Check("Front-end loads", "site", "/", expect_status=200)

        self.assertIsNone(check.problem(answer(200)))
        self.assertEqual(check.problem(answer(500)), "expected status 200, got 500")

    def test_needs_the_expected_headers(self):
        check = smoke_test.Check("Security headers", "site", "/", expect_status=200,
                                 expect_headers={"x-frame-options": "DENY", "content-security-policy": "default-src"})

        self.assertIsNone(check.problem(answer(200, x_frame_options="DENY", content_security_policy="default-src 'self'")))
        self.assertEqual(check.problem(answer(200, x_frame_options="DENY")), "header content-security-policy missing or wrong")

    def test_needs_the_expected_text(self):
        check = smoke_test.Check("Health", "intake", "/actuator/health", expect_status=200, expect_body='"UP"')

        self.assertIsNone(check.problem(answer(200, '{"status":"UP"}')))
        self.assertEqual(check.problem(answer(200, '{"status":"DOWN"}')), 'expected "UP" in the answer')

    def test_a_stopped_app_is_named_as_such(self):
        check = smoke_test.Check("Front-end loads", "site", "/", expect_status=200)

        self.assertEqual(check.problem(answer(502, '{"error":"Failed to resolve route"}')), "the app is stopped (Azure: Failed to resolve route)")


class StoppedFrontEndTest(unittest.TestCase):
    """[unit] Since 25 December 2026 the front-end runs in its own Azure environment (for the custom domain). There, a
    stopped app answers 404 with Azure's own page instead of 502 "Failed to resolve route"."""

    PAGE = ("<title>Azure Container App - Unavailable</title>"
            "<h1>Error 404 - This Container App is stopped or does not exist.</h1>")

    def test_azures_stopped_page_is_a_stopped_app(self):
        check = smoke_test.Check("Front-end loads", "site", "/", expect_status=200)
        self.assertEqual(check.problem(answer(404, self.PAGE)), smoke_test.STOPPED)

    def test_any_other_404_is_a_real_problem(self):
        check = smoke_test.Check("Front-end loads", "site", "/", expect_status=200)
        self.assertEqual(check.problem(answer(404, "<h1>404 Not Found</h1>")), "expected status 200, got 404")


class RunTest(unittest.TestCase):
    """[unit] Running the checks: a cold start is waited for, and the result is a report."""

    BASES = {"site": "https://site.test", "intake": "https://intake.test"}

    def test_retries_while_an_app_wakes_up(self):
        answers = iter([answer(504), answer(503), answer(200, '{"status":"UP"}')])
        check = smoke_test.Check("Intake Service is healthy", "intake", "/actuator/health", expect_status=200, expect_body='"UP"')

        result = smoke_test.run([check], self.BASES, fetch=lambda url, headers: next(answers), attempts=5, pause=0)

        self.assertTrue(result[0].passed)

    def test_reports_every_check_and_fails_when_one_fails(self):
        checks = [smoke_test.Check("Front-end loads", "site", "/", expect_status=200),
                  smoke_test.Check("Not signed in is refused", "site", "/api/queue", expect_status=401)]

        results = smoke_test.run(checks, self.BASES, fetch=lambda url, headers: answer(200), attempts=1, pause=0)
        text = smoke_test.report(results)

        self.assertEqual([r.passed for r in results], [True, False])
        self.assertIn("| ✅ | Front-end loads |", text)
        self.assertIn("| ❌ | Not signed in is refused |", text)
        self.assertEqual(smoke_test.exit_code(results), 1)

    def test_the_checks_are_read_only(self):
        self.assertTrue(all(check.path and check.method == "GET" for check in smoke_test.CHECKS))


class VersionTest(unittest.TestCase):
    """[unit] Extra feature nr 3: after a front-end deploy, the smoke test also checks that the live site runs the commit
    that was just deployed, so a deploy that silently kept the old version is found."""

    SHA = "f6a97ca22206c605df620e7c90058f2d08a2ebb1"

    def test_with_an_expected_version_one_more_check_reads_the_live_version(self):
        checks = smoke_test.checks(self.SHA)

        self.assertEqual(len(checks), len(smoke_test.CHECKS) + 1)
        version = checks[-1]
        self.assertEqual((version.target, version.path, version.method), ("site", "/version.json", "GET"))
        self.assertIsNone(version.problem(answer(200, '{"version":"%s"}' % self.SHA)))
        self.assertEqual(version.problem(answer(200, '{"version":"0000000"}')), f'expected "{self.SHA}" in the answer')

    def test_without_an_expected_version_the_checks_stay_the_same(self):
        self.assertEqual(smoke_test.checks(""), smoke_test.CHECKS)
        self.assertEqual(smoke_test.checks(None), smoke_test.CHECKS)


if __name__ == "__main__":
    unittest.main()


class WorkflowExitCodeTest(unittest.TestCase):
    """[unit] Extra feature nr 4, experiment 4: the smoke test found a missing security header, but the job still ended
    as success, because "script | tee" ends with the exit code of tee, not of the script."""

    def test_every_step_that_pipes_a_script_into_tee_keeps_the_scripts_exit_code(self):
        workflows = Path(__file__).parent.parent / ".github" / "workflows"
        for workflow in sorted(workflows.glob("*.yml")):
            for line in workflow.read_text(encoding="utf-8").splitlines():
                if line.strip().startswith("run:") and "| tee" in line:
                    with self.subTest(workflow=workflow.name, line=line.strip()):
                        self.assertIn('exit "${PIPESTATUS[0]}"', line)

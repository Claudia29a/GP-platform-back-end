"""[unit] User story nr 14: the DORA calculations, without GitHub. Run: python -m unittest scripts/test_dora.py"""

import sys
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import dora  # noqa: E402  (the module sits next to this test)

UTC = timezone.utc
END = datetime(2026, 12, 2, 12, 0, tzinfo=UTC)


def at(days_ago: float, hours: float = 0) -> datetime:
    return END - timedelta(days=days_ago, hours=hours)


def deployment(service="intake-service", finished=None, commits=(), hotfix=False, sha="abc", smoke_failed=False):
    return dora.Deployment(service=service, finished=finished or at(1), sha=sha, commit_times=list(commits), hotfix=hotfix,
                           smoke_failed=smoke_failed)


class DeploymentFrequencyTest(unittest.TestCase):
    """[unit] Deployment frequency: successful deployments to production in the period."""

    def test_counts_the_deployments_in_the_period_and_per_week(self):
        deploys = [deployment(finished=at(d)) for d in (1, 5, 10, 20)] + [deployment(finished=at(40))]

        result = dora.metrics(deploys, [], days=28, end=END)

        self.assertEqual(result.deployments, 4)
        self.assertAlmostEqual(result.per_week, 1.0)

    def test_no_deployments_gives_no_numbers_instead_of_zeros(self):
        result = dora.metrics([], [], days=30, end=END)

        self.assertEqual(result.deployments, 0)
        self.assertIsNone(result.median_lead_time)
        self.assertIsNone(result.change_fail_rate)
        self.assertIsNone(result.rework_rate)


class ChangeLeadTimeTest(unittest.TestCase):
    """[unit] Change lead time: from each commit to the deployment that brought it to production."""

    def test_takes_the_median_over_every_commit(self):
        deploys = [
            deployment(finished=at(1), commits=[at(1, 2), at(1, 4)]),
            deployment(finished=at(3), commits=[at(3, 30)]),
        ]

        result = dora.metrics(deploys, [], days=30, end=END)

        self.assertEqual(result.median_lead_time, timedelta(hours=4))

    def test_formats_durations_for_people(self):
        self.assertEqual(dora.duration(timedelta(minutes=42)), "42 min")
        self.assertEqual(dora.duration(timedelta(hours=5, minutes=30)), "5.5 h")
        self.assertEqual(dora.duration(timedelta(days=3, hours=12)), "3.5 days")
        self.assertEqual(dora.duration(None), "n/a")


class InstabilityTest(unittest.TestCase):
    """[unit] Change fail rate, deployment rework rate and failed deployment recovery time, from `hotfix` pull requests."""

    def test_a_deployment_followed_by_a_hotfix_failed_and_the_hotfix_is_rework(self):
        deploys = [
            deployment(finished=at(10), sha="ok"),
            deployment(finished=at(5), sha="broken"),
            deployment(finished=at(5) + timedelta(hours=3), sha="fix", hotfix=True),
            deployment(finished=at(1), sha="next"),
        ]

        result = dora.metrics(deploys, [], days=30, end=END)

        self.assertAlmostEqual(result.change_fail_rate, 0.25)
        self.assertAlmostEqual(result.rework_rate, 0.25)
        self.assertEqual(result.median_recovery_time, timedelta(hours=3))

    def test_each_service_is_judged_by_its_own_next_deployment(self):
        deploys = [
            deployment(service="intake-service", finished=at(5)),
            deployment(service="messaging-service", finished=at(4), hotfix=True),
        ]

        self.assertEqual(dora.metrics([d for d in deploys if d.service == "intake-service"], [], days=30, end=END).change_fail_rate, 0)

    def test_a_failure_just_before_the_period_still_finds_its_hotfix(self):
        deploys = [deployment(finished=at(31), sha="broken"), deployment(finished=at(29), sha="fix", hotfix=True)]

        result = dora.metrics(deploys, [], days=30, end=END)

        self.assertEqual(result.deployments, 1)
        self.assertAlmostEqual(result.rework_rate, 1.0)
        self.assertEqual(result.median_recovery_time, timedelta(days=2))


class SmokeTestTest(unittest.TestCase):
    """[unit] User story nr 16: a deployment whose smoke test failed is a failed deployment; the next deployment recovers it."""

    def test_a_failed_smoke_test_counts_as_a_failed_deployment_until_the_next_deployment(self):
        deploys = [deployment(finished=at(5), smoke_failed=True), deployment(finished=at(5) + timedelta(minutes=40)), deployment(finished=at(1))]

        result = dora.metrics(deploys, [], days=30, end=END)

        self.assertAlmostEqual(result.change_fail_rate, 1 / 3)
        self.assertEqual(result.median_recovery_time, timedelta(minutes=40))

    def test_the_smoke_test_job_of_the_run_is_read(self):
        jobs = [FromGitHubTest.DEPLOY, {"name": "smoke-test / smoke-test", "conclusion": "failure"}]

        found = dora.deployment_from("intake-service", FromGitHubTest.RUN, jobs, None, FromGitHubTest.COMMITS)

        self.assertTrue(found.smoke_failed)


def rollback(finished, version, service="intake-service"):
    return dora.Rollback(service=service, finished=finished, version=version)


class RollbackTest(unittest.TestCase):
    """[unit] Extra feature nr 4, experiment 3: a release that production had to be rolled back from is a failed
    deployment, also when no smoke test failed and no hotfix was deployed. A drill is not."""

    def test_a_rollback_to_another_version_fails_the_deployment_before_it_and_ends_its_recovery(self):
        deploys = [deployment(finished=at(3), sha="old"), deployment(finished=at(2), sha="broken")]

        result = dora.metrics(deploys, [], days=30, end=END, rollbacks=[rollback(at(2) + timedelta(minutes=4), "old")])

        self.assertEqual(result.change_fail_rate, 0.5)
        self.assertEqual(result.median_recovery_time, timedelta(minutes=4))

    def test_a_rollback_and_a_hotfix_of_one_release_count_once_with_the_quickest_recovery(self):
        deploys = [deployment(finished=at(3), sha="old"), deployment(finished=at(2), sha="broken"),
                   deployment(finished=at(2) + timedelta(minutes=20), sha="fixed", hotfix=True)]

        result = dora.metrics(deploys, [], days=30, end=END, rollbacks=[rollback(at(2) + timedelta(minutes=4), "old")])

        self.assertAlmostEqual(result.change_fail_rate, 1 / 3)
        self.assertEqual(result.median_recovery_time, timedelta(minutes=4))

    def test_a_drill_that_puts_the_same_version_back_is_no_failure(self):
        deploys = [deployment(finished=at(3), sha="old"), deployment(finished=at(2), sha="good")]
        drill = [rollback(at(2) + timedelta(minutes=2), "old"), rollback(at(2) + timedelta(minutes=5), "good")]

        result = dora.metrics(deploys, [], days=30, end=END, rollbacks=drill)

        self.assertEqual(result.change_fail_rate, 0)
        self.assertIsNone(result.median_recovery_time)

    def test_a_rollback_to_the_running_version_is_no_failure(self):
        result = dora.metrics([deployment(finished=at(2), sha="good")], [], days=30, end=END,
                              rollbacks=[rollback(at(1), "good")])

        self.assertEqual(result.change_fail_rate, 0)

    def test_the_app_and_version_come_from_the_run_name_or_else_from_the_log(self):
        named = {"conclusion": "success", "updated_at": "2026-12-15T14:52:37Z",
                 "display_title": "rollback frontend to ed0f718b3f4f5aa2a698ec2efbedf99a1c567063"}
        unnamed = {"conclusion": "success", "updated_at": "2026-12-15T14:05:04Z", "display_title": "rollback"}
        log = "2026-12-15T14:03:30.42Z   APP: intake-service\n2026-12-15T14:03:30.42Z   VERSION: 6c93b9d\n"

        self.assertEqual(dora.rollback_from(named, ""),
                         dora.Rollback("frontend", datetime(2026, 12, 15, 14, 52, 37, tzinfo=UTC), "ed0f718b3f4f5aa2a698ec2efbedf99a1c567063"))
        self.assertEqual(dora.rollback_from(unnamed, log),
                         dora.Rollback("intake-service", datetime(2026, 12, 15, 14, 5, 4, tzinfo=UTC), "6c93b9d"))

    def test_a_failed_rollback_counts_for_nothing(self):
        self.assertIsNone(dora.rollback_from({"conclusion": "failure", "updated_at": "2026-12-15T14:34:18Z",
                                              "display_title": "rollback intake-service to 9d3b080"}, ""))


class FailingRunsTest(unittest.TestCase):
    """[unit] Extra feature nr 3, teacher's feedback: failing runs must be measured too, or the numbers look better
    than they are. Every case comes from a real CareBridge run found when the report was validated."""

    RUN = {"id": 7, "head_sha": "sha-7", "conclusion": "success", "run_attempt": 2, "updated_at": "2026-12-16T09:10:00Z",
           "event": "push", "created_at": "2026-12-16T08:53:00Z"}
    DEPLOY = {"id": 70, "name": "deploy", "conclusion": "success", "completed_at": "2026-12-16T09:01:00Z",
              "steps": [{"name": "Deploy to Azure Container Apps", "conclusion": "success"}]}
    SMOKE_OK = {"id": 71, "name": "smoke-test / smoke-test", "conclusion": "success"}
    SMOKE_FAILED = {"id": 72, "name": "smoke-test / smoke-test", "conclusion": "failure"}

    @staticmethod
    def log(*rows):
        return "".join(f"2026-12-16T09:02:00.0Z | {'✅' if ok else '❌'} | {name} | {detail} |\n" for ok, name, detail in rows)

    def deployment(self, last, earlier=(), logs=None):
        return dora.deployment_from("frontend", self.RUN, last, None, [], earlier=earlier, logs=logs or {})

    def test_a_smoke_test_that_failed_before_a_re_run_still_counts(self):
        logs = {72: self.log((False, "Front-end loads, with its security headers", "header x-frame-options missing or wrong"))}

        found = self.deployment([self.DEPLOY, self.SMOKE_OK], earlier=[[self.DEPLOY, self.SMOKE_FAILED]], logs=logs)

        self.assertTrue(found.smoke_failed)

    def test_a_green_smoke_test_whose_report_shows_a_failed_check_counts(self):
        # Before 15 December the job always ended green, because its output was piped into tee.
        logs = {71: self.log((True, "Account Service is healthy", "ok"),
                             (False, "Front-end loads, with its security headers", "header x-frame-options missing or wrong"))}

        self.assertTrue(self.deployment([self.DEPLOY, self.SMOKE_OK], logs=logs).smoke_failed)

    def test_checks_that_failed_only_because_another_app_was_stopped_are_counted_apart(self):
        logs = {72: self.log((True, "Front-end loads, with its security headers", "ok"),
                             (False, "Account Service is healthy", dora.smoke_test.STOPPED))}

        found = self.deployment([self.DEPLOY, self.SMOKE_FAILED], logs=logs)

        self.assertFalse(found.smoke_failed)
        self.assertTrue(found.smoke_blocked)

    def test_a_failed_smoke_job_without_a_readable_report_counts_as_failed(self):
        self.assertTrue(self.deployment([self.DEPLOY, self.SMOKE_FAILED], logs={}).smoke_failed)

    def test_a_deploy_that_failed_at_the_azure_step_is_a_failed_deployment(self):
        failed = dict(self.DEPLOY, conclusion="failure", completed_at="2026-12-16T08:58:00Z",
                      steps=[{"name": "Deploy to Azure Container Apps", "conclusion": "failure"}])

        alone = self.deployment([failed])
        then_fixed = self.deployment([self.DEPLOY], earlier=[[failed]])

        self.assertFalse(alone.deployed)
        self.assertTrue(alone.deploy_failed)
        self.assertTrue(then_fixed.deployed and then_fixed.deploy_failed)

    def test_a_deploy_that_failed_before_reaching_azure_is_no_deployment(self):
        # 7 October: the Azure login failed, so nothing reached production; the run counts as stopped before production.
        login = dict(self.DEPLOY, conclusion="failure", steps=[{"name": "Run azure/login@v3", "conclusion": "failure"}])

        self.assertIsNone(self.deployment([login]))

    def test_failed_deployments_count_in_the_fail_rate_but_not_in_the_frequency(self):
        ok = deployment(finished=at(3), sha="ok")
        broken = dora.Deployment(service="intake-service", finished=at(2), sha="broken", deployed=False, deploy_failed=True)
        fixed = deployment(finished=at(2) + timedelta(minutes=6), sha="fixed")

        result = dora.metrics([ok, broken, fixed], [], days=28, end=END)

        self.assertEqual(result.deployments, 2)
        self.assertAlmostEqual(result.change_fail_rate, 1 / 3)
        self.assertEqual(result.median_recovery_time, timedelta(minutes=6))

    def test_a_deploy_that_failed_and_then_passed_in_a_re_run_recovers_at_the_re_run(self):
        both = dora.Deployment(service="frontend", finished=at(2), sha="x", deploy_failed=True,
                               failed_at=at(2) - timedelta(minutes=9))

        result = dora.metrics([both], [], days=28, end=END)

        self.assertEqual(result.change_fail_rate, 1)
        self.assertEqual(result.median_recovery_time, timedelta(minutes=9))

    def test_a_rollback_run_that_failed_at_the_azure_step_is_a_failed_deployment(self):
        # Extra feature nr 4, experiment 3, the proof: a broken version deployed by the rollback workflow.
        run = {"conclusion": "failure", "updated_at": "2026-12-15T14:34:18Z", "display_title": "rollback intake-service to 9d3b080"}
        jobs = [{"name": "rollback", "conclusion": "failure", "completed_at": "2026-12-15T14:34:10Z",
                 "steps": [{"name": "Deploy the earlier version", "conclusion": "failure"}]}]

        found = dora.failed_rollback_from(run, jobs, "")

        self.assertEqual((found.service, found.sha, found.deployed, found.deploy_failed), ("intake-service", "9d3b080", False, True))
        self.assertIsNone(dora.failed_rollback_from(run, [dict(jobs[0], steps=[{"name": "Check the app and the version", "conclusion": "failure"}])], ""))

    def test_the_deploy_steps_the_report_looks_for_exist_in_every_pipeline(self):
        workflows = Path(__file__).parent.parent / ".github" / "workflows"
        for name in ("account-service.yml", "intake-service.yml", "messaging-service.yml"):
            with self.subTest(workflow=name):
                self.assertIn(f"- name: {dora.DEPLOY_STEP}", (workflows / name).read_text(encoding="utf-8"))
        self.assertIn(f"- name: {dora.ROLLBACK_STEP}", (workflows / "rollback.yml").read_text(encoding="utf-8"))

    def test_the_list_of_runs_says_when_a_deployment_was_rolled_back(self):
        old, broken = deployment(finished=at(3), sha="old"), deployment(finished=at(2), sha="broken")

        rolled = dora.rolled_back([old, broken], [rollback(at(2) + timedelta(minutes=4), "old")])

        self.assertEqual(rolled, [broken])
        self.assertIn("rolled back", dora.counted_as(broken, None, rolled_back=True))

    def test_the_report_lists_every_run_and_how_it_was_counted(self):
        ledger = [("frontend", "https://github.com/x/runs/7", at(1), "deployment; smoke test blocked by a stopped app")]
        per_service = {"frontend": dora.metrics([deployment(service="frontend")], [], days=30, end=END)}

        text = dora.report({30: per_service}, END, ledger)

        self.assertIn("https://github.com/x/runs/7", text)
        self.assertIn("smoke test blocked by a stopped app", text)


class StoppedBeforeProductionTest(unittest.TestCase):
    """[unit] Runs on main that never reached production are counted, but are not failed deployments."""

    def test_counts_stopped_runs_and_re_runs_in_the_period(self):
        stopped = [
            dora.Stopped(service="intake-service", at=at(2), reason="failed"),
            dora.Stopped(service="intake-service", at=at(3), reason="re-run"),
            dora.Stopped(service="intake-service", at=at(60), reason="failed"),
        ]

        result = dora.metrics([deployment()], stopped, days=30, end=END)

        self.assertEqual(result.stopped, 1)
        self.assertEqual(result.re_runs, 1)
        self.assertEqual(result.change_fail_rate, 0)


class FromGitHubTest(unittest.TestCase):
    """[unit] Turning GitHub's runs, jobs and pull requests into deployments."""

    RUN = {"id": 1, "head_sha": "merge-sha", "conclusion": "success", "run_attempt": 1, "updated_at": "2026-12-01T10:30:00Z"}
    DEPLOY = {"name": "deploy", "conclusion": "success", "completed_at": "2026-12-01T10:20:00Z"}
    PULL = {"number": 32, "merge_commit_sha": "merge-sha", "labels": [{"name": "hotfix"}]}
    COMMITS = [
        {"sha": "a", "parents": [{}], "commit": {"committer": {"date": "2026-12-01T08:20:00Z"}}},
        {"sha": "m", "parents": [{}, {}], "commit": {"committer": {"date": "2026-12-01T09:00:00Z"}}},
    ]

    def test_a_successful_deploy_job_is_a_deployment_with_its_pull_requests_commits(self):
        found = dora.deployment_from("messaging-service", self.RUN, [self.DEPLOY], self.PULL, self.COMMITS)

        self.assertEqual(found.finished, datetime(2026, 12, 1, 10, 20, tzinfo=UTC))
        self.assertEqual(found.commit_times, [datetime(2026, 12, 1, 8, 20, tzinfo=UTC)], "merge commits are left out")
        self.assertTrue(found.hotfix)

    def test_a_run_without_a_successful_deploy_job_is_no_deployment(self):
        skipped = {"name": "deploy", "conclusion": "skipped", "completed_at": "2026-12-01T10:20:00Z"}

        self.assertIsNone(dora.deployment_from("messaging-service", self.RUN, [skipped], self.PULL, self.COMMITS))

    def test_stopped_runs_and_re_runs_are_recognised(self):
        failed = dict(self.RUN, conclusion="failure")
        rerun = dict(self.RUN, run_attempt=2)

        self.assertEqual(dora.stopped_from("intake-service", failed, [dict(self.DEPLOY, conclusion="skipped")]).reason, "failed")
        self.assertEqual(dora.stopped_from("intake-service", rerun, [self.DEPLOY]).reason, "re-run")
        self.assertIsNone(dora.stopped_from("intake-service", self.RUN, [self.DEPLOY]))


class ReportTest(unittest.TestCase):
    """[unit] The report that the weekly workflow shows on its run page."""

    def test_has_a_row_per_service_and_explains_the_hotfix_label(self):
        per_service = {"intake-service": dora.metrics([deployment(commits=[at(1, 2)])], [], days=30, end=END)}

        text = dora.report({30: per_service}, END)

        self.assertIn("| intake-service | 1 |", text)
        self.assertIn("Last 30 days", text)
        self.assertIn("`hotfix`", text)


class BenchmarkTest(unittest.TestCase):
    """[unit] Extra feature nr 3: each number is placed in the answer levels of DORA's 2025 survey, with the share of
    respondents at that level or better, so the report says how good a number is."""

    def test_lead_time_levels(self):
        self.assertEqual(dora.benchmark("lead_time", timedelta(minutes=25)), ("Less than one hour", 9.4))
        self.assertEqual(dora.benchmark("lead_time", timedelta(hours=5)), ("Less than one day", 24.4))
        self.assertEqual(dora.benchmark("lead_time", timedelta(days=3)), ("Between one day and one week", 56.4))
        self.assertEqual(dora.benchmark("lead_time", timedelta(days=400)), ("More than six months", 100.0))

    def test_deployment_frequency_levels_from_deployments_per_week(self):
        self.assertEqual(dora.benchmark("frequency", 20), ("On demand (multiple deploys per day)", 16.2))
        self.assertEqual(dora.benchmark("frequency", 7), ("Between once per hour and once per day", 22.7))
        self.assertEqual(dora.benchmark("frequency", 2.8), ("Between once per day and once per week", 44.6))
        self.assertEqual(dora.benchmark("frequency", 0.5), ("Between once per week and once per month", 76.1))
        self.assertEqual(dora.benchmark("frequency", 0), ("Fewer than once per six months", 100.0))

    def test_change_fail_and_rework_rate_levels(self):
        self.assertEqual(dora.benchmark("change_fail_rate", 0.0), ("0%-2%", 8.5))
        self.assertEqual(dora.benchmark("change_fail_rate", 0.10), ("8%-16%", 62.2))
        self.assertEqual(dora.benchmark("rework_rate", 0.0), ("0%-2%", 6.9))
        self.assertEqual(dora.benchmark("rework_rate", 0.7), (">64%", 100.0))

    def test_recovery_time_levels(self):
        self.assertEqual(dora.benchmark("recovery", timedelta(minutes=40)), ("Less than one hour", 21.3))
        self.assertEqual(dora.benchmark("recovery", timedelta(days=2)), ("Between one day and one week", 84.5))

    def test_no_number_means_no_level(self):
        self.assertIsNone(dora.benchmark("recovery", None))
        self.assertIsNone(dora.benchmark("change_fail_rate", None))

    def test_the_report_compares_each_service_and_warns_against_targets(self):
        per_service = {"intake-service": dora.metrics([deployment(commits=[at(1, 2)])], [], days=30, end=END)}

        text = dora.report({30: per_service}, END)

        self.assertIn("Compared with DORA's 2025 survey", text)
        self.assertIn("| intake-service | Between once per week and once per month (top 76%) |", text)
        self.assertIn("not a target", text)


if __name__ == "__main__":
    unittest.main()

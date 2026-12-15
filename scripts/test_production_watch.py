"""[unit] Extra feature nr 4: when production is in trouble, and when it is simply switched off.
Run: python3 -m unittest scripts/test_production_watch.py"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import production_watch as watch  # noqa: E402  (the module sits next to this test)


def app(name, status="Running", provisioning="Succeeded", replicas=()):
    return watch.App(name, status, provisioning, list(replicas))


def replica(ready=True, restarts=0, state="Running"):
    return watch.Replica(ready, restarts, state)


class ProblemsTest(unittest.TestCase):
    def test_all_healthy_is_no_problem(self):
        apps = [app("intake-service", replicas=[replica()]), app("frontend")]
        self.assertEqual(watch.problems("Ready", apps), [])

    def test_a_stopped_database_while_the_apps_run_is_a_problem(self):
        found = watch.problems("Stopped", [app("intake-service")])
        self.assertEqual(len(found), 1)
        self.assertIn("database", found[0])
        self.assertIn("Stopped", found[0])

    def test_everything_switched_off_on_purpose_is_no_problem(self):
        apps = [app("intake-service", status="Stopped"), app("frontend", status="Stopped")]
        self.assertEqual(watch.problems("Stopped", apps), [])

    def test_an_app_that_keeps_restarting_and_is_not_ready_is_a_problem(self):
        found = watch.problems("Ready", [app("intake-service", replicas=[replica(ready=False, restarts=3)])])
        self.assertEqual(found, ["intake-service keeps restarting and is not ready (3 restarts)."])

    def test_restarts_from_an_earlier_outage_on_a_ready_app_are_no_problem(self):
        # Seen on Azure: after the database came back, the healthy replica still counted 4 restarts.
        self.assertEqual(watch.problems("Ready", [app("intake-service", replicas=[replica(ready=True, restarts=4)])]), [])

    def test_a_normal_cold_start_is_no_problem(self):
        self.assertEqual(watch.problems("Ready", [app("intake-service", replicas=[replica(ready=False, restarts=0)])]), [])

    def test_a_replica_that_is_not_running_is_a_problem(self):
        found = watch.problems("Ready", [app("account-service", replicas=[replica(ready=False, restarts=0, state="NotRunning")])])
        self.assertEqual(found, ["account-service is not running (Azure: NotRunning)."])

    def test_a_failed_update_of_an_app_is_a_problem(self):
        found = watch.problems("Ready", [app("frontend", provisioning="Failed")])
        self.assertEqual(found, ["frontend: the last change to the app failed (Azure: Failed)."])

    def test_a_stopped_app_is_not_checked(self):
        stopped = app("messaging-service", status="Stopped", replicas=[replica(ready=False, restarts=9, state="NotRunning")])
        self.assertEqual(watch.problems("Ready", [stopped]), [])

    def test_one_app_stopped_while_the_others_run_is_a_problem(self):
        # Experiment 2: intake-service stopped, the rest running; the watch said "No problems found".
        apps = [app("intake-service", status="Stopped"), app("frontend"), app("account-service")]
        self.assertEqual(watch.problems("Ready", apps),
                         ["intake-service is stopped while frontend, account-service run: part of CareBridge is down."])


class ParseTest(unittest.TestCase):
    def test_reads_the_azure_answers(self):
        shown = {"name": "intake-service", "properties": {"runningStatus": "Running", "provisioningState": "Succeeded"}}
        replicas = [{"properties": {"runningState": "Running", "containers": [{"ready": False, "restartCount": 2}]}}]
        self.assertEqual(
            watch.parse_app(shown, replicas),
            app("intake-service", replicas=[replica(ready=False, restarts=2)]),
        )

    def test_missing_fields_count_as_not_ready(self):
        shown = {"name": "frontend", "properties": {}}
        self.assertEqual(watch.parse_app(shown, [{"properties": {}}]), app("frontend", "Unknown", "Unknown", [replica(False, 0, "Unknown")]))


class ReportTest(unittest.TestCase):
    def test_report_lists_the_problems(self):
        text = watch.report("Stopped", [app("intake-service")], ["The database is Stopped."])
        self.assertIn("The database is Stopped.", text)
        self.assertIn("intake-service", text)

    def test_report_when_all_is_well(self):
        self.assertIn("No problems", watch.report("Ready", [app("intake-service")], []))


if __name__ == "__main__":
    unittest.main()

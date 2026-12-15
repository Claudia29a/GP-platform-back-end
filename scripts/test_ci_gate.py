"""[unit] Extra feature nr 1: the gate, the one required check that passes only when every other pipeline of the
pull request passed. Run: python3 -m unittest scripts/test_ci_gate.py"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import ci_gate  # noqa: E402  (the module sits next to this test)

OWN = 99


def run(run_id, name, status="completed", conclusion="success", workflow_id=None, number=1, event="pull_request"):
    return {"id": run_id, "name": name, "status": status, "conclusion": conclusion, "workflow_id": workflow_id or run_id,
            "run_number": number, "event": event}


class VerdictTest(unittest.TestCase):
    """[unit] When the gate waits, passes or fails."""

    def test_waits_while_another_pipeline_is_still_running(self):
        runs = [run(1, "intake-service", status="in_progress", conclusion=None), run(OWN, "ci-gate", status="in_progress")]

        state, _ = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "wait")

    def test_passes_when_every_other_pipeline_succeeded_or_had_nothing_to_do(self):
        runs = [run(1, "intake-service"), run(2, "migration-check"), run(3, "account-service", conclusion="skipped"),
                run(OWN, "ci-gate", status="in_progress")]

        state, message = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "pass")
        self.assertIn("intake-service", message)

    def test_an_earlier_cancelled_run_of_the_gate_itself_does_not_count(self):
        # Extra feature nr 4: adding the label hotfix to PR #45 started a second gate run, which cancelled the first;
        # the second then failed with "Failed: ci-gate (cancelled)".
        runs = [run(1, "intake-service"), run(OWN - 1, "ci-gate", conclusion="cancelled", workflow_id=50, number=1),
                run(OWN, "ci-gate", status="in_progress", workflow_id=50, number=2)]

        state, message = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "pass")
        self.assertNotIn("ci-gate", message)

    def test_fails_and_names_the_pipeline_that_failed(self):
        runs = [run(1, "intake-service", conclusion="failure"), run(2, "migration-check"), run(OWN, "ci-gate", status="in_progress")]

        state, message = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "fail")
        self.assertIn("intake-service", message)
        self.assertIn("failure", message)

    def test_a_cancelled_or_timed_out_pipeline_is_not_a_pass(self):
        for conclusion in ("cancelled", "timed_out", "action_required"):
            with self.subTest(conclusion=conclusion):
                state, _ = ci_gate.verdict([run(1, "e2e", conclusion=conclusion)], OWN)
                self.assertEqual(state, "fail")

    def test_a_documentation_only_change_with_no_other_pipelines_passes(self):
        state, _ = ci_gate.verdict([run(OWN, "ci-gate", status="in_progress")], OWN)

        self.assertEqual(state, "pass")

    def test_only_the_newest_run_of_each_pipeline_counts(self):
        """A pipeline that failed and then passed after a new commit or a re-run is judged by its newest run."""
        runs = [run(1, "intake-service", conclusion="failure", workflow_id=7, number=4),
                run(2, "intake-service", conclusion="success", workflow_id=7, number=5)]

        state, _ = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "pass")

    def test_runs_that_are_not_for_the_pull_request_are_ignored(self):
        runs = [run(1, "synthetic-journey", conclusion="failure", event="schedule"), run(2, "intake-service")]

        state, _ = ci_gate.verdict(runs, OWN)

        self.assertEqual(state, "pass")


if __name__ == "__main__":
    unittest.main()

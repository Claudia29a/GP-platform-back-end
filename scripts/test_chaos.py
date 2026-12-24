"""[unit] Extra feature nr 4, teacher's feedback ("incorporate tests like this in your continuous monitoring, look for
chaos engineering"): the chaos experiments that `chaos.yml` runs every week. These tests use a pretend platform, so they
check the experiments' own logic: what counts as passed, and that a fault is always undone.
Run: python3 -m unittest scripts/test_chaos.py"""

import unittest
from pathlib import Path

import chaos

ROOT = Path(__file__).parent.parent


class FakeClock:
    def __init__(self):
        self.now = 0.0

    def time(self):
        return self.now

    def sleep(self, seconds):
        self.now += seconds


class FakePlatform:
    """The platform as designed: a stopped database makes only its own service not ready; a stopped or hanging service
    fails only its own requests. Knobs make it behave badly in one way, to see that an experiment notices."""

    def __init__(self, clock, ready_without_db=(), spreads_to=None, start_takes=0.0, broken_from_start=(),
                 hangs_when_stopped=False):
        self.clock = clock
        self.hangs_when_stopped = hangs_when_stopped
        self.stopped, self.paused = set(broken_from_start), set()
        self.ready_without_db = set(ready_without_db)
        self.spreads_to = spreads_to or {}
        self.start_takes = start_takes
        self.started_at = {}
        self.actions = []

    def act(self, action, container):
        self.actions.append((action, container))
        if action == "stop":
            self.stopped.add(container)
        elif action == "start":
            self.stopped.discard(container)
            self.started_at[container] = self.clock.time()
        elif action == "pause":
            self.paused.add(container)
        elif action == "unpause":
            self.paused.discard(container)

    def _up(self, container):
        starting = self.clock.time() - self.started_at.get(container, -1e9) < self.start_takes
        return container not in self.stopped and not starting

    def get(self, path, timeout):
        if path == chaos.SITE_PATH:
            return 200 if "frontend" not in self.stopped else None
        service = chaos.service_of(path)
        if service in self.paused or (self.hangs_when_stopped and service in self.stopped):
            self.clock.sleep(timeout)  # no answer: the caller waits until it gives up
            return None
        if not self._up(service):
            return 502
        if path.endswith("liveness"):
            return 200
        broken_by = [s for s, victims in self.spreads_to.items() if service in victims and not self._up(s)]
        db_down = not self._up(chaos.database_of(service)) and service not in self.ready_without_db
        return 503 if db_down or broken_by else 200


def run(platform, clock, experiments=None):
    return chaos.run_all(experiments or chaos.experiments(), platform, clock)


class ChaosExperimentTest(unittest.TestCase):

    def test_every_experiment_passes_on_a_platform_that_behaves_as_designed(self):
        clock = FakeClock()
        results = run(FakePlatform(clock), clock)
        self.assertTrue(results)
        for r in results:
            with self.subTest(experiment=r.name):
                self.assertTrue(r.passed, r.problems)

    def test_a_service_that_stays_ready_without_its_database_fails_the_experiment(self):
        # Experiment 1 of 15 December: the database was down and nothing said so.
        clock = FakeClock()
        results = run(FakePlatform(clock, ready_without_db={"intake-service"}), clock)
        failed = [r for r in results if not r.passed]
        self.assertEqual(["database-outage intake-service"], [r.name for r in failed])
        self.assertIn("still ready", " ".join(failed[0].problems))

    def test_a_stopped_service_whose_requests_hang_instead_of_failing_fails_the_experiment(self):
        # Found by the first run on 24 December: with a service stopped, the front-end let a user wait 39 s for a 502.
        clock = FakeClock()
        results = run(FakePlatform(clock, hangs_when_stopped=True), clock)
        failed = sorted(r.name for r in results if not r.passed)
        self.assertEqual(sorted(f"service-outage {s}" for s in chaos.ROUTES), failed)
        self.assertIn("no error", " ".join(r.problems[0] for r in results if not r.passed))

    def test_a_failure_that_spreads_to_another_service_fails_the_experiment(self):
        clock = FakeClock()
        results = run(FakePlatform(clock, spreads_to={"intake-service": {"messaging-service"}}), clock)
        failed = {r.name: r for r in results if not r.passed}
        self.assertIn("service-outage intake-service", failed)
        self.assertIn("messaging-service", " ".join(failed["service-outage intake-service"].problems))

    def test_a_service_that_does_not_come_back_in_time_fails_the_experiment(self):
        clock = FakeClock()
        results = run(FakePlatform(clock, start_takes=chaos.RECOVERY_LIMIT + 60), clock)
        outages = [r for r in results if r.name.startswith("service-outage")]
        self.assertTrue(outages)
        for r in outages:
            with self.subTest(experiment=r.name):
                self.assertFalse(r.passed)
                self.assertIn("not back", " ".join(r.problems))

    def test_the_fault_is_always_undone_even_when_a_check_breaks(self):
        clock = FakeClock()
        platform = FakePlatform(clock)
        original_get = platform.get

        def breaks_during_the_fault(path, timeout):
            if platform.stopped or platform.paused:
                raise ConnectionResetError("the check itself broke")
            return original_get(path, timeout)

        platform.get = breaks_during_the_fault
        results = run(platform, clock)
        self.assertFalse(any(r.passed for r in results))
        self.assertEqual(set(), platform.stopped)
        self.assertEqual(set(), platform.paused)

    def test_no_experiment_starts_on_a_platform_that_is_already_broken(self):
        # Breaking something that is already broken teaches nothing and may make things worse.
        clock = FakeClock()
        platform = FakePlatform(clock, broken_from_start={"account-service"})
        results = run(platform, clock)
        self.assertFalse(any(r.passed for r in results))
        self.assertIn("not in its normal state", " ".join(results[0].problems))
        self.assertEqual([], [a for a in platform.actions if a[0] in ("stop", "pause")])

    def test_the_report_shows_every_experiment_with_its_times(self):
        clock = FakeClock()
        results = run(FakePlatform(clock), clock)
        text = chaos.report(results)
        for r in results:
            with self.subTest(experiment=r.name):
                self.assertIn(r.name, text)
        self.assertIn("All experiments passed", text)

    def test_every_service_and_its_database_are_in_the_experiments(self):
        services = sorted(p.parent.name for p in ROOT.glob("*-service/build.gradle"))
        compose = (ROOT / "docker-compose.yml").read_text(encoding="utf-8")
        names = [e.name for e in chaos.experiments()]
        for service in services:
            with self.subTest(service=service):
                self.assertIn(service, chaos.ROUTES, "no route through the front-end for this service")
                self.assertIn(f"\n  {chaos.database_of(service)}:", compose)
                self.assertIn(f"database-outage {service}", names)
                self.assertIn(f"service-outage {service}", names)


if __name__ == "__main__":
    unittest.main()

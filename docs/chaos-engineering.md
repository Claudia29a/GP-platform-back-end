# Chaos engineering

Extra feature nr 4, teacher's feedback: "investigate how you would incorporate tests like this in your continuous
monitoring of the application (look for SW chaos engineering)". The four "break it on purpose" experiments of
15 December 2026 were done once, by hand. This page explains how CareBridge now repeats them automatically.

## What chaos engineering asks

The [Principles of Chaos Engineering](https://principlesofchaos.org/) describe an experiment in four steps: define the
normal state as something you can measure, state a hypothesis that it stays normal when something breaks, break one
thing on purpose, and check the hypothesis. They also ask to keep the harm small (the blast radius) and to automate the
experiments so they run continuously, because a system changes after every release.

## Where each experiment runs now

| Experiment of 15 December | Now checked by | How often |
| --- | --- | --- |
| 1. Database stopped | `chaos.yml`: every database stopped, one at a time | Every Monday, and by hand |
| 2. Intake Service stopped | `chaos.yml`: every service stopped, and every service made to hang | Every Monday, and by hand |
| 3. A version that cannot start | The smoke test after every deploy, then the rollback workflow | Every release |
| 4. A missing security header | The smoke test and the [e2e] security-header test | Every release and every pull request |
| (Production itself) | `production-watch.yml`: asks Azure whether the database and apps are healthy | Every 15 minutes |

## The weekly experiments (`chaos.yml`, `scripts/chaos.py`)

The workflow starts the whole platform in Docker on a GitHub runner, as the e2e tests do (3 services, 3 PostgreSQL
databases, the front-end). The script then runs nine experiments, one at a time: for each service, its database is
stopped, the service is stopped, and the service is paused so that it hangs. Every check goes through the front-end,
the way a user's request travels.

Each experiment passes only when:

1. **The failure is reported within 10 s.** A stopped database or service gives the user an error, instead of a
   request that hangs or a service that looks healthy. Experiment 1 found 14 minutes without any report.
2. **It does not spread.** For 20 s, the other services and the site must keep answering.
3. **A database outage does not look like a dead service.** The service stays alive, so the platform does not restart
   it for nothing.
4. **It repairs itself.** After the fault is undone, everything is back to normal within 180 s.

Two safety rules: a fault is always undone, also when a check breaks; and nothing is broken while the platform is not
in its normal state. A failed experiment fails the run, GitHub emails the repository owner, and the run page shows a
table with every experiment, its times and its problems. The script's logic has 9 [unit] tests in
`scripts/test_chaos.py`.

Run one experiment by hand: Actions, *chaos*, *Run workflow*, and type part of its name (for example `database`).
Locally: `docker compose up -d --wait`, then `python3 scripts/chaos.py --site http://localhost:4200`.

## What the first runs found (24 December 2026)

The first local run passed all nine experiments, but only because a check gave up after 5 s. Measured by hand, a user
whose request went to a stopped service waited **39 s** for an error, and **60 s** when the service hung: nginx in the
front-end waits 60 s by default. The experiment was made stricter first (a stopped service must give an error within
10 s; it then failed for all three services), and the front-end got `proxy_connect_timeout 5s` (front-end pull request,
with a [unit] test). Now the error comes after about 3 s, and all nine experiments pass.

A hanging service still makes its own requests wait up to 60 s, on purpose: Azure holds a request while an app that
was scaled to zero starts, and the Messaging Service waits up to 30 s for the Intake Service. The other services are
not affected, which is what the hanging-service experiments check.

## Why not in production

| Option | Why not (yet) |
| --- | --- |
| Break things in production on a schedule, like Netflix's [Chaos Monkey](https://github.com/Netflix/chaosmonkey) | Every service has one replica, so a fault in production is an outage for users, not a test. The apps are also stopped most of the time to stay within the free Azure budget. |
| [Azure Chaos Studio](https://azure.microsoft.com/en-us/pricing/details/chaos-studio/) | It is billed per experiment action, and CareBridge's Azure budget is €0. |

With two replicas per service and a budget, the next step would be one small production experiment at a quiet time
(for example, stopping one replica), with the production watch and the smoke test as the checks.

## Limits

- The experiments run on a copy of the platform in Docker, not on Azure. Azure-specific behaviour (cold starts, the
  ingress, the managed database) is covered by the production watch and the smoke test, not by these experiments.
- The checks use the health endpoints, because those are the only ones open without signing in. The [e2e] tests cover
  the user journeys themselves.

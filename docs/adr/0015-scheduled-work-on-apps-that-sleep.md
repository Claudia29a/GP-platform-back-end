# ADR-015 Scheduled work on apps that sleep

**Status:** Accepted on 1 December 2026.

## Context

User story nr 13 sends patients a reminder the day before their appointment. Scheduled work in a service only runs while the service runs, and CareBridge's apps scale to zero when nobody uses them, which keeps the costs at €0 (ADR-008). The 6-month clean-up already lives with this: it runs when a service starts and every hour while it runs. A reminder, however, must go out on time even on a quiet day.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| Keep the Messaging Service always running (minimum one replica) | The hourly job always runs | Costs money every hour |
| An Azure Container Apps job on a schedule | Made for this | Another resource to set up and pay for; it would need the service's database and secrets too |
| A free scheduled GitHub Actions workflow that wakes the service through its health check; the service sends the reminders as it starts and every hour while it runs | Free; no new Azure resource; the reminder logic stays in the service and is tested there | Depends on GitHub's scheduler, which can start a few minutes late; does nothing when the apps are stopped by hand |

## Decision

The **Messaging Service** sends reminders for appointments that start within the next 48 hours (until 15 December 2026: 24 hours) and have none yet, 20 seconds after it starts and then every hour while it runs, and records when each one went out. A failed email is not recorded, so it is tried again. A **GitHub Actions workflow** (`wake-for-reminders.yml`) calls the service's health check every day at 16:00 UTC, after the practice closes, which wakes it. An appointment booked or moved to less than 48 hours ahead counts its confirmation email as the reminder.

## Consequences

Reminders cost nothing and stay inside the service that owns appointments. They can arrive a little earlier than exactly one day before (whenever someone else woke the service), never twice, and on a day the apps are stopped by hand, none are sent; the workflow then shows a warning. A paid always-on service or a container job remains the better choice for a real practice.

## Update, 15 December 2026 (extra feature nr 4)

Breaking CareBridge on purpose showed that GitHub's scheduler is much less punctual than assumed above. The daily
16:00 UTC run started between 22:36 the evening before and 12:28 the next day, 6 to 20 hours late, and on 7 December
not at all, leaving up to 30 hours without a run. With a 24-hour window an appointment in such a gap got no reminder.
The window is now 48 hours, so any run in the two days before an appointment sends its reminder. Reminders now arrive
one to two days before, still once. The wake-up stays on GitHub (free); an Azure container job remains the punctual
option if a practice needs the reminder at a fixed time.

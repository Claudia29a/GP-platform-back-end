# ADR-016 Observability through structured logs in Log Analytics

**Status:** Accepted on 2 December 2026.

## Context

My teacher asked me to apply the three pillars of observability (logs, metrics and traces) to CareBridge (user story nr 15). The services only wrote plain-text logs, which Azure already sends to a Log Analytics workspace. Three limits applied: the budget is €0; the apps sleep when nobody uses them, so the first user waits for a cold start, which user story 10 cut from 26.8 to 5.6 seconds; and no personal or health data may leave the services in telemetry.

## Options considered

| Option | Pros | Cons |
| --- | --- | --- |
| Azure Container Apps' managed OpenTelemetry agent to Application Insights | Ready-made Azure views | Not supported on the Express environment CareBridge runs on (tested: `ExpressAppInsightsConfigNotSupported`); does not take metrics |
| The Application Insights Java agent | Microsoft's supported way; requests, dependencies, logs and metrics in ready-made views | Measured with half a CPU: start-up from 7.5–8.1 s to 23.5–24.6 s, and it cannot join the class archive without a diagnostic JVM setting |
| Grafana Cloud free plan | Real metrics and good dashboards | A new company receives data (GDPR), 14 days retention |
| Spring Boot's own Micrometer tracing with OpenTelemetry, writing spans and request metrics as structured log lines to the existing Log Analytics workspace, with a workbook as dashboard | Free, no new company, no agent; start-up measured unchanged (6.7–8.1 s); only listed fields leave the service | No ready-made Azure views such as the application map; the dashboard is my own |

## Decision

Every service writes **structured JSON logs** (Elastic Common Schema) with the trace ID of the request. Spring Boot's **Micrometer tracing with the OpenTelemetry bridge** traces every request (sampling 1.0, as traffic is low) and passes the trace on through W3C `traceparent` headers, for example from the Messaging Service to the Intake Service. A small exporter writes every finished **span** as one log line, and a reporter writes the **request metrics** every minute (count, total and longest time per route and result). Only listed fields are written: the route template, method, status, outcome, exception class and client name, never URLs, SQL, users or other attributes. Health checks, the separate steps of the security filter and the metrics report itself are left out. CareBridge's own numbers (questions sent, sign-ins, replies, bookings) are the requests of their route and result. An **Azure Workbook** on the workspace shows the three pillars; its definition is kept in `observability/carebridge-workbook.json`. The workspace has a **daily limit** of 0.15 GB, so it stays within the free 5 GB a month.

## Consequences

Observability costs nothing and adds no start-up time, and no personal data leaves the services in telemetry. Spans and metrics are log lines, so they share the 30-day retention and the daily limit of the logs: on a day with very heavy use, collection stops when the limit is reached, rather than costing money. Database calls are not traced yet, because that needs an extra library whose support for Spring Boot 4 I could not confirm. A paid Application Insights with an always-running app, or a hosted OpenTelemetry backend, remains the better choice for a real practice.

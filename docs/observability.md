# Observability

User story nr 15 (ADR-016). CareBridge applies the three pillars of observability, all as structured log lines in the
Log Analytics workspace that Azure Container Apps already sends the console output to. It costs nothing, adds no
start-up time, and no personal or health data is written.

| Pillar | What CareBridge writes | Example question it answers |
| --- | --- | --- |
| Logs | Every log line as JSON (Elastic Common Schema), with the `traceId` of the request it belongs to | What happened during this one request? |
| Traces | One line per finished span (`"event":"span"`): trace ID, span ID, parent span ID, name, kind, duration, route, method, status, outcome | Why was this booking slow: the Messaging Service or its call to the Intake Service? |
| Metrics | Every minute, per route and result (`"event":"metric"`): number of requests since the last report, their total and longest time | How many questions were sent today, and how many requests failed? |

**Following one request:** the trace ID travels with every call between services (W3C `traceparent` header), so a
booking in the Messaging Service and its check in the Intake Service share one trace ID. Find it in the workbook's
*Slowest requests* table, paste it as *Trace ID*, and the workbook shows every span and every log line of that request.

**Privacy by design:** only these fields of a span or metric are written: route template (`/intakes/{id}`, never the
real path), method, status, outcome, exception class and client name. URLs, SQL, users, headers and other attributes
are dropped, which the unit tests check. Health checks, the steps of the security filter and the metrics report itself
are not traced.

**CareBridge's own numbers** are requests of a route and result, for example `POST /intakes` with status 201 is a
question sent, and `POST /replies/{replyId}/appointment` with 201 is a booked appointment. The workbook lists them.

**Dashboard:** the Azure Workbook *CareBridge observability* (Azure portal: the Log Analytics workspace, Workbooks). Its
definition is `observability/carebridge-workbook.json`; `scripts/deploy-observability-workbook.sh` puts it on Azure.

**Cost guard:** the workspace has a daily limit of 0.15 GB (at most about 4.65 GB a month, within the free 5 GB). If the
limit is reached, collection stops for that day instead of costing money. In the last 30 days before this story the
logs were 0.002 GB.

**Settings:** `LOG_FORMAT` (default `ecs`, structured JSON) and `METRICS_INTERVAL` (default `PT1M`).

**Not yet:** database calls are not traced (that needs an extra library whose Spring Boot 4 support is not confirmed);
the front-end does not start traces, so a trace starts in the first service a request reaches.

A query to try in Log Analytics:

```kusto
ContainerAppConsoleLogs_CL
| extend d = parse_json(Log_s)
| where tostring(d.event) == "span" and tostring(d.kind) == "SERVER"
| project TimeGenerated, Service = tostring(d.service.name), Route = tostring(d.uri), Status = tostring(d.status), DurationMs = todouble(d.durationMs), TraceId = tostring(d.traceId)
| top 20 by DurationMs
```

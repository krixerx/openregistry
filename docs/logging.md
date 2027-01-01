# Centralised logs and traces (OpenObserve)

**When to read this:** before adding a log statement you expect to search for; when adding a new
service to the stack; when a service's messages are missing; when changing the field names that
searches and dashboards are built on, or what a trace may hold.

Every service we write logs to stdout, so `docker compose logs -f <service>` keeps working, and
sends the same messages to **OpenObserve** with OpenTelemetry. The Java services send traces too, so
one request can be followed from the backend through the engine and the document service.

**Contents**
1. [Topology](#topology)
2. [The field contract](#the-field-contract)
3. [Traces](#traces)
4. [Access: SSH tunnel only](#access-ssh-tunnel-only)
5. [Per-service wiring](#per-service-wiring)
6. [Adding a log statement](#adding-a-log-statement)
7. [Adding a new service](#adding-a-new-service)
8. [What is not shipped](#what-is-not-shipped)
9. [Retention, memory and the password](#retention-memory-and-the-password)
10. [Troubleshooting](#troubleshooting)

---

## Topology

```
cib7 ──────────────┐
backend ───────────┤ OTLP/HTTP 4318
document-service ──┼──────────────▶ otel-collector ──▶ openobserve ──▶ volume openobserve-data
mcp (logs only) ───┘                (removes what
                                     may be secret)

patchbay, document-renderer ──stdout only──▶ docker compose logs <service>

host 127.0.0.1:9900 ──▶ openobserve:5080   (web UI, loopback only)
```

The **OpenTelemetry Collector** (`deploy/openobserve/collector.yaml`) is the only container that
reaches OpenObserve. Each service shares a network of its own with the Collector, so logging does not
connect the services to each other. `openobserve-init` runs once on every `up` and gives the data
volume to OpenObserve's user, because the image would otherwise run as root.

Logs and traces are each in a stream called `openregistry`.

## The field contract

Searches and dashboards are built on these fields of the log stream:

| Field | Example | Where it comes from |
|---|---|---|
| `service_name` | `cib7`, `backend`, `document-service`, `mcp` | `OTEL_SERVICE_NAME` |
| `severity` | `ERROR`, `WARN`, `INFO` | the level of the log statement |
| `severity_number` | `17` (error), `13` (warning), `9` (info) | OpenTelemetry's scale: higher is worse |
| `user_id` | `bart`, `homer` | Keycloak `preferred_username` of the caller, **only when a user is attributable** |
| `body` | the log message | |
| `trace_id`, `span_id` | | the request the message belongs to; Java services only |
| `exception_type`, `exception_message`, `exception_stacktrace` | | a logged exception; Java services only |
| `instrumentation_library_name` | the Java class | the logger's name |
| `host_name` | container hostname | the sending container; Java services only |
| `tool` | `start_process` | the tool an assistant called; `mcp` only |

`user_id` is absent, not empty, when there is no user behind a request: the backend's
`/api/public/**` token-link endpoints, the engine's calls with `X-Internal-Token` and every call to
the document service. For a service-account token it is the client id, for example
`service-account-openregistry-business`.

`deploy.sh` also writes messages with `service_name` `deploy`, to check that logs arrive.

A search is an SQL condition:

```sql
service_name = 'cib7' AND severity = 'ERROR'
user_id = 'bart'
service_name = 'mcp' AND tool = 'start_process'
service_name = 'backend' AND severity_number >= 13    -- warnings and worse
trace_id = '615ad924bdee3f9407f205f8bf9d7005'         -- everything one request logged
```

## Traces

A trace holds the HTTP calls of one request: the backend's, the engine's and the document service's,
with their routes, statuses and times.

- **What a span may hold is an allowlist** in `collector.yaml` (`transform/privacy`). Without it a
  span holds the whole URL, and so capability tokens, case ids and query values. Add an attribute
  only when it can hold neither personal data nor a secret (`docs/security.md` rule 3).
  `LogStoreTest` checks that every trace passes the list.
- `target` is the integration or registry function a call went to. The Collector takes it from the
  URL before it drops the rest.
- **A trace ends where the engine continues a case asynchronously.** Each later connector call, such
  as `mail-send`, is a trace of its own.
- Patchbay takes the trace id and does not pass it on.
- Database calls are not traced, because the engine's job executor polls all the time. To see them
  while looking for a slow query, set `OTEL_INSTRUMENTATION_JDBC_ENABLED` to `"true"` for one
  service.

## Access: SSH tunnel only

The web UI is published on `127.0.0.1:9900` of the host and nowhere else, no ingress routes it, and
the Collector publishes no port. From your computer:

```bash
ssh -N -L 9900:127.0.0.1:9900 <user>@<host>
```

Then open <http://localhost:9900> and log in with `OPENOBSERVE_USER` and `OPENOBSERVE_PASSWORD`. In
the local stack they are `admin@example.com` and `Openobserve-change-me1`, and no tunnel is needed.

There is one login with full access. Login through Keycloak and roles exist only in OpenObserve's
Enterprise edition.

## Per-service wiring

### cib7, backend and document-service (Java)

The images hold the OpenTelemetry Java agent at `/app/opentelemetry-javaagent.jar`, pinned by
version and checksum in each `Dockerfile`. `JAVA_TOOL_OPTIONS` in the compose file starts it; without
that, as with `mvn spring-boot:run`, a service logs to the console only. The settings are in the
`x-otel` block of `deploy/docker-compose.yml`. The agent needs no code.

`user_id` comes from the SLF4J **MDC**. `MdcUserFilter` (one each in cib7 and backend; the document
service has no users) puts the username there for the duration of the request. It is registered at
servlet order `-99`, one step **after** Spring Security's filter chain at `-100`, so the
`SecurityContext` is populated by the time it runs. The agent sends only the MDC keys named in
`OTEL_INSTRUMENTATION_LOGBACK_APPENDER_EXPERIMENTAL_MDC_ATTRIBUTES_INCLUDED`.

Messages wait in a queue in the service's memory, so a slow or missing Collector does not hold up a
request. What does not fit, or is not sent before the service stops, is lost.

### mcp (Node)

`mcp/src/logging/log.ts` posts each message to the Collector as OTLP/HTTP JSON. It is written by hand
because the sidecar forwards user Bearer tokens, so every package in it sits in the trust path.
`user_id` comes from the per-request `AsyncLocalStorage` that holds the caller's Bearer. Every tool
call logs one line with the tool and the caller, which answers "who asked the assistant to do what,
and did it work". A message is sent once, without a retry.

## Adding a log statement

Use the module's normal logger:

```java
private static final Logger LOG = LoggerFactory.getLogger(Foo.class);
LOG.info("Moved {} documents to process instance {}", count, processInstanceId);
```

```ts
import { log } from './logging/log.js';
log.info('draft saved', { tool: 'save_draft', taskId });
```

Do **not** log request bodies, tokens, or personal data from the forms. The Collector filters traces,
not the text of a log message.

## Adding a new service

1. Send OTLP/HTTP to `http://otel-collector:4318`, with the agent for Java. Set `OTEL_SERVICE_NAME`.
2. Use the field names above. A new name for the same thing breaks existing searches.
3. Give the service its own `logs-<service>` network, add it to the Collector, and add the service to
   `LogStoreTest`.

## What is not shipped

- **document-renderer** (`pdfgenrs`) writes to stdout only, on purpose: an error in its log can hold
  a piece of a person's name. The document service logs the error type with the template and the
  owner.
- **Patchbay** writes one plain stdout line per call. It shares no network with the Collector on
  purpose (`docs/security.md` rule 9). Its console's Calls view keeps the last 100 payloads per
  integration in memory when the call log is on (locally; off on the VM).
- **Infrastructure containers** (Keycloak, Postgres, Mailpit, RustFS, Traefik and the rest) log to
  stdout only.
- **The frontend and mobile containers** are nginx serving static files. Browser-side errors never
  reach the server.
- **Engine incidents are not log lines.** A failed connector, DMN or FreeMarker template is an
  incident on the back office's Incidents page, where it is retried. OpenObserve has the log line.

## Retention, memory and the password

- **Retention:** `OPENOBSERVE_RETENTION_DAYS`, 30 by default, at least 3.
- **Memory:** OpenObserve sizes its caches from its limit, `OPENOBSERVE_MEMORY`, 1 GB by default.
  With 768 MB it refuses to start on its default settings.
- **Password:** OpenObserve reads `OPENOBSERVE_USER` and `OPENOBSERVE_PASSWORD` only while its volume
  is empty. To change the password later, change it in the web UI, set the same one in `.env` and run
  `docker compose up -d`. When the two differ, the Collector is refused and the logs are lost;
  `deploy.sh` checks after every deploy that new data arrives.

## Troubleshooting

**The UI does not load.** Check the tunnel first, then `docker compose logs openobserve`.
`invalid memory budget` means that `OPENOBSERVE_MEMORY` is too small. It also refuses to start with a
password that is too simple (`deploy/.env.example` has the rule).

**No messages from anything.** `docker compose logs otel-collector`. `401` means that the password in
`.env` is not the one in OpenObserve. Check the time range in the UI too.

**One service is missing.** The service's own console output shows a failed export
(`Failed to export`, or `[log] send failed` in `mcp`). For a Java service, its first lines must name
`opentelemetry-javaagent`.

**Messages arrive without `user_id`.** Expected for the cases under
[the field contract](#the-field-contract). Otherwise check that the call carried a Bearer at all.

**A change to `collector.yaml` has no effect.** Compose does not notice it. Run
`docker compose up -d --force-recreate otel-collector`, as `deploy.sh` does.

**Start over.** `docker compose down -v` wipes the logs with every other volume of the stack.

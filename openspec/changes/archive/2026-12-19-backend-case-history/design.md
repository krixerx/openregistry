# Design

## Context

See proposal.md for the motivation. The current state that shapes the approach:

- The engine runs at history level full (the Spring Boot starter's default). `application.yaml` sets no history cleanup window, so automatic cleanup does not run. Every BPMN and DMN declares `P30D`, a default that comes from the `service-builder` skill and the service specs.
- Engine history is read in these places: `frontend/src/api/camundaClient.ts` (own case list and count in `App.tsx`, the civil-servant worklist `listWorklist`, case page, timeline, variable history), `mobile/lib/api.dart` (`/history/process-instance`), `mcp/src/server.ts` (profile tool: `/history/process-instance` and `/history/variable-instance`), and the backend's `EngineClient`. `EngineClient` serves `CaseAccessService` (starter and existence), `LastFormController` (last completed task), `StatisticsService` (instances, activities, open incidents), `DraftCaseController` (draft list by unfinished instances and finished task count; delete runtime and history) and `DocumentsController` (`completedTaskAssignees`, who may stage uploads). The SPA's incidents already come from the runtime `/incident`.
- The engine may call only Patchbay and the backend's `/api/internal/`, with `X-Internal-Token` from `app.backend.internal-token`. Today only Connect calls through `OutboundCredentialsInterceptor` add that token.
- The engine already loads every service's `variable-policy.json` (`VariablePolicyRegistry`), which lists, per start and per form, the variables a client may write.
- Wait states are BPMN receive tasks (co-owner signature, send to process, payment).
- The backend has a `case_cards` table (`CaseIndexController`). Nothing in `cib7` posts to it any more.
- No data has to survive: schema changes go into each module's V1 baseline, and existing volumes are recreated.
- `ProcessEngineConfigurationImpl` in CIB seven 3.0.0 has `setCustomHistoryEventHandlers`, `setHistoryCleanupBatchWindowStartTime`/`EndTime`, `setHistoryCleanupStrategy` and `setHistoryRemovalTimeStrategy` (checked with `javap` on the 3.0.0 jar).

## Goals / Non-Goals

**Goals:**

- A complete backend record of every case that does not depend on engine history once delivered.
- No case event lost or applied twice, whatever fails: the engine, the backend or the network.
- One generic mechanism for every service. A new service needs no code and no BPMN change to get history.

**Non-Goals:**

- No full audit trail. Variable values over time, service task runs and decision evaluations are not kept outside the engine. Cockpit shows them while the engine still has them.
- No change to how running tasks are listed or completed (worklist, task forms, claim). These use the engine's runtime API, which is not affected.
- No retention policy for the backend record yet (see Open Questions).
- No message broker.

## Decisions

### 1. Transport: a transactional outbox in the engine database, no broker

The engine writes each event to an `or_case_event_outbox` table in its own database, in the same transaction as the change. A dispatcher in the engine posts batches to `POST /api/internal/case-history/events` on the backend and deletes the rows the backend confirmed.

Alternatives considered:

- **A broker (RabbitMQ, Kafka).** It would still need an outbox in the engine, because publishing to a broker cannot join the engine's database transaction, so a crash between commit and publish loses the event. It adds a container to run, secure, monitor and back up, and the module rules let the engine call only Patchbay and the backend. It brings no benefit at one consumer. The outbox does not rule it out: if a second consumer appears, the dispatcher can publish to a broker instead of the backend.
- **A synchronous HTTP call from a listener.** A failing backend would either fail the user's task completion or lose the event.
- **The backend polling engine history.** It races with cleanup, and it needs exactly the history reads this change removes.

### 2. Capture: a custom history event handler, not BPMN listeners

A process engine plugin (`casehistory` package in `cib7`) adds a `HistoryEventHandler` through `setCustomHistoryEventHandlers`. The engine composes it with the default database handler, and it sees every history event the engine produces, on every path. That includes `deleteProcessInstance` with `skipCustomListeners=true` (the draft delete) and Cockpit changes, which BPMN-attached listeners do not see. Only the history events the engine produces at level full are available, so a later drop of the history level must keep the levels that produce these events (which ones is checked in task 2.1). It maps:

| Engine history event | Case event |
|---|---|
| process instance start | `case-started` (service key from the definition key, definition id, starter, business key) |
| process instance end | `case-ended` (status `completed` with the end activity, or `cancelled` with the delete reason) |
| task instance create, update (assignee), complete, delete | `step-opened`, `step-assigned`, `step-completed`, `step-cancelled` with task key, name, form ref, candidate group |
| activity instance start and end of a `receiveTask` | `step-opened` and `step-completed` or `step-cancelled` with kind `wait` |
| variable update (create, update) of an allowed variable | `data-changed` with name and serialized value |

Events of a called sub-process carry the top-level case id (`rootProcessInstanceId`) and use its sequence, so the backend folds them into one record as statistics does today; only the root's own end produces `case-ended`. There is no separate `case-deleted` event: a delete ends the instance as cancelled, and the backend's own draft delete writes its tombstone directly. Every other event is ignored. The handler only writes outbox rows, so its cost is one insert per event.

It does not read variables from the execution. Data comes from variable update events, so the handler never runs a nested engine command.

### 3. Writing the outbox inside the engine's transaction

The handler inserts with a `JdbcTemplate` on the engine's `DataSource`. The starter runs the engine with Spring's transaction manager, so the insert joins the engine's transaction and commits or rolls back with it. A test proves it: a task completion that throws after the event leaves no outbox row.

The sequence number per case comes from a counter column on a per-case row in the same table family (`or_case_event_seq`), incremented in the same transaction. The `UPDATE` on that counter row locks it until commit, so two transactions on one case (parallel branches) take numbers one after the other, and a rolled-back transaction takes its increment with it. Sequence numbers therefore have no gaps. The counter row is deleted in the transaction that writes the root's `case-ended`, so the table holds one row per running case only.

The table is created by the engine's Flyway baseline under `db/migration/engine`, next to the `ACT_*` tables, and is not an `ACT_HI_*` table, so history cleanup never touches it.

### 4. Dispatcher

A scheduled task in the engine (one thread, every second, plus a nudge after commit so the usual delay stays under a second) reads the oldest pending rows, at most 100. It groups them per case, posts them in sequence order, and deletes what the backend acknowledged. On an error it stops that case for this round and backs off exponentially up to one minute. Other cases keep flowing. A 409 asking for a sequence the outbox no longer holds means the backend lost data it had acknowledged (restored from backup); the dispatcher parks that case, logs an error naming it, and keeps delivering the others.

With more than one engine node, rows are claimed with `SELECT ... FOR UPDATE SKIP LOCKED` on Postgres, so two nodes never send the same case at once. H2 in tests runs one node.

The dispatcher uses its own `RestClient` that adds `X-Internal-Token` the same way `OutboundCredentialsInterceptor` does. The token is attached only for the backend's `/api/internal/` URL, and that rule is reused, not copied.

### 5. Allowed data

The handler lets a variable through only when its name is in the case's service `variable-policy.json` (start or any form), or in a fixed list of system facts the views need: `decision`, `sendBackReason`, `caseNumber`, `paymentReceived`. These names are checked against the current specs during implementation. Everything else is dropped before the outbox, so tokens, capability links and consent data never leave the engine's runtime tables. `caseLanguage` is also on the fixed list; the backend copies it into its own column. Values travel as JSON. Values the engine stores as `byte[]` JSON (B11) are decoded to JSON. File and object variables carry only their document reference.

### 6. Backend model

```
case_history                          case_history_step
  process_instance_id  PK               id                 PK (uuid)
  case_number                           process_instance_id FK -> case_history
  service_key                           position           (order within case)
  process_definition_id                 task_id            (engine task or activity instance id, unique)
  started_by                            kind               user | wait
  case_language                         task_key
  status   running|completed|           name
           cancelled|deleted            form_ref
  outcome  (end activity id)            status   open|completed|cancelled
  started_at, ended_at                  assignee, candidate_group
  data      jsonb (final case data)     created_at, assigned_at, ended_at
  last_seq  (last applied sequence)     outcome            (value of `decision` at completion)
  updated_at
```

Steps are keyed by the engine's task or activity instance id, so the same task's events update one row, and a repeated task creates a new row. A step's outcome is the value of `decision` written in the same engine command that completed the task. The handler keeps the last `decision` value seen in the current command context and puts it on the `step-completed` event, so the event stays self-contained. This is the convention `ProcessTimeline` uses today, and it is generic across both services. The step's form ref and the case's definition id let `LastFormController` find the form of the last completed user step in the deployment, and deployments are not removed by history cleanup.

`data` is `jsonb` on Postgres. H2 tests use H2's `json` type through the same migration, with a type mapping that works on both (checked in the first backend task). Indexes: `(started_by, started_at desc)` for "my cases", and `(service_key, started_at)` for statistics.

Ingest applies a batch for one case in one transaction. It locks the `case_history` row (`SELECT ... FOR UPDATE`, or inserts it on `case-started`). An event with `seq <= last_seq` is a duplicate: it is answered as accepted and skipped. An event with `seq > last_seq + 1` is refused with 409 and the expected sequence. Otherwise it is applied, and `last_seq` advances. This avoids check-then-act (B8). A deleted record keeps a tombstone row with status `deleted` and no data or steps, so late events for that case are dropped and never recreate it.

`case_cards` is dropped with `CaseIndexController` and `CaseCard*`. Nothing writes to it any more, so the MCP case search tool (`/api/cases/search`) finds nothing today. `CaseSearchController` keeps its path and filters but searches `case_history` instead: service, status, and a keyword matched against the case number and the text of `data`, scoped to cases the caller may access, in the query (B7).

### 7. Read API

- `GET /api/cases?page&size`: the caller's own cases (the starter is part of the query, B7).
- `GET /api/cases/count`: the size of that list, for the nav badge.
- `GET /api/review/cases?page&size&service&status`: every case, for the civil-servant worklist, `civil-servant` or `openregistry-admin` role only (403 otherwise). Applicant name, open step and send-back reason come from the record; the open task's id for claiming still comes from the engine runtime, as today.
- `GET /api/cases/drafts` and the draft delete check: a draft is a running record with no completed user step.
- `GET /api/cases/{id}/history`: one record with steps and data, through `CaseAccessService`, 404 for unknown or forbidden ids (B3).
- `GET /api/cases/{id}/last-form`: unchanged path, now resolved from the record.
- `CaseAccessService` reads `case_history`. For an id it does not hold, it asks the engine's runtime: the instance must be running (`/process-instance/{id}`) and, for an applicant, its `initiator` variable (set by `camunda:initiator` on every start event) must name the caller. It never reads history, so a case started a moment ago works. The assignees of completed user steps replace `completedTaskAssignees` for staged uploads.
- MCP gets the same data with the caller's Bearer through the backend (`/api/cases`, `/api/cases/{id}/history`), so it stays attributable.

### 8. Statistics

`StatisticsService` queries `case_history` and `case_history_step` for the period. `StatisticsAggregator` keeps its rules but takes these rows instead of engine JSON. "Back office" stays a user step not assigned to the case's starter. Open incidents come from the runtime `/incident` instead of `/history/incident?open=true`, and are named from the BPMN when the task is not a human step. Task times are `created_at` to `ended_at`, as today. "Rejected" stays an outcome (end activity id) containing `reject`, and "returned" stays an applicant user task run more than once. One behaviour changes: the task filter offers human steps only, because service task runs are no longer recorded.

### 9. Retention in the engine

- `service-builder` default and templates: `P1D`. The service specs' TTL lines are changed and the services regenerated. A pack check pins `P1D`.
- `application.yaml`, `camunda.bpm.generic-properties.properties`: `history-cleanup-strategy: removalTimeBased`, `history-removal-time-strategy: end`, `history-cleanup-batch-window-start-time: "00:00"`, `history-cleanup-batch-window-end-time: "23:59"`. The exact property keys and their accepted values are checked against the 3.0.0 jar before writing them.
- The history level stays `full` for now, so Cockpit stays useful for running and recent cases. With a one-day TTL, the volume is bounded by running cases plus one day of ended ones.

### 10. Order of work

Readers move first, the TTL changes last. Until the last group, the engine still has 30 days of history, and nothing breaks between commits.

## Risks / Trade-offs

- [The handler slows every engine command] → It only maps an event and inserts a row when the event is relevant. Mapping drops most events (activities other than receive tasks, disallowed variables) before any I/O.
- [The outbox grows while the backend is down] → Rows are small, and a gauge and a warning log show the pending count and the oldest age. The engine keeps running. History cleanup does not depend on the outbox, because events are self-contained.
- [A reader is missed and breaks a day after the TTL change] → A test runs the reader views against an engine whose history tables were emptied (spec "The engine's history is wiped"), and a check fails the build on `/history/` in frontend, mobile, mcp and backend sources.
- [Timeline detail is lost (the "Full history" list)] → This is intended (proposal: BREAKING). Cockpit covers engine detail for running and recent cases.
- [The decision-as-outcome convention does not fit a future service] → It is recorded in the `case-history` spec and the `service-spec` skill. A service with another outcome variable will need an explicit outcome field in its spec, added when it appears.
- [Data that is not in the variable policy is missing from the final data] → The allowlist is deliberate (security rule 2: system variables stay server-side). A view that needs another system fact adds it to the fixed list with a test.
- [jsonb vs H2 json differences] → Checked in the first backend task. If they cannot share one mapping, store the data as `text` holding JSON.

## Migration Plan

1. Land everything except the TTL and cleanup group. The engine fills `case_history` for new cases, and readers use it.
2. Recreate volumes (`docker compose down -v`), because both baselines change and there is no backfill. On the VM, the same applies at the next deploy (deployments are not part of this change).
3. Land the TTL and cleanup group.

Rollback: revert the commits and recreate volumes. Engine history for cases that ended before the rollback is gone after one day, and is not restored.

## Open Questions

- How long should the backend keep a case history record? The default is indefinitely, until a retention rule is specified. Adding one later is a scheduled delete and does not change this design.
- Should the engine later drop to history level `activity` or `audit` to save more? This waits until Cockpit use on recent cases is clear. With a one-day TTL, the gain is small.

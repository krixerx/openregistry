# Proposal

## Why

Every case keeps its full step-by-step history in the CIB seven `ACT_HI_*` tables for 30 days (`historyTimeToLive="P30D"` on every BPMN and DMN), and no history cleanup window is configured in `application.yaml`, so automatic cleanup does not run and the history is not removed at all. With many cases these tables become the largest part of the engine database and slow the engine down. At the same time, the SPA, the mobile app, the MCP sidecar and the backend all read that history to show a case, list a user's cases, check case ownership and compute statistics. The engine cannot shed its history until those readers have another source.

## What Changes

- The backend gets its own **case history**: one service-agnostic summary per case with the service, who started it, start and end times, the final status and outcome, the human steps the case passed through (task name, status, assignee, dates, outcome), and the final case data as one JSON document. It records human tasks and the wait states a person acts on (payment), not every engine activity.
- The engine **reports every case and human-task change to the backend**: case started, task created, assigned, completed or cancelled, allowed case data changed, case ended or deleted. Events are written to an outbox table in the engine's own transaction and delivered to a new internal backend endpoint, in order per case, at least once, with an idempotent ingest. No message broker is added (see design.md for why).
- Every reader moves from engine history to the backend:
  - the SPA's case list and count, the civil-servant worklist, the case history page and timeline, My files, and the last-form view;
  - the mobile app's list of the applicant's cases;
  - the MCP tool that builds the user's profile from earlier cases;
  - `CaseAccessService` (who may see a case's documents, payment link, last form), staged-upload ownership and the draft list;
  - the statistics endpoint.
- The engine keeps history only briefly: **every service's BPMN and DMN TTL becomes `P1D`** (in the `service-builder` defaults and the service specs, then regenerated), and history cleanup is switched on with an explicit schedule and the removal-time strategy, so an ended case leaves the engine one day after it ends.
- **BREAKING (behaviour):** the case timeline no longer has the "Full history" disclosure that listed every engine activity (service tasks, emails, PDF generation). It shows human steps and wait states only. Cockpit remains the tool for engine-level detail while a case is running or less than a day old.
- **BREAKING (data):** the backend schema changes in the V1 baseline; existing volumes need `docker compose down -v`. No existing engine history is migrated.

## Capabilities

### New Capabilities

- `case-history`: the backend's summarized record of every case (model, what it holds and does not hold, how it is read, who may read it) and the views that show it.
- `case-history-delivery`: how case and human-task changes travel from the engine to the backend: what is captured, the transactional outbox, ordering, retries and idempotency.
- `engine-history-retention`: how long the engine keeps history, how cleanup runs, and the rule that no reader depends on engine history for an ended case.

### Modified Capabilities

None. The existing specs (`case-language`, `pack-languages`, `realm-configuration`, `ui-language`, `user-accounts`) do not change.

## Impact

- **cib7/**: a new process engine plugin with a custom history event handler and an outbox dispatcher; an outbox table in the engine's Flyway baseline; history cleanup settings in `application.yaml`; regenerated BPMN and DMN with `P1D`.
- **backend/**: new `casehistory` package (entities, ingest at `/api/internal/case-history/events`, read API under `/api/cases`), tables in `V1__baseline.sql`; `CaseAccessService`, `DocumentsController`, `LastFormController`, `StatisticsService`/`StatisticsAggregator`, `DraftCaseController` and `CaseSearchController` move off engine history, and `case_cards` with `CaseIndexController` is removed; a reviewers' case list is added; `SecurityConfig` covers the new paths.
- **frontend/**: `ProcessHistoryView`, `ProcessTimeline`, `MyProcessesPage`, `MyFilesPage`, the worklist (`listWorklist`, `TasksPage`), the case count in `App.tsx` and `caseFormApi` read the backend; the history functions in `camundaClient.ts` that serve them go away.
- **mobile/**: `api.dart` lists cases from the backend.
- **mcp/**: the profile tool reads the backend instead of `/engine-rest/history/*`.
- **Service files**: `service-builder` skill defaults and templates, the service specs' TTL lines, `PackConformanceTest` if it pins the TTL.
- **Docs**: `architecture.md`, `cib7.md`, `frontend.md`, `mcp.md`, `statistics.md`, `security.md` (new internal and JWT paths).
- **Dependencies**: none new. No broker, no new container.

# Tasks

## 1. Backend case history store and ingest

- [x] 1.1 Add `case_history` and `case_history_step` (design 6) to `backend/src/main/resources/db/migration/V1__baseline.sql` with their indexes. Settle the `jsonb`/H2 `json` mapping, or fall back to `text`. Verify `mvn -B -f backend/pom.xml verify` passes with Hibernate validating the schema.
- [x] 1.2 Add the `casehistory` package: entities, repositories and an event apply service that locks the case row, skips duplicates (`seq <= last_seq`), refuses gaps with 409 and the expected sequence, and keeps deleted cases as tombstones. Verify with unit tests for every event kind, duplicates, gaps, a repeated task giving two steps, and a late event after delete.
- [x] 1.3 Add `POST /api/internal/case-history/events` (one case per batch, all applied in one transaction, error status on any failure) and cover it in `SecurityConfig`'s internal chain. Verify with tests: valid token accepted; missing or wrong token 401 with nothing stored; a database failure answers 5xx.
- [x] 1.4 Document the ingest endpoint and the case history model in `docs/security.md` (internal path list) and `docs/architecture.md` (engine-to-backend flow). Verify the nginx and Traefik configs do not route `/api/internal/` (D-rules), and record the check in the doc.

## 2. Engine capture into the outbox

- [x] 2.1 Check in the CIB seven 3.0.0 sources which history events (process start and end, task create, update, complete and delete, receive task activity start and end, variable create and update) arrive at the current level `full`, and whether a delete with `skipCustomListeners=true` still emits the process end and task delete events. Record the answer in `docs/cib7.md`. Verify with a throwaway engine test that logs the events of a start, complete and delete.
- [ ] 2.2 Add the outbox and per-case sequence tables to the engine's Flyway baseline under `db/migration/engine`. Verify `mvn -B -f cib7/pom.xml verify` starts the engine on H2, and `docker compose up` starts it on Postgres.
- [x] 2.3 Add the `casehistory` engine plugin and its history event handler (design 2, 3, 5): the event mapping, sub-process events under the root case, the variable allowlist from `VariablePolicyRegistry` plus the fixed system list, the per-command `decision` capture for step outcomes, and inserts on the engine's `DataSource`. Verify with engine tests: a vehicle registration run yields the expected events in sequence; a disallowed variable produces no row; a task completion that throws after the event leaves no row; a delete with skipped listeners yields `case-ended` cancelled and `step-cancelled`; a Cockpit-style `setAssignee` yields `step-assigned`; the counter row is gone after the root's `case-ended`.
- [x] 2.4 Check the fixed system-fact list (`decision`, `sendBackReason`, `caseNumber`, `paymentReceived`, `caseLanguage`) against both services' specs and variables. Correct the list where a name differs. Verify with a test that asserts every listed name occurs in at least one service, and that no capability link, token or consent variable of either service passes the filter.
- [x] 2.5 Add a short section on case events (what is captured, the allowlist) to `docs/cib7.md`, and a line in `process-artifacts` that a step's outcome is the `decision` variable. Verify the doc names match the code.

## 3. Delivery from engine to backend

- [x] 3.1 Add the dispatcher (design 4): a scheduled task, a nudge after commit, per-case ordering, deletion on acknowledgement, exponential back-off to one minute, `SKIP LOCKED` claiming on Postgres, and a pending-count and oldest-age log line. Verify with tests against a stub backend: events arrive in order; a 5xx keeps rows and retries; a 409 resends from the expected sequence; a 409 for a sequence no longer held parks only that case and logs an error; another case is not blocked by a failing one.
- [x] 3.2 Give the dispatcher a `RestClient` that adds `X-Internal-Token` only for the backend's `/api/internal/` URL, reusing `OutboundCredentialsInterceptor`'s rule. Verify with a test that the token is sent to the backend's internal path and to no other URL.
- [ ] 3.3 Run the stack end to end. Verify with `docker compose up --build`: start, submit and review a vehicle registration as `bart` and `homer`; confirm the backend's `case_history` row and steps; stop the backend during a step, restart it, and confirm the events arrive in order.

## 4. Backend readers move to the case history

- [x] 4.1 Add `GET /api/cases` (own cases, starter in the query, paged), `GET /api/cases/count` and `GET /api/cases/{id}/history` (404 for unknown or forbidden). Verify with authorization tests (B13): applicant own case, another applicant's case, civil servant, no token, unknown id identical to forbidden.
- [x] 4.2 Add `GET /api/review/cases` (every case, paged, service and status filters, applicant name, open step, send-back reason) for `civil-servant` and `openregistry-admin`. Verify with tests: civil servant sees cases of several applicants including ended ones; applicant gets 403; no token 401.
- [x] 4.3 Switch `CaseAccessService` to `case_history`, falling back for an id the backend does not hold to the engine runtime (running instance plus its `initiator` variable). Replace `completedTaskAssignees` in `DocumentsController` with the record's completed user step assignees. Verify with tests: access to an ended case with no engine history; a just-started case found through the runtime fallback; refusal for another user's case, also in the fallback; a reviewer who completed a step may stage an upload.
- [x] 4.4 Resolve `LastFormController` from the last completed user step (form ref and definition) instead of engine history. Verify with a test on a case whose engine history is gone.
- [x] 4.5 Move `DraftCaseController` onto the record: the draft list and the delete check use "running, no completed user step"; the delete tombstones the record next to the engine runtime delete and drops the engine history delete. Verify with tests: drafts listed, a submitted case refused as a draft, a draft delete followed by a late `case-ended` leaves nothing visible.
- [x] 4.6 Move `CaseSearchController` onto `case_history` (design 6), and drop `case_cards`, `CaseIndexController` and `CaseCard*`. Verify the existing search tests pass against the new store, plus a test that the caller's scope is in the query.
- [x] 4.7 Remove every `/history/` call from `EngineClient`, and add a backend test that fails when a main source file contains `/history/`. Verify `mvn -B -f backend/pom.xml verify` passes.
- [x] 4.8 Update `docs/security.md` (the new JWT paths and their ownership rule) and `docs/architecture.md`. Verify the path lists match `SecurityConfig`.

## 5. Statistics from the case history

- [x] 5.1 Rewrite `StatisticsService` to read `case_history` and `case_history_step` for the period, and adapt `StatisticsAggregator`'s input. Take open incidents from the runtime `/incident`. Fold sub-process steps into the root case as today. Verify with the existing statistics tests ported to case history fixtures, plus tests that cases ended more than a day ago are counted and that the task filter offers human steps only.
- [x] 5.2 Update `docs/statistics.md` ("How it is built", the limits that mention history being wiped, the task filter now listing human steps only). Verify the diagram and the counting rules match the code.

## 6. Frontend reads the backend

- [x] 6.1 Add a backend case history client in `frontend/src/api/` and switch `MyProcessesPage`, `MyFilesPage`, `ProcessHistoryView` and the case count in `App.tsx` to it. Remove the `camundaClient.ts` history functions they no longer need. Verify with `npm run typecheck` and the page tests updated to mock `/api/cases`.
- [x] 6.2 Rebuild `ProcessTimeline` on the case history steps: completed steps with assignee, dates and outcome chip; the open step, with the pay call to action when it is the payment wait; upcoming steps still from the BPMN. Remove the "Full history" disclosure and its texts in `en`, `ar` and `es`. Verify with component tests for a sent-back case, an approved case, a payment wait and a cancelled case.
- [x] 6.3 Rebuild `listWorklist` (`TasksPage`, `worklistCase.ts`) on `GET /api/review/cases`, taking only the open task id for claiming from the engine runtime and the incidents from the runtime `/incident`. Verify with the worklist tests updated to mock the backend, including an ended case and a case waiting at a receive task.
- [x] 6.4 Add a test that fails when a file under `frontend/src` (outside tests) contains `/history/`. Verify the full frontend gate: `npm run format:check && npm run lint && npm run typecheck && npm test -- --run && npm run build`.
- [x] 6.5 Update `docs/frontend.md` (the data source of the case pages and timeline). Verify that no page in the doc still names an engine history endpoint.

## 7. Mobile and MCP read the backend

- [ ] 7.1 Switch `mobile/lib/api.dart`'s case list to `GET /api/cases`. Verify with `flutter test` and a manual login on `/mobile` that lists `bart`'s cases.
- [x] 7.2 Switch the MCP profile tool in `mcp/src/server.ts` to the backend: own cases, then each case's `data`, keeping the scalar, length and count limits. Verify with the MCP gate (`npm run format:check && npm run lint && npm run typecheck && npm test -- --run`) and a test where the engine has no history.
- [x] 7.3 Update `docs/mcp.md` and regenerate `mcp-training.md` if it names the history source. Verify `mcp/src` has no `/engine-rest/history/` call.

## 8. Engine history retention

- [ ] 8.1 Change the `service-builder` skill's TTL default, template and rule table to `P1D`, and the TTL lines in the service specs and the spec template. Regenerate both services with `/service-builder`. Verify every BPMN and DMN under `cib7/src/main/resources/processes` says `P1D`.
- [ ] 8.2 Add a pack check that fails a BPMN process or DMN decision with a TTL other than `P1D`. Verify `mvn -f cib7/pom.xml test -Dgroups=pack` passes, and fails on a fixture with `P30D`.
- [ ] 8.3 Confirm the cleanup property keys and values against the 3.0.0 jar, then set the cleanup strategy, the removal-time strategy and an all-day batch window in `application.yaml`. Verify with an engine test that a case ended more than its TTL ago is removed by a history cleanup run, and that a running case's history is kept.
- [ ] 8.4 Update `docs/cib7.md` (retention, cleanup schedule, Cockpit only sees running and recent cases). Verify the values in the doc match `application.yaml`.

## 9. Integration checks

- [ ] 9.1 With the stack running and cases in every state, delete every row from the engine's `ACT_HI_*` tables. Check the SPA case list, case page, timeline, last form, My files, document download, mobile list, MCP profile and statistics as `bart` and `homer`. Verify each gives the same answer as before the delete.
- [ ] 9.2 Run the full quality gates for cib7, backend, frontend and mcp from the repo root, and the Playwright journeys if they touch case pages. Verify all pass, and recreate local volumes (`docker compose down -v`) first.

## Workflow follow-up

- Review the change with `reviewer` or `/review` before committing.
- Archive the change with `openspec-archive-change` once every task is done.

# Handoffs

## Case event contract (engine to backend)

- From: orchestrator
- To: programmer-backend (group 1), programmer-backend (groups 2 and 3)
- Status: done
- Task: 1.2, 1.3, 2.3, 3.1

Both sides build against this shape. Change it only by editing this entry first.

`POST {backendBaseUrl}/api/internal/case-history/events`, header `X-Internal-Token`, body is one case's batch, events in ascending `seq`:

```json
{
  "processInstanceId": "<root process instance id>",
  "events": [
    {
      "eventId": "<uuid>",
      "seq": 1,
      "occurredAt": "2026-12-05T10:15:30.123Z",
      "type": "case-started",
      "serviceKey": "vehicleRegistration",
      "processDefinitionId": "vehicleRegistration:3:abc",
      "startedBy": "bart",
      "businessKey": null
    },
    { "eventId": "...", "seq": 2, "occurredAt": "...", "type": "data-changed", "name": "caseNumber", "value": "VR-2026-000123" },
    {
      "eventId": "...", "seq": 3, "occurredAt": "...", "type": "step-opened",
      "stepId": "<task id, or activity instance id for a receive task>",
      "kind": "user",
      "taskKey": "Task_SubmitDetails",
      "name": "Submit owner & vehicle details",
      "formRef": "owner-vehicle",
      "candidateGroup": null,
      "assignee": "bart"
    },
    { "eventId": "...", "seq": 4, "occurredAt": "...", "type": "step-assigned", "stepId": "...", "assignee": "homer" },
    { "eventId": "...", "seq": 5, "occurredAt": "...", "type": "step-completed", "stepId": "...", "assignee": "homer", "outcome": "sendback" },
    { "eventId": "...", "seq": 6, "occurredAt": "...", "type": "step-cancelled", "stepId": "..." },
    { "eventId": "...", "seq": 7, "occurredAt": "...", "type": "case-ended", "status": "completed", "endActivityId": "EndEvent_Registered", "reason": null }
  ]
}
```

- `serviceKey` is the process definition key (what statistics and the SPA filter on today).
- `kind` is `user` (user task) or `wait` (receive task). `formRef` and `candidateGroup` are null for `wait`. `candidateGroup` is the first candidate group, without a leading slash.
- `outcome` on `step-completed` is the last `decision` value written in the same engine command, or null.
- `data-changed.value` is any JSON value: string, number, boolean, null, object or array. Engine JSON and `byte[]` JSON variables arrive decoded as JSON. File variables arrive as their document reference only.
- `case-ended.status` is `completed` (reached an end event; `endActivityId` set) or `cancelled` (`reason` is the delete reason, `endActivityId` null).
- Allowed `data-changed` names: the service's `variable-policy.json` start and form names, plus `decision`, `sendBackReason`, `caseNumber`, `paymentReceived`, `caseLanguage` (corrected by task 2.4: no service has `paymentStatus`; the backend's signed payment callback sets `paymentReceived` (boolean)).
- `step-assigned.assignee` is `null` when a task is unclaimed (`setAssignee(null)`); the backend clears the step's assignee.
- A `step-completed` for a `wait` step carries `assignee: null`; `step-cancelled` carries only `stepId`.

Answers:

- `200 {"accepted": <events applied>, "lastSeq": <n>}`: applied, or all duplicates (`seq <= lastSeq` are skipped).
- `409 {"code": "sequence_gap", "message": "...", "expectedSeq": <lastSeq + 1>}`: the first new event's `seq` is not `lastSeq + 1`. Nothing from the batch is applied.
- `400 {"code": "bad_request", ...}`: malformed batch (missing `processInstanceId`, an unknown `type`, events not ascending).
- `401`: missing or wrong token (the internal security chain).
- `5xx`: storage failure. The engine retries.
- A batch for a case the backend tombstoned (deleted draft) answers 200 and applies nothing.
- The first event the backend sees for a case may be anything other than `case-started` only if `seq` is 1. In practice `case-started` is always seq 1.

Done: delivered and in use by both sides (groups 1 to 3); the engine sends and the backend applies every event type, covered by `CaseHistoryEventHandlerTest`, `CaseHistoryIngestTest` and `CaseHistoryIngestControllerTest`.

## Case history read API (backend to SPA, mobile, MCP)

- From: orchestrator
- To: programmer-backend (group 4), programmer-frontend (group 6), programmer (group 7)
- Status: done
- Task: 4.1, 4.2, 4.5, 6.1, 6.3, 7.1, 7.2

All JWT. Times are ISO-8601 UTC strings. `null` where absent.

```ts
interface CaseStep {
  stepId: string;
  position: number;            // 0-based order within the case
  kind: 'user' | 'wait';
  taskKey: string;
  name: string;
  formRef: string | null;
  status: 'open' | 'completed' | 'cancelled';
  assignee: string | null;
  candidateGroup: string | null;
  createdAt: string;
  assignedAt: string | null;
  endedAt: string | null;
  outcome: string | null;      // 'approve' | 'sendback' | ... from `decision`
}

interface CaseSummary {
  processInstanceId: string;
  caseNumber: string | null;
  serviceKey: string;          // process definition key
  processDefinitionId: string;
  startedBy: string;
  status: 'running' | 'completed' | 'cancelled';
  outcome: string | null;      // end activity id when completed
  startedAt: string;
  endedAt: string | null;
  openStep: CaseStep | null;   // first open step, if any
  sendBackReason: string | null;
  applicantName: string | null; // `firstName` + ' ' + `lastName` from data, trimmed; null when both empty
}

interface CaseHistory extends CaseSummary {
  caseLanguage: string | null;
  data: Record<string, unknown>;
  steps: CaseStep[];           // ordered by position
}

interface CasePage { items: CaseSummary[]; total: number; page: number; size: number }
```

- `GET /api/cases?page=0&size=20` → `CasePage`, own cases, newest `startedAt` first. `size` max 200.
- `GET /api/cases/count` → `{"count": n}`.
- `GET /api/review/cases?page&size&service&status` → `CasePage`, every case; `civil-servant` or `openregistry-admin` only, else 403. `service` is a `serviceKey`; `status` one of the three.
- `GET /api/cases/drafts` → unchanged shape `{"processInstanceIds": [...]}`.
- `DELETE /api/cases/{id}` → unchanged (draft delete).
- `GET /api/cases/{id}/history` → `CaseHistory`, or `404 {"code":"not_found","message":"No such case."}`.
- `GET /api/cases/{id}/last-form` → unchanged.
- `GET /api/cases/search` → unchanged request and response shape.

Backend side built and tested (tasks 4.1, 4.2, 4.5, programmer-backend): every path above answers this shape. Where the entry is silent: `size` is clamped to 1..200 and a negative `page` to 0, and the answered `size` is the clamped one; `GET /api/review/cases` and `/api/cases/search` answer `400 bad_request` for a `status` other than the three; `sendBackReason` is set only while the case is running and its open step is a user step assigned to the starter; `openStep` is the lowest-position open step; `/api/cases/search` keeps its shape, but `service` is now the process definition key and `status` the case status.

Done: the SPA (group 6), mobile (task 7.1) and MCP (task 7.2) read it; with every `ACT_HI_*` row deleted on a running stack, 109 reader answers were unchanged (task 9.1).

## mcp-training.md sends agents to engine history for autoDecision

- From: programmer
- To: process-modeller
- Status: done
- Task: 7.3 in tasks.md

Both generated `docs/business/services/{business-registration,vehicle-registration}/build/mcp-training.md` (lines 114 and 95) tell the agent to "check history for the final `autoDecision` and `decision` variables". No MCP tool reads engine history any more: `get_my_profile` and `query_user_history` read a case's `data` from `GET /api/cases/{id}/history`, which holds only the variable-policy names plus `decision`, `sendBackReason`, `caseNumber`, `paymentReceived`, `caseLanguage`. `autoDecision` is not on that list, so `query_user_history('autoDecision')` finds nothing. Change the service-builder template (or the specs) so the training text names `query_user_history('decision')` / `list_my_processes` state instead, or have task 2.4 add `autoDecision` to the fixed list, and regenerate. Not hand-edited here.

Done: service-builder § 11.2 now has the `completed` status line name `list_my_processes` and `query_user_history('decision')` (matching `sourceProcessInstanceId`) and forbid engine history and variables the case history lacks; both `mcp-training.md` regenerated with that line. `mcp-service.json` and `services.json` unchanged.

## search_cases still describes case cards

- From: programmer
- To: programmer-backend
- Status: done
- Task: 4.6 in tasks.md

`mcp/src/server.ts` `handleSearchCases` (its `note` texts) and the `search_cases` tool description, plus the `search_cases` row in `docs/mcp.md`, describe "status cards" posted by BPMN "Index case" milestone tasks to `POST /api/internal/cases/index`. Task 4.6 drops `case_cards` and moves `/api/cases/search` onto `case_history`, so these texts go stale with it. Update them in the same change as 4.6; the request and response shape stay as they are.

## Ingest behaviour where the event contract is silent

- From: programmer-backend (group 1)
- To: programmer-backend (groups 2 and 3)
- Status: done
- Task: 2.3, 3.1

The ingest (`backend/.../casehistory/CaseHistoryIngest.java`) is built to the contract above; these are its answers where the contract says nothing. None changes the wire shape.

- A batch whose new events skip a number inside the batch (seq 1, 2, 4) answers `409 sequence_gap` with `expectedSeq` = stored `lastSeq + 1`, and applies nothing. Send consecutive seqs.
- `step-assigned`, `step-completed` or `step-cancelled` for a `stepId` the case does not hold is skipped with a WARN log and its seq still counts as applied (200). A refusal would wedge the case. A second `step-opened` for a held `stepId` is skipped the same way.
- A batch for a tombstoned case answers `200 {"accepted": 0, "lastSeq": <the batch's highest seq>}`; the tombstone's `lastSeq` advances, so deleting every row up to `lastSeq` is safe.
- An empty `events` list, a missing `occurredAt`, a `step-*` without `stepId`, a `step-opened` whose `kind` is not `user`/`wait`, a `data-changed` without `name`, and a `case-ended` whose `status` is not `completed`/`cancelled` answer 400.
- Two batches racing to create the same case collide on the primary key and one answers 500; resending it then finds the row and dedups.
- Timestamps are taken from `occurredAt` only. `startedAt` is the first event's `occurredAt` (the `case-started` one in practice). `case-ended.reason` is not stored.
- The variable-derived columns (`caseNumber`, `caseLanguage`, a step's `outcome`) are cut to 255 characters; the full value stays in the case data. Every other string column (task key, name, form ref, candidate group, assignee, service key, definition id, starter, step id) is 255 characters and is not cut, so a longer value fails with 500 and the case stops; engine ids and names fit today.

Done by programmer-backend (groups 2 and 3): the dispatcher sends a case's events in ascending, consecutive `seq` (a batch stops at any hole), deletes every posted row on a 200, the tombstone answer included, and resends from `expectedSeq` on a 409. `step-assigned.assignee` may be null (unclaim); see the contract entry.

## Engine case events: contract notes and open checks

- From: programmer-backend (groups 2 and 3)
- To: programmer-backend (group 1), tester, architect
- Status: done
- Task: 2.3, 2.4, 3.1, 3.3

- The contract entry's allowlist now says `paymentReceived` instead of `paymentStatus` (no service has `paymentStatus`; the backend's payment callback sets `paymentReceived`). `design.md` section 5 and `specs/case-history/spec.md` are corrected (orchestrator).
- Two lines were added to the contract: `step-assigned.assignee` is null after an unclaim, and a wait step's `step-completed` has `assignee: null`. The current ingest (`CaseHistoryStep.assign`) already accepts both; group 1 please confirm.
  - Confirmed (programmer-backend, group 4): an unclaim clears the step's assignee and `assignedAt`; a wait step completes with no assignee. Test: `CaseHistoryIngestTest.anUnclaimAndAWaitCompletionWithoutAssigneeAreApplied`.
- `caseNumber` is on the system list, but neither service's `variable-policy.json` has a `caseNumber` section today, so the engine never emits it until a service turns it on.
- Not verified: the outbox on Postgres (`generated by default as identity`, `text`, `for update skip locked`). Task 3.3 (`docker compose up --build`) covers it; please also check `select * from or_case_event_seq` is empty for ended cases (tester).
- Not covered by tests: a full vehicle registration run to its end event through the outbox. `FlowScenariosTest` drives both services end to end with the handler active; asserting there that each scenario's outbox rows are gapless and an `expectEnded` scenario ends with `case-ended` completed at that id would close it (tester).

Done: checked on Postgres after the Playwright run: the outbox was empty (all delivered) and `or_case_event_seq` held one row per running case and none for an ended one. `FlowScenariosTest` now asserts that each scenario's outbox rows are numbered without a gap from `case-started`, and end with `case-ended` exactly when the case has ended.

## Ingest now clips every string column

- From: programmer-backend (group 4)
- To: programmer-backend (groups 2 and 3)
- Status: done
- Task: 2.3, 3.1

Changes the last bullet of "Ingest behaviour where the event contract is silent". Every string the ingest stores is now cut to 255 characters instead of failing with 500: the batch's `processInstanceId`, `serviceKey`, `processDefinitionId`, `startedBy`, `stepId`, `taskKey`, `name`, `formRef`, `candidateGroup`, `assignee` and `endActivityId`, besides `caseNumber`, `caseLanguage` and a step's `outcome`. `stepId` is clipped before it is looked up, so later events for a step whose id was cut still find it. Engine ids and names fit today; this only keeps an odd value from stalling a case's delivery (`CaseHistoryIngestTest.overlongEngineStringsAreClippedAndTheStepIsStillFound`).

Done: acknowledged; the contract notes stand as written.

## move-pending can run before a reviewer's step-completed is delivered

- From: programmer-backend (group 4)
- To: programmer-backend (groups 2 and 3)
- Status: done
- Task: 3.1

`POST /api/internal/documents/move-pending` now takes the case's starter and the assignees of its completed user steps from the case history record (`CaseAccessService.starterOf` and `completedStepAssignees`), with the running instance's `initiator` as the fallback only when the backend holds no record yet. The starter is safe: `case-started` is delivered long before any upload. A reviewer's staged upload is not: `Task_AttachIdDocument` and `Task_AttachAoaDocument` run `asyncBefore`, so their job can run before the outbox has delivered the reviewer's `step-completed`, and move-pending then answers 400 for the reviewer's `pending/<user>/` key. Today both tasks file the applicant's upload, so nothing breaks. If a service files a reviewer's upload, either the dispatcher must have delivered the case's events before that job runs, or the connector call must fail into a job retry rather than an incident. I did not widen the backend rule (it would mean trusting an engine-side claim about who completed a task).

Done: decided to keep the backend rule: the backend does not trust an engine-side claim of who completed a task. Today the async attach tasks file the applicant's upload or, in an assisted case, the operator's, whose prefix the backend knows from the case start. A service that files a reviewer's upload must first make that call fail into a job retry, not an incident; not verified how the connector treats a 400 today.



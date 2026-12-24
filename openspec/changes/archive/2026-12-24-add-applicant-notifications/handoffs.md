# Handoffs

## Contracts between the modules

- From: orchestrator
- To: programmer-backend, programmer-frontend, process-modeller
- Status: done
- Task: 1.2 to 4.3

Everyone builds against these shapes. Change one only by editing this entry first.

**The stream exists**: `GET /api/notifications/stream` (`backend/.../notifications/ChangeStreams`,
`ChangeStreamController`, `CaseChangeListener`), tested over real HTTP in `ChangeStreamHttpTest`.
It sends comment lines (`:open`, `:keep` every 25 seconds) and one event:

```
event:changed
data: <processInstanceId>
```

A client accepts the lines with and without the space after the colon. It answers 401 without a
valid token, 403 `forbidden` for a token without a username, 503 `too_many_streams`.
Anything in the backend that changes what an applicant sees publishes
`casehistory.CaseChanged(processInstanceId)`; the listener tells the applicant after commit.

**`GET /api/notifications?page=0&size=20&processInstanceId=<id>&unread=true`** (last two optional;
`size` at most 200):

```json
{
  "items": [
    {
      "id": "uuid",
      "kind": "certificate_issued",
      "processInstanceId": "uuid",
      "caseNumber": null,
      "serviceKey": "vehicleRegistration",
      "createdAt": "2026-12-23T18:00:00Z",
      "read": false
    }
  ],
  "total": 1,
  "unread": 1,
  "page": 0,
  "size": 20
}
```

`kind` is `certificate_issued`, `sent_back`, `payment_due` or `certificate_withdrawn`. `total`
counts what the filters match; `unread` counts all the caller's unread ones, whatever the filters.
`caseNumber` and `serviceKey` can be null.

**`POST /api/notifications/read`**, body `{"ids": ["uuid"]}` with 1 to 200 ids, else 400
`bad_request`. Answers `{"unread": 0}`. Unknown and foreign ids are ignored.

**Who edits what**, because all three work in one working tree at the same time:
programmer-backend `backend/`, `docs/{architecture,deployment,security,api,service-files}.md` and the
two service skills; programmer-frontend `frontend/` and `docs/frontend.md`; process-modeller
`docs/business/`, `cib7/` and every file `/service-builder` generates, wherever it lies.
Nobody commits, and nobody touches the running containers.

## Two additions to the flow scenario format

- From: process-modeller
- To: programmer-backend
- Status: done
- Task: 4.1 in tasks.md

`FlowScenariosTest` learned two things, so that a scenario can pass the fee and the payment. The format
is described in `docs/service-files.md` (the "Flow scenarios" row of the service examples table) and
in the `service-builder` skill (the "Flow scenarios" paragraph of section 5); please add there:

- a step `{"message": "PaymentReceived", "variables": {...}}` correlates that message to the case
  with those variables;
- an `http` key ending in `*` answers every call whose `<METHOD> <path>` starts with the rest and has
  no key of its own, for example `"GET /api/internal/payments/quote/*"`, whose path ends in the case id.

The scenario "an applicant with an email address is told that the certificate is ready" in both
service READMEs uses both.

## Postgres checks of the duplicate-ignoring insert

- From: programmer-backend
- To: orchestrator
- Status: done (2026-12-23: 86 affected tests and the repeated insert pass on postgres:17.11)
- Task: 2.1 and 2.2 in tasks.md

The backend tests run on H2, where a violated constraint does not end the transaction, so they prove
one row but not the Postgres behaviour. The running stack's database predates the table; the script
makes its own in a scratch schema and drops it.

One session, `psql` on `openregistry_backend` as `backend`:

```sql
create schema notif_check;
set search_path to notif_check;
create table notifications (
  id varchar(36) not null, process_instance_id varchar(255) not null, kind varchar(32) not null,
  source_id varchar(255) not null, created_at timestamp(6) with time zone not null,
  read_at timestamp(6) with time zone, primary key (id),
  constraint uq_notifications_event unique (process_instance_id, kind, source_id));
begin;
insert into notifications (id, process_instance_id, kind, source_id, created_at) values ('a', 'pi', 'certificate_issued', 'doc', now()) on conflict do nothing;  -- INSERT 0 1
insert into notifications (id, process_instance_id, kind, source_id, created_at) values ('b', 'pi', 'certificate_issued', 'doc', now()) on conflict do nothing;  -- INSERT 0 0
select count(*) from notifications;  -- 1: the transaction is still alive
commit;
```

Parallel: session 1 runs `begin;` and the insert with a new `source_id`, without committing. Session 2
(same `search_path`) runs `begin;` and the same insert with another `id`: it must wait. Commit
session 1: session 2 answers `INSERT 0 0`, can insert another `source_id` and commits. Then
`drop schema notif_check cascade;`.

2.2 needs the backend rebuilt on a fresh volume (the baseline changed): send the same
`POST /api/internal/documents/server-upload` (`generated-certificate`, one `processInstanceId`) twice
in parallel with the `X-Internal-Token`. Both must answer 200 with the same `attachmentId`, with one
row each in `documents` and `notifications`. Then read `GET /api/notifications` once with and once
without the filters, which has not run on Postgres either.

## Portal behaviour still to check in a browser

- From: programmer-frontend
- To: tester
- Status: done. 5.1 to 5.6 checked in a browser against the local stack, except the screen reader, which the maintainer decided is not needed.
- Task: 5.1 to 5.6 in tasks.md

The portal part (3.1 to 3.8) is covered by unit tests against a fake stream and stubbed
endpoints. Nothing was run against the backend, nginx or a real browser. To check:

- the stream through the real `fetch` in a browser: events arrive, a hidden tab closes it and a
  return reopens it (5.1, 5.3);
- the session rule with real Keycloak (5.4). The portal reconnects only with a token that has more
  than 40 seconds left, else waits until the page is used; once the session has ended it renews
  nothing, so the "session has ended" bar stays;
- header at phone width with the bell, the list and case page lines right to left, and the
  announced count with a screen reader (5.5);
- on the case page during a background reload: scroll position and focus stay while the timeline,
  documents, rosette and read-only form update.

The `ar` and `es` texts in `frontend/src/i18n/locales/*/notifications.json` are drafts awaiting a
native speaker.

# Design

## Context

- The engine already reports every case event to the backend's case history (`CaseHistoryIngest`), usually within a second or two. The certificate itself is not among those events: the engine files it through the backend's own `POST /api/internal/documents/server-upload`.
- The portal keeps its access token in memory and sends it as a header. The token lasts 5 minutes. The session ends after 30 idle minutes, and every token renewal starts those 30 minutes again (`accessTokenLifespan`, `ssoSessionIdleTimeout`).
- The backend runs as one container. It has no long-lived responses and no scheduled jobs today.
- A case's applicant is `case_history.started_by`. An assisted case belongs to `person:<id>` until `AccountLinker` moves it to an account.

## Goals / Non-Goals

**Goals:** one source of truth for what the applicant is told, a channel that is safe to lose, and no service-specific code in the backend.

**Non-Goals:** delivery while the portal is closed; several backend instances; a general messaging facility for other modules.

## Decisions

**D1. The channel is a one-way event stream over HTTP (server-sent events), read with `fetch`.** The backend has something to say and the page has nothing to answer, so one direction is enough. It is an ordinary `GET` with the ordinary `Authorization` header, so it passes the same JWT chain as every other endpoint.

| Alternative | Why not |
|---|---|
| Asking every 30 seconds | Simplest, and enough for the issue. But each request renews the session, so an open page would never be signed out, or the page would need the same rules as D5 anyway. It is also up to 30 seconds late, just when the applicant has paid and is watching. |
| WebSocket | Two-way, which nothing needs. The browser cannot set `Authorization` on it, and it needs its own security configuration and ingress rules. |
| The browser's `EventSource` | Cannot set `Authorization` either. The token would have to go into the address, and so into access logs. |
| A package for event streams over `fetch` | The part needed is splitting a text stream into lines, which is less code than a dependency is worth. |

**D2. The channel says only which case changed.** The one event is `changed`, with the process instance id. The page then reads what it needs over REST. So access is checked in one place, a lost event does no harm, and there is no replay or ordering to get right. Sending the notification itself was rejected: the page would need a second way to catch up after every interruption.

**D3. Endpoints, all in the JWT class.**

| Path | Answer |
|---|---|
| `GET /api/notifications?page&size&processInstanceId&unread` | the last two are optional filters, for the case page; `items`, `total`, `unread` (over all cases), `page`, `size`; an item has `id`, `kind`, `processInstanceId`, `caseNumber`, `serviceKey`, `createdAt`, `read` |
| `POST /api/notifications/read` | body `{ids}`, 1 to 200; answers `{unread}`. Ids that are unknown or not the caller's are ignored, so both look the same |
| `GET /api/notifications/stream` | the event stream; `Cache-Control: no-store` |

"Mark all as read" sends the ids the page has shown, so a notification that arrived meanwhile stays unread. `/api/notifications/**` must be added to the JWT chain in `SecurityConfig`, or the deny-all chain refuses it. No role is required: the username from the token is part of every query, so staff in the citizen portal get only their own cases.

**D4. A notification belongs to a case, not to a username.** The table `notifications` goes into `V1__baseline.sql`:

| Column | Content |
|---|---|
| `id` | key |
| `process_instance_id` | the case |
| `kind` | `certificate_issued`, `sent_back`, `payment_due`, `certificate_withdrawn` |
| `source_id` | never empty: the document's id, the step's id, or `withdrawal`, since a certificate is withdrawn once |
| `created_at`, `read_at` | |

`(process_instance_id, kind, source_id)` is unique and the insert ignores a duplicate. The reader is found by joining `case_history` on `started_by`, leaving out deleted drafts. So an assisted case's notifications follow it to the account without any code in `AccountLinker`. Storing the username was rejected because it would have to be moved along. A violated constraint would end the caller's transaction on Postgres, so the insert says `on conflict do nothing`; H2 understands that only in its PostgreSQL mode, which the default profile therefore uses. There is no foreign key, because a certificate may be filed before a lagging case event has created the record.

**D5. The channel never renews the session by itself.** This is the main trap: if every reconnect fetched a fresh token, an unattended page would stay signed in for the full 10 hours. The rules:

- The stream is checked when it opens and may outlive its token. The backend closes it after 30 minutes, the session's idle time. What can leak to a session that ended meanwhile is only "case X changed", for a case the person knows.
- To reconnect, the page uses its current token if it is still valid. It renews the token only if the person has used the page (pointer, keyboard, or returning to the tab) since the last renewal. Otherwise it waits for the next such use.
- Reading over REST after a `changed` event does renew the session, as any request does. That takes a real event on the case, so it is accepted. Once the session has ended the page reads nothing for an event, because a refused renewal would remove the "session has ended" bar.
- A connection that brings nothing for 60 seconds is dead, since the backend sends a line every 25. The page drops it and reconnects by the rules above.

Closing the stream when its token expires was rejected: a waiting applicant would lose the channel after five minutes, or the session would have to be renewed for them.

**D6. Only a page in view holds a stream.** Without HTTP/2, as on `localhost:3000`, a browser allows six connections to one origin. Six open tabs would block the seventh and every request in it. A hidden tab therefore closes its stream, and on return it reconnects and reads the state. Sharing one stream between tabs was rejected as more machinery than the case deserves.

**D7. Where each notification is created.** Beside the fact it reports:

| Kind | Created by | Rule |
|---|---|---|
| `certificate_issued` | `server-upload` | the document's category is `generated-certificate`; same transaction as the document row, and again on both paths that find the document already filed, so a retry fills a gap |
| `sent_back` | the case event ingest | a user step opens for the case's applicant while the case data has a `sendBackReason` |
| `payment_due` | the case event ingest | the wait step `Task_WaitForPayment` opens |
| `certificate_withdrawn` | the certificate withdrawal | inserted first, then the register is called, then committed; a refusal rolls it back. It runs under the case lock, which limits how many database connections may wait for the register |

The upload is not transactional today and recovers from a parallel insert by reading again. On Postgres a violated constraint ends the transaction, so the new transaction wraps only the two inserts, and the recovery stays outside it.

The rules for the certificate and for `sent_back` hold for every service. The portal already uses the `sent_back` rule for its status, and it also covers a co-signer's rejection, which a review step's outcome does not. `Task_WaitForPayment` is a name both services share and the portal already relies on. It becomes a written rule in `docs/service-files.md` with a check of the service files. When the step behind a `sent_back` or `payment_due` ends, the ingest marks that notification as read.

**D8. The stream is told after the commit.** The ingest, the upload and the withdrawal publish an application event, handled after commit like the existing `ReviewStepOpened`. The handler looks up the case's applicant and writes to their open streams, held in memory by username. Every applied batch of case events counts as a change, not only those that create a notification. Otherwise the page would hear about the certificate but not about the approval a second later, and the rosette would not seal. Writing to a slow or dead connection must not hold up the ingest or another page, so each write has a virtual thread of its own. The applicant is looked up on a separate thread too, because after the commit the request still holds its database connection. Streams end before the web server stops, or an open page would hold up every restart.

**D9. Limits and upkeep.** A comment line every 25 seconds keeps proxies from closing the stream (nginx waits 60 seconds) and shows the backend which connections are dead. A person may hold 10 streams; an eleventh closes the oldest. All together may hold 300, a setting; above it the answer is 503 and the page tries again later. No database connection is held while a stream is open.

**D10. No ingress change expected.** The stream sends `X-Accel-Buffering: no`, which turns off nginx's buffering for that response in the citizen nginx, and Traefik already passes the MCP sidecar's event streams through. The existing `/api` routes cover the path. Checked through the frontend nginx: an event arrived within a second and the stream stayed open for five minutes. The back office's nginx could reach the endpoints too; that is harmless, since they answer only for the caller's own cases, and the back-office build never calls them.

**D11. 90 days.** The list and the count leave out older rows in the query, so the promise does not depend on a job. A daily job deletes them. It is the backend's first scheduled job.

**D12. The page.** One provider inside `AuthProvider`, mounted only in the citizen build for a signed-in applicant, holds the stream, the unread count and the last change. The bell in the header is a link to `/notifications` with the count in its name; a drop-down was rejected, because a page works better on a phone and with a keyboard. Pages subscribe to changes and reload in the background, without their loading state. `TaskDetailPage` does not subscribe. Texts are chosen by `kind`, with the service's name from the catalog; an unknown kind shows a general sentence. Following a `sent_back` or `payment_due` entry uses the same target as the case's row on My cases, so that rule moves into a shared function.

**D13. The email.** `record-outcome` leads to a new gateway on `applicantHasEmail`, then an asynchronous mail task, then the end. The PDF is not attached: its bytes exist only in the transaction that stores it, and the mailbox is not a protected place. The email names the portal's address and My files, like the send-back email, because the portal drops the path of a deep link when the reader has to sign in. Placing the task after `record-outcome` means a mail failure cannot hold up the certificate or the registry.

## Risks / Trade-offs

- [Nothing here has yet shown that a long response survives the backend's security chains, `BackofficeAccessFilter` included] → Task 1.1 proves it first, with a real token and through nginx. If it fails, the fallback is reading over REST at the same moments, with a timer that follows D5; the specs' five seconds would then have to be revised.
- [A mail failure leaves the case running until an administrator retries it, so its rosette is not sealed] → The same is true of the other emails. The certificate and its notification are already there.
- [The backend runs as more than one instance one day] → The in-memory list of streams would miss changes handled elsewhere. Pages would still catch up at the next page change. Postgres `LISTEN/NOTIFY` is the likely next step; `docs/architecture.md` names the limit.
- [Another person's open session is ended by an administrator, but the stream stays open] → At most 30 minutes, and it carries only a case id.
- [nginx's connection limit is reached before the backend's] → The frontend image allows 1024 `worker_connections` per worker and a proxied stream takes two, so 300 streams leave room for other requests even with a single worker.
- [The withdrawal is recorded in the register, but the backend's commit then fails] → The applicant is not told. The two databases share no transaction. The same happens when the register withdraws but its answer is lost. The failure is logged, and the public page is right regardless.
- [A case changes many times in a row] → The page collects changes for half a second before it reads.

## Migration Plan

The backend's baseline changes, so an existing stack is recreated with `docker compose down -v`. That also ends every certificate issued on it. Events from before this change create no notifications. Nothing is deployed as part of this change.

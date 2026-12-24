# Tasks

## 1. The channel

- [x] 1.1 Prove first that a stream works end to end (design D1, D10): a minimal `GET /api/notifications/stream` in the JWT chain. Verify with a test that a request with a token gets an event sent later and one without a token gets 401, and by hand that it arrives at once through the frontend nginx on `:3000` and stays open for five minutes. Verify too that a stream ended by the browser, by the backend or by its time limit leaves no refusal or stack trace in the backend's log. Record the nginx image's `worker_connections` in the design. Stop and revise the design if any of it fails.
- [x] 1.2 Add the registry of open streams by username with the limits, the 25-second comment, the 30-minute end and its own executor (design D8, D9). Verify with tests: an event reaches only the named user's streams; the eleventh stream closes the oldest; above the total limit the answer is 503; a dead connection is removed and does not delay the others.
- [x] 1.3 Publish a change after every applied batch of case events, resolved to the case's applicant after commit. Verify with tests: the applicant's stream gets the case id and another user's gets nothing; a batch that rolls back or holds only duplicates sends nothing; a deleted draft sends nothing.
- [x] 1.4 Describe the channel in `docs/architecture.md` (including the single-instance limit), `docs/deployment.md` and `docs/security.md` §5. Verify `ApiEndpointClassesTest` covers `/api/notifications/**` and `mvn -B -f backend/pom.xml verify` passes.

## 2. Notifications in the backend

- [x] 2.1 Add the `notifications` table to `V1__baseline.sql` with its entity and an insert that ignores a duplicate (design D4). Verify with a test on H2 that a repeated and a parallel insert give one row and do not fail the surrounding transaction, and run the same statement twice inside one transaction on Postgres.
- [x] 2.2 Create `certificate_issued` in the transaction that files the document. Verify with tests: a repeated and a parallel `server-upload` give one notification; other categories give none; a failed document insert leaves none; a retry that finds the document filed but no notification creates it. Repeat the parallel upload on Postgres, where a violated constraint ends the transaction.
- [x] 2.3 Create `sent_back` and `payment_due` in the ingest, and mark them read when their step ends (design D7). Verify with tests: a reviewer's send-back, a co-signer's rejection, a second send-back, a first form (none), an assisted case still owned by `person:<id>`, and a repeated batch.
- [x] 2.4 Create `certificate_withdrawn` around the register call. Verify with tests: a refused withdrawal leaves no notification, and the notification holds neither the reason nor the civil servant.
- [x] 2.5 Add `GET /api/notifications` and `POST /api/notifications/read` (design D3). Verify with tests: no token 401; the filters by case and by unread, with another person's case giving an empty list; another person's notifications are neither listed, counted nor marked; a civil servant gets only their own; an unknown and a foreign id give the same answer; 0 and 201 ids are refused; a case moved to an account brings its notifications.
- [x] 2.6 Leave out notifications older than 90 days and delete them daily (design D11). Verify with a test at 89 and 91 days, and that documents and case history are untouched.
- [x] 2.7 Write the `Task_WaitForPayment` rule into `docs/service-files.md` and the `service-builder` and `service-spec` skills, with a check tagged `pack`. Verify it fails when a service with a state fee names the step differently.
- [x] 2.8 Update `docs/security.md` (endpoint table, test table), `docs/api.md` and `springdoc.paths-to-match`. Verify the two REST paths are in the OpenAPI description and `mvn -B -f backend/pom.xml verify` passes.

## 3. Portal

- [x] 3.1 Write the stream's client and the notifications provider (design D5, D6, D12). Verify with tests: the token goes only into the header; the state is read each time the stream opens; pauses grow after failures; a hidden page closes the stream and reads again on return; signing out closes it; nothing is opened in the back-office build or without sign-in.
- [x] 3.2 Prove the session rule of design D5. Verify with fake timers that an untouched page renews no token while its stream ends and reconnects, and that it reconnects after the person uses the page again.
- [x] 3.3 Add the header's link with the count, and announce a rise politely. Verify with tests that the count is in the link's accessible name and that the focus does not move.
- [x] 3.4 Move the target of a My cases row into a shared function and add the page `/notifications` with paging, "mark all as read" and its empty and error states. Verify with tests that each kind leads to the right place, that an answered `sent_back` leads to the case, and that only ids the page has shown are marked.
- [x] 3.5 Show the case's unread notifications as highlighted lines on the case page and mark them read. Verify with a test that they stay until the page is left and that the header's count goes down.
- [x] 3.6 Reload My cases, My files, the case page and its documents and rosette in the background on a change. Verify with tests that the content stays while it loads, that another case's change does not reload the case page, and that an open form is left alone.
- [x] 3.7 Write the texts in `en`, `ar` and `es` with the `arabic-ui-text` and `spanish-ui-text` skills. Verify the key comparison test passes and Arabic has all its plural forms for the count.
- [x] 3.8 Update `docs/frontend.md` and run the frontend quality gate from `CLAUDE.md`. Verify it passes.

## 4. The email

- [x] 4.1 Add the gateway and the task `send-certificate-email` to the vehicle registration spec, with its payload, examples and documents in `en` and `es` (design D13). Run `/service-builder` and refresh the diagram. Verify `mvn -f cib7/pom.xml test -Dgroups=pack` passes, with scenarios for an applicant with and without an email address.
- [x] 4.2 Do the same for business registration. Verify the pack checks pass.
- [x] 4.3 Verify with a test for both services that a failing mail call leaves the certificate stored and the outcome recorded, and gives an incident.

## 5. Whole flow

- [x] 5.1 On a fresh local stack, take one case of each service from a send-back to its certificate as `bart`, with the portal open beside it. Verify that each notification arrives without a refresh, that the case page shows the certificate and seals the rosette, and that the email is in Mailpit.
- [x] 5.2 Withdraw a certificate as `homer`. Verify that `bart`'s open page says so and that the back office shows no notifications.
- [x] 5.3 Restart the backend while the portal is open and a case is moving. Verify that the page catches up without a refresh.
- [x] 5.4 Leave a page open and untouched past the session's idle time, with a case waiting in vehicle review, whose reminder runs every two minutes. Verify that the reminder sends nothing on the channel, that the warning appears and that the session ends at the usual time.
- [x] 5.5 Look at the header, the list and the case page at phone width and right to left. Verify that both are usable. (A screen reader check was planned too; the maintainer decided it is not needed.)
- [x] 5.6 Add a Playwright journey for a notification arriving on an open page. Verify it passes against the local stack.

# TODOS

Captured during plan reviews. Items here are deferred work the team agreed to revisit, with enough context that anyone picking them up understands the motivation and the current state.

---

## T1 — Replace in-memory H2 with PostgreSQL + volume (done)

Done on 2026-10-06 (checkpoint 3 of the core/pack split): one `postgres`
container with a database and role each for `cib7` and `backend`, Flyway for
both schemas (the engine's through the CIB seven jar's own scripts), in-memory
H2 kept for tests. See `docs/architecture.md`, Data persistence.

## T2 — Known issues from the `cib7/` review (open)

Found on 2026-12-28 and left as they are, because the services are demos. Settle
them before a real deployment.

- **No email, no fee.** In both services an approved applicant without a valid
  email (`applicantHasEmail` false) goes from `Gateway_SendApprovalEmail`
  straight to the certificate, past the fee and the payment wait. The specs
  describe it this way. If it changes, skip only the email, and first check that
  such an applicant can find the payment link in the portal.
- **Keycloak's TLS certificate is not checked.**
  `disableSSLCertificateValidation: true` in `cib7/src/main/resources/application.yaml`.
  Harmless while `KEYCLOAK_URL` is the internal http address, unsafe over https
  to another host.
- **Personal codes are sent by email.** `business-approval.ftl` and
  `business-approval_es.ftl` list every board member's personal code.

## T3 — Findings of the Java review (open)

Found on 2027-01-02 when the code was checked against `docs/java-rules.md`, most
important first. Each is fixed on its own, with a test that fails without the fix.

### T3.1 A case cannot start while Keycloak does not answer

- **Now:** `CaseNameListener` looks up the applicant's name when a case starts. It
  catches a failed lookup and logs it, so that the start goes on. The lookup is an
  engine query, though, and its failure marks the shared transaction rollback-only, so
  the start still ends in `UnexpectedRollbackException` (reproduced with a test).
- **Wanted:** the case starts without a name, and a warning is logged.
- **To do:** make the lookup without touching the start's transaction, or after it has
  committed. Check the other uses of `caseOwner` inside a transaction as well.
- **Done when:** a test on the real engine starts a case while the user query fails, and
  the case is stored.

### T3.2 A price that cannot be read gives the lowest fee

- **Now:** `FeeSchedule.parseAmount` turns a missing or unreadable value into 0, so the
  applicant pays the lowest tier (vehicle registration: EUR 25 instead of up to 150). The
  vehicle registration spec asks for this: its fee example `null` gives `25`.
- **To decide first:** what happens to such a case. Suggestion: no fee is quoted, and the
  case stops as an incident that a person looks at.
- **To do:** change the State fee section and its examples in
  `docs/business/services/vehicle-registration/README.md`, run `/service-builder`, then
  change `FeeSchedule`. Checkout must not open a payment session without a fee.
- **Done when:** a missing, an unreadable and a negative price are each refused in a test,
  and `"38,000"` still gives 150.

### T3.3 Two engine filters let a call through when their own check fails

- **Now:** `BackofficeAccessFilter.backofficeTask` answers "not a back-office task", and
  `BusinessAccountFilter.claimRefusal` "no such task", when the engine query behind them
  throws. Both then pass the call on. The engine's own authorization still applies after
  them, so this weakens a second line of defence; no way to use it is known.
- **Wanted:** a failed check refuses (rule EH-3 in `docs/java-rules.md`).
- **To do:** tell "the task does not exist", which may pass so that the engine answers
  404, from "the check failed", which is refused and logged.
- **Done when:** a negative test per filter makes the query fail and gets a refusal, and
  an unknown task id still gets 404.

### T3.4 The content of an uploaded file is never checked

- **Now:** `UploadRules` in the document service compares only the declared content type
  with PDF, JPEG and PNG. Any bytes are stored and later offered to a civil servant as
  that type.
- **To do:** read the first bytes when a staged file is filed (`/v1/uploads/file`),
  because the browser uploads straight to storage, and in `stage`, which gets the bytes.
  Refuse a file that is not what it says. Decide how the applicant hears of it, since
  filing happens after they submit.
- **Related:** the virus scan of issue #85 needs the same place in the flow and should
  run before the submission; plan them together. A type check does not replace a scan.
- **Done when:** tests refuse an HTML file declared as a PDF on both paths, and accept a
  real PDF, JPEG and PNG.

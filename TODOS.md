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
- **Outbound connector calls have no time limit.** The HTTP client in
  `OutboundCredentialsInterceptor` sets no timeouts, so a Patchbay, backend or
  registry that hangs can hold an engine thread. A job whose lock expires
  meanwhile might run again and send an email twice (not tested).
- **Keycloak's TLS certificate is not checked.**
  `disableSSLCertificateValidation: true` in `cib7/src/main/resources/application.yaml`.
  Harmless while `KEYCLOAK_URL` is the internal http address, unsafe over https
  to another host.
- **Personal codes are sent by email.** `business-approval.ftl` and
  `business-approval_es.ftl` list every board member's personal code.

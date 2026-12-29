---
name: service-spec
description: Write or change the markdown specification of a service under docs/business/services/<service>/ (README, forms/, service-tasks/, decisions/, data/, consent.md), the source everything else is generated from. Use before writing a spec, when a spec is incomplete or contradictory, and before running service-builder.
---

# Writing a service specification

The spec is the source of truth. BPMN, DMN, templates, Camunda forms, policies and MCP manifests
are generated from it by `/service-builder`, so a gap in the spec becomes a guess in the service.

```
docs/business/services/<service>/  ->  /service-builder  ->  cib7/, backend/, frontend/, build/
        written by the analyst         run by the process modeller      checked by the tests tagged pack
```

Start from `.claude/skills/service-builder/spec-template/`; it is the authoritative list of sections.
`service-builder` holds the generation rules and the self-check; this skill does not repeat them.

## Rules

- **Say everything the modeller needs:** every variable, field, decision row and ending. If a required field is missing, stop and ask; nobody fills it with a guess.
- **Write examples from the policy, never from generated output.** An example copied from what the generator produced proves only that the generator ran. The sections and their tests are in `process-testing`.
- **Spec and generated output change in one commit.** Hand edits to generated files are lost.
- **One service, one folder**, with one file per form, service task and decision, named by its id.
- **State fee, documents and consent are spec sections too**: they generate `backend/src/main/resources/payment/` and `consent/`, and `document-service/src/main/resources/documents.json`.
- **The step that waits for the state fee is `Task_WaitForPayment`**, in every service with a fee and in no other. The applicant is told that a payment is due when it opens (`docs/service-files.md`, The payment step).
- **A certificate is issued before it is rendered.** A service that files `generated-certificate` has a task `issue-certificate`, whose spec gives the certificate's number and its subject: one line saying what it was issued for, shown to anyone who holds the paper. The subject names no person, and the example proves it with a `lacks "…"` expectation for every name, email and code in it. The certificate's name goes in the `generated-certificate` row of the README's Documents table, in every language. Rendering and storing have no `async` of their own (service-builder § 5, "Issuing a certificate"). After storing, an `async` task `send-certificate-email` tells the applicant by email that the certificate is ready, when the case has an email address.
- **Languages are the deployment's, not the spec's.** `openregistry.languages` in the cib7 and backend `application.yaml` (with `languages` in `frontend/public/content/catalog.json`, the same list) sets them. The README's Catalog rows and Documents labels give a text for every one of them (`en: … · ar: … · es: …`); every other spec text, forms and the `consent.md` wording included, is written in English and translated by the builder. A service task names its email or PDF document and the subject document; their language variants are hand-designed under `cib7/src/main/resources/documents/`, not in the spec. A spec never branches on language.

<!--
  Service spec — the single source of truth for one business service.
  Copy this folder to docs/business/services/<service-id>/ and edit every
  section. The service-builder skill reads this file to generate the BPMN
  and to rewrite the mermaid block below.

  Replace ALL `<…>` placeholders. Leave the bpmn-diagram markers untouched —
  the bpmn-to-mermaid tool (see the skill's "Where you run") fills the block in.
-->

# <Service Display Name>

**Status:** draft
**Process key:** `<processKeyCamelCase>`
**BPMN:** [`cib7/src/main/resources/processes/<service-id>/<service-id>.bpmn`](../../../../engine/processes/<service-id>/<service-id>.bpmn)

**When to read this:** before changing the <service-id> flow, its forms, or
its integrations. Cross-cutting topics live in
[`docs/architecture.md`](../../../../../../docs/architecture.md),
[`docs/cib7.md`](../../../../../../docs/cib7.md),
[`docs/frontend.md`](../../../../../../docs/frontend.md), and
[`docs/human-role-react-forms-spec.md`](../../../../../../docs/human-role-react-forms-spec.md).

## Catalog

How the services page and the payment page present the service. Generated
into `frontend/public/content/catalog.json` and
`frontend/public/content/locales/<lang>/catalog.json`.

| Item | Value |
|---|---|
| Category | `<business | family | property | travel | social | other>` |
| Summary | en: <one line under the service name> · <lang>: <the same in each other language of `openregistry.languages`> |
| Fee name | en: <the state fee's name on the payment page> · <lang>: <…> |
| Issuer | `<issuer-id>`, tone `<primary | ok>`: name <authority name>; sub en: <…> · <lang>: <…> |

Display names (process, task and activity `name=` in the BPMN) are
translated in the `names` namespace; see the service-builder
skill §8.1.

## What this service does

<One short paragraph. Who starts it, what happens, when it ends. Plain language —
no BPMN jargon. This paragraph also feeds the LLM training markdown the
service-builder generates for the MCP sidecar — write it for both audiences.>

## Flow

<!--
  Describe every node and edge of the process. The service-builder reads this
  section to emit BPMN. Use the following micro-syntax for each line:

    start              <label>                                  initiator=<varName>
    user-task          <task-id> "<display name>"               form=<form-id> role=initiator
    user-task          <task-id> "<display name>"               form=<form-id> group=<group>
    service-task       <task-id> "<display name>"               (see service-tasks/<task-id>.md)
    service-task       <task-id> "<display name>"  async        (async: asyncBefore="true")
    receive-task       <task-id> "<display name>"               message=<MessageName> correlate=<localVar> from=${<juel-expr>}
    business-rule-task <task-id> "<display name>"               decision=<decision-id> result=<varName>
    gateway-exclusive  <gateway-id> "<question?>"               default=<branch-id>
    boundary-timer     <event-id> "<label>" attached-to=<task-id> non-interrupting cycle=R/PT2M
    timer-catch        <event-id> "<label>"                     duration=<P1D | ${<varName>}>
    subprocess-multi   <subprocess-id> "<name>"                 over=<listVar> as=<itemVar> sequential=true local=<v1>,<v2>
    subprocess-multi   <subprocess-id> "<name>"                 over=<listVar> as=<itemVar> sequential=false until=${<juel-expr>}
      service-task     <task-id> "<display name>"               (inside the subprocess, indented)
    end-subprocess     <subprocess-id>
    end                <end-id> "<label>"
    flow               <source-id> -> <target-id>               label="<flow label>"
    flow               <source-id> -> <target-id>               label="<flow label>" if=${<juel-expr>}

  Two optional keys on any line: `id=<BpmnId>` sets the BPMN id when it must
  differ from the one derived from the kebab id (an id other services,
  messages or running instances already know), and on a user task
  `consent=<purpose>` attaches the `ConsentPartiesListener` of `consent.md`.

  Order doesn't drive emission — the builder topologically sorts by `flow`
  edges. List nodes once and flows once. Use kebab-case ids throughout.
  timer-catch, receive-task and subprocess-multi are described in skill § 5;
  a service task with `async` starts a new transaction (a job), and one
  without runs in the transaction of the step before it. A
  subprocess's inner flows are listed inside it, its outer flows name the
  subprocess id. Never put a loop on a service task.
-->

```
<paste the node + flow lines here>
```

## Forms

| Form id | BPMN task | Audience | Spec |
|---|---|---|---|
| `<form-id>` | `<task-id>` | initiator / `<group>` | [`forms/<form-id>.md`](forms/<form-id>.md) |

## Service tasks

| BPMN task | Kind | Spec |
|---|---|---|
| `<task-id>` | http-connector | [`service-tasks/<task-id>.md`](service-tasks/<task-id>.md) |

## Decisions

| BPMN task | DMN | Spec |
|---|---|---|
| `<task-id>` | `<decision-id>` | [`decisions/<decision-id>.md`](decisions/<decision-id>.md) |

## Process variables

| Variable | Set by | Type | Notes |
|---|---|---|---|
| `initiator` | start event | String | Login of the user that started the case. |
| `<varName>` | `<task-id>` | `<String\|Integer\|Long\|Double\|Boolean\|byte[]>` | <Optional notes. byte[] for anything > 4 kB.> |

## Documents

| Category | By | Label (en / <lang>) |
|---|---|---|
| `<kebab-name>` | applicant | <label> / <label in each other language> |
| `generated-<kebab-name>` | system | <label> / <label in each other language> |
| `generated-certificate` | system (core) | <the certificate's name> / <the name in each other language> |

`by: applicant` = a signed-in user may upload it; `by: system` = only the
engine files it (created PDFs), and its name starts with `generated-`. The
issued certificate is the core's `generated-certificate`: its row (only when
the service issues one) gives the certificate's name, which the public
verification page shows, and declares no category. Such a service has an
`issue-certificate` task before the one that creates the certificate; skill
§ 5, "Issuing a certificate", says what its spec holds.

## State fee (optional, only for a service with a payment step)

Generated into `backend/src/main/resources/payment/<service>.yaml`. Add a
`quote-…` service task (GET `${backendBaseUrl}/api/internal/payments/quote/${execution.processInstanceId}`,
output `stateFee`) before the invoice, and print `stateFee` in it.

| Item | Value |
|---|---|
| Fee name | <shown on the payment page> |
| Recipient | <the authority that receives it> |
| Currency | <ISO code, e.g. EUR> |
| Amount | <`N flat`, or by `<variable>`: below L1: A1; below L2: A2; otherwise A3> |
| Version | <optional: the fee rule's version as text, e.g. `2026-01`; a case record stores it beside the amount> |
| Invoice | <the category of the invoice PDF, e.g. `generated-fee-invoice`; the invoice link in the email opens it> |

The tier variable must be one the engine sets (a connector output), never
one a client writes.

### Fee examples

Required with a State fee. The checks of the service files run each row through the
backend's fee code (`FeeExamplesTest`); `Recipient` and `Currency` above must
be what it charges. Tiered: the tier variable as the engine may hold it (JSON
literal, also `null` and `"38,000"`-style strings) and the amount. Flat: only
`Amount`.

| `<variable>` | Amount |
|---|---|
| `<below L1>` | `<A1>` |
| `<L1>` | `<A2>` |

## Flow scenarios

Recommended: the cases the process must route correctly. The checks of the
service files run each on the deployed process (`FlowScenariosTest`) with the job
executor off, so a case stops at its first asynchronous step. Steps:
`expectTask`, `complete` (with `variables`; an object or a list is stored as
JSON), `expectVariables`, `expectWaitingAt` (a user task, a receive task or
an asynchronous step). Completing a record-backed form (`data/<entity>.md`
of kind case record) sends only its engine fields as `variables` and gives
the record's facts as `"record"`, which the test serves as the registry's
`facts_` answer.

### Scenario: <a case in words>

```json
{
  "start": {"initiator": "bart"},
  "steps": [
    {"expectTask": "<user task id>"},
    {"complete": "<user task id>", "variables": {"<variable>": "<value>"}},
    {"expectVariables": {"<variable>": "<value>"}},
    {"expectWaitingAt": "<activity id>"}
  ]
}
```

## Variable write policy

The variables a client (SPA, MCP agent) may write, per start and per form.
`/service-builder` generates
`cib7/src/main/resources/processes/<service>/variable-policy.json` from this
table and `VariableWritePolicyFilter` refuses anything else with 403
(docs/security.md rule 2). Everything not listed here is system-owned.

| Start / form | Client may write | Notes |
|---|---|---|
| start | `<names>` | Same as the MCP start schema; the SPA starts with no variables. Empty with a case record. |
| `<applicant-form-id>` | `<names>` | From the form's Actions `complete-with`. Identity fields only if `IdentityFieldRegistry` binds them. List SPA-only fields (not in the MCP schema) here. A record-backed form lists only its engine fields; the record and identity fields go to the case record. |
| `<review-form-id>` | `decision`, `<reason fields>` | A decision is writable only from the reviewer form that owns it. |

System-owned (never listed above): `initiator`, DMN and connector outputs,
consent and payment state, gateway flags.

## Roles and authorization

- **<Role name>** — Keycloak group `<group>` (engine sees `<group>`, no
  leading slash). Owns `<task-id>` via `<assignee=${initiator} | candidateGroups=<group>>`.

## Known trade-offs

- <List any demo values that should change in production, validation that's
  defense-in-depth only, loops that share a form between first-submit and
  resubmit, etc.>

## LLM guidance (optional)

<This optional section is copied verbatim into the MCP training markdown
generated at `build/mcp-training.md`. Use it when the README's overview is
not enough — examples:

  - "If the applicant gives a share capital below €2500, ask whether they
    meant a non-profit (different process) before retrying."
  - "Status `running` with the review task open is normal — typical 1-2
    business days; do not tell the user the process is stuck."
  - "When autofilling from history, confirm each pre-filled field with the
    user before calling start_process."

Omit the section entirely if the README's overview + variables tables are
sufficient — the service-builder will derive a baseline training markdown
from those alone.>

## Flow diagram

The block below is generated from the BPMN by
[`scripts/bpmn-to-mermaid.mjs`](../../../../../../scripts/bpmn-to-mermaid.mjs).
Do not edit between the markers — the service-builder skill refreshes it on
every run.

<!-- bpmn-diagram:start -->
<!-- bpmn-diagram:end -->

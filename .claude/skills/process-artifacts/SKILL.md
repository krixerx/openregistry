---
name: process-artifacts
description: Rules the engine imposes on the generated service artifacts in cib7/src/main/resources/ (BPMN, DMN, FreeMarker payloads, form refs and .form files, candidate groups). Use when a generated artifact misbehaves, a service will not deploy, a form is not found, when reviewing a change to the service files and when running /review. To generate artifacts, use service-builder; never hand-edit them.
---

# Process artifacts

`/service-builder` writes these files from the spec and its self-check covers most of what can go
wrong, so this skill is the reasoning behind that check, for debugging and review. When an artifact
is wrong, fix the spec and regenerate; a hand edit is lost on the next run.

Severity: **BLOCKER P1** is a security or data-integrity fault, **BLOCKER P2** a fault that breaks
behaviour, **BLOCKER P3** a quality fault; all three block a commit. **WARNING** needs a stated reason
to skip. **INFO** is advice. `/review` uses these levels.

## Rules

| ID | Severity | Rule |
|---|---|---|
| [P1](#p1) | BLOCKER P2 | `camunda:formRef` names a `.form` in the same service folder; the engine does not check it at deploy time |
| [P2](#p2) | BLOCKER P2 | One engine deployment per `processes/<service>/` folder; a service's DMNs live in it |
| [P3](#p3) | BLOCKER P2 | Group ids have no leading slash |
| [P4](#p4) | BLOCKER P2 | A payload template cannot `<#include>` |
| [P5](#p5) | BLOCKER P2 | DMN files declare `historyTimeToLive` |
| [P6](#p6) | BLOCKER P2 | The namespace is `camunda:`, not `cib:` |
| [P7](#p7) | BLOCKER P2 | An inline FreeMarker `camunda:script` whose text starts with `${` is evaluated as JUEL first |
| [P8](#p8) | BLOCKER P2 | Every document has a `<name>_<lang>` variant of every document per declared language other than `en` |
| [P9](#p9) | WARNING | A user task's outcome is the `decision` variable written when it completes |
| [P10](#p10) | BLOCKER P2 | A service task that calls out uses the http-connector, never `camunda:type="external"` |

## Details

### P1

**BLOCKER P2.** `camunda:formRef` names a `.form` in the same service folder; the engine does not check it at deploy time.

**Form ref to form.** A user task carries `camunda:formRef="<form-id>"
camunda:formRefBinding="deployment"` and never `camunda:formKey`. The engine
deploys `processes/<service>/<form-id>.form` with the BPMN and resolves the
ref inside that deployment, so a running case keeps its form version. The
deployer reads only the form's `id`; it does not check that every task's ref
has a form, so a missing or misnamed form shows up when the task is opened
(`GET /engine-rest/task/{id}/deployed-form` fails and the portal shows "No
form definition found"). The pack checks (`PackConformanceTest`,
`src/pack/pack.test.ts`) refuse a ref without its file, a file whose `id` is
not its name, and a component type form-js does not know (form-js then
refuses to import the whole file).

### P2

**BLOCKER P2.** One engine deployment per `processes/<service>/` folder; a service's DMNs live in it.

**One engine deployment per `processes/<service>/` folder.**
`ServiceDeployments.java` scans `classpath*:processes/*/`
(`cib7/src/main/resources/processes/`) in `@PostConstruct`
with duplicate filtering that redeploys a changed service whole
(`deployChangedOnly=false`: a BPMN deployed without its DMN breaks
`decisionRefBinding="deployment"`). A service's DMNs must live in the same folder because
business rule tasks use `camunda:decisionRefBinding="deployment"`.

### P3

**BLOCKER P2.** Group ids have no leading slash.

**Group ids have no leading slash.** The Keycloak group path is
`/civil-servant`, but the cibseven-keycloak plugin maps it to the engine group
id `civil-servant`. `candidateGroups` and authorization grants must use the
slash-less form; the realm export keeps the canonical paths.

### P4

**BLOCKER P2.** A payload template cannot `<#include>`.

**A payload template cannot `<#include>`.** The engine's FreeMarker script
engine has no template loader, so email texts live in `cib7/src/main/resources/documents/email/`
and a payload calls `${documents.text("<name>", execution)}` (`DocumentRenderer.java`).
PDFs are templates of the document service (`document-renderer-conventions`). The engine's own
`documents/pdf/` and `documents.html(...)` serve only cases on earlier process versions: the files
in `cib7/src/test/resources/legacy-cases/files.txt` are never changed, deleted or used by a new
step (`LegacyFilesTest`).

### P5

**BLOCKER P2.** DMN files declare `historyTimeToLive`.

**DMN files must declare `historyTimeToLive`** (CIB seven hard rule).

### P6

**BLOCKER P2.** The namespace is `camunda:`, not `cib:`.

**Namespace is `camunda:`, not `cib:`.** CIB seven keeps the Camunda 7
namespace.

### P7

**BLOCKER P2.** An inline FreeMarker script starting with `${` is evaluated as JUEL first.

The engine treats an inline script whose text starts with `${` as a dynamic script and evaluates
it as a JUEL expression first, so it does not behave like the same text in a template file. An inline FreeMarker script, a test fixture included, starts with something else,
such as a FreeMarker comment (`<#-- ... -->`). Verified by the engine programmer on CIB seven 2.2;
the fixtures of `BeanExposureTest` (`cib7/src/test/resources/authz/bean-exposure-test.bpmn`) start
with `<#-- FreeMarker -->` for this reason, and `docs/cib7.md` (`ReservedBeansPlugin.java`) records it. Templates
loaded with `resource=` were not checked against this rule.

### P8

**BLOCKER P2.** Every document has a `<name>_<lang>` variant of every document per declared language other than `en`.

The base file (`documents/email/<name>.ftl`) is English. Each other
language of `openregistry.languages` adds `<name>_<lang>` with the same extension, and the `documents` bean renders the one for the case's `caseLanguage` with no fallback:
a missing variant is a render failure, so an incident in Cockpit. Subject documents
(`email/<name>-subject.ftl`) follow the same rule. A partial (`_brand.ftlh`, `email/_footer.ftl`)
may stay one shared file when it holds no words; once it has one variant it needs all of them. A
variant for a language that is not declared, or one without its base file, is an error too.
The rule holds for every file under `documents/`, not only `pdf/` and `email/`, because the lookup is
strict everywhere. A name ending in `_<code>` for a language the core supports (`en`, `ar`, `es`)
reads as a variant, so a document's own name must not end that way; `form_id.ftlh` is a document.
`PackDocumentsTest` (tagged `pack`) checks all of this and names each file and language. A
document writes `lang` and `dir` from `caseLanguage`, never from FreeMarker's `.lang`, which stays
`en` because the renderer keeps the locale at `en_US` for numbers.

### P9

**WARNING.** A user task's outcome is the `decision` variable written when it completes.

The case history records a step's outcome as the last value of `decision` written in the engine
command that completed the task (`casehistory/CaseHistoryEventHandler`, docs/cib7.md "Case
events"), the convention the case timeline already follows. A task whose form decides something
writes it as `decision`; a service that needs another outcome variable needs an explicit outcome
field in its spec first. `decision`, `sendBackReason`, `caseNumber`, `paymentReceived` and
`caseLanguage` are the only system variables the case history carries; any other variable reaches
it only through the service's variable policy.

### P10

**BLOCKER P2.** A service task that calls out uses the http-connector, never `camunda:type="external"`.

No external task worker exists, so an external task would wait forever, and without an incident to
show it. Connectors are the chosen approach: the calls to the domain registry are short, and a
failed call is already retried and then an incident. A worker would add a service, an account and an
exception in `VariableWritePolicyFilter`, which lets only administrators complete external tasks.

Introducing a worker is a core change with its own OpenSpec proposal. It is justified for a single
task when the call is slow or waits on an external system, when the logic outgrows FreeMarker and
BPMN expressions, or when the load must scale separately from the engine.

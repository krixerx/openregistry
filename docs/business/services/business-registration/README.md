# Business Registration

**Status:** active (POC)
**Process key:** `businessRegistration`
**BPMN:** [`cib7/src/main/resources/processes/business-registration/business-registration.bpmn`](../../../../cib7/src/main/resources/processes/business-registration/business-registration.bpmn)
**DMN:** [`cib7/src/main/resources/processes/business-registration/business-auto-approval.dmn`](../../../../cib7/src/main/resources/processes/business-registration/business-auto-approval.dmn)

**When to read this:** before changing the businessRegistration flow, its
forms, or its integrations. Cross-cutting topics live in
[`docs/architecture.md`](../../../../docs/architecture.md),
[`docs/cib7.md`](../../../../docs/cib7.md),
[`docs/frontend.md`](../../../../docs/frontend.md), and
[`docs/human-role-react-forms-spec.md`](../../../../docs/human-role-react-forms-spec.md).

## Catalog

How the services page and the payment page present the service. Generated
into the pack's `frontend/catalog.json` and `frontend/locales/<lang>/catalog.json`.

| Item | Value |
|---|---|
| Category | `business` |
| Summary | en: Found a limited company and enter it in the registry. · ar: أسّس شركة ذات مسؤولية محدودة وسجّلها في السجل التجاري. · es: Constituya una sociedad de responsabilidad limitada e inscríbala en el registro. |
| Fee name | en: OÜ registration state fee · ar: الرسوم الحكومية لتسجيل الشركة (OÜ) · es: Tarifa estatal de registro de la OÜ |
| Issuer | `business-register`, tone `ok`: name Äriregister (every language); sub en: Estonian Business Register · ar: السجل التجاري الإستوني · es: Registro Mercantil de Estonia |

Display names (process, task and activity `name=` in the BPMN) are
translated in the pack's `names` namespace; see the service-builder
skill §8.1.

## What this service does

An applicant registers a new Estonian limited liability company (OÜ) by
providing the company name, board members (with personal codes), and share
capital amount. Adults submitting at least the legal minimum share capital
(€2500) are auto-approved by a DMN rule and notified by email; everyone else
is routed to a civil-servant queue for manual review. When the B-card extract
is ready, the applicant is emailed if they have a valid address. **Demo mode:** the DMN
currently sends every case to review, so the civil-servant step shows in every
demo (see [`decisions/business-auto-approval.md`](decisions/business-auto-approval.md)). If the case is sent
back for corrections, the applicant fixes the data and resubmits — the loop
reuses the same applicant task. This service is also the showcase of the
spec-first × MCP pipeline: the same markdown spec drives BPMN, React forms,
DMN, the MCP manifest, and the LLM training context.

The application itself (company, board, share capital, the applicant's age,
residency and co-founders, and the applicant's name and email) is not kept
in the process engine. Opening the service starts the case empty; confirming
the first form writes the application into the case record
[`business-applications`](data/business-applications.md) in the domain
registry, and the engine reads back only the facts it routes on.

## Flow

Ids are kebab-case; the BPMN id is the kind's prefix (`Task_`, `Gateway_`,
`SubProcess_`, `EndEvent_`) plus the id in PascalCase, unless `id=` names
it. A service task without `async` runs in the transaction of the step
before it: the B-card, its link's token and the fee invoice are transient
values (see Process variables) that must not cross a transaction.

```
start              Registration started                                     initiator=initiator id=StartEvent_1
service-task       record-applicant "Record the applicant"                  (see service-tasks/record-applicant.md)
user-task          submit-business-details "Submit OÜ founding details"     form=business-details role=initiator consent=founder
service-task       load-application-facts "Load application facts"  async   (see service-tasks/load-application-facts.md)
gateway-exclusive  has-pending-aoa "New Articles of Association?"           default=no-new-aoa
service-task       attach-aoa-document "Attach Articles of Association"  async  (see service-tasks/attach-aoa-document.md)
gateway-exclusive  needs-signatures "Co-founder signatures needed?"         default=has-co-founders
service-task       send-applicant-tracking-email "Send applicant tracking email"  async  (see service-tasks/send-founder-tracking-email.md)
subprocess-multi   founder-signatures "Co-founder signatures"               over=additionalFounders as=founder sequential=false until=${rejectedByFounder == true}
  service-task     send-founder-signing-email "Send co-founder signing email"  async  (see service-tasks/send-founder-signing-email.md)
  receive-task     founder-signature "Wait for co-founder signature"        message=FounderSignature correlate=partyId from=${founder.prop('partyId').stringValue()} id=ReceiveTask_FounderSignature
end-subprocess     founder-signatures
gateway-exclusive  all-signed "Anyone rejected?"                            default=all-signed
receive-task       wait-submit-to-register "Wait for submit-to-register"    message=SubmitToRegister
business-rule-task auto-decide "Auto-approval policy"                       decision=business-auto-approval result=autoDecision
gateway-exclusive  auto-approval "Auto-approve?"                            default=needs-review
user-task          review-business-registration "Business Register review"  form=review-business-registration group=civil-servant
gateway-exclusive  decision "Decision?"                                     default=sent-back
gateway-exclusive  has-applicant-email "Has applicant email?"               default=no-email id=Gateway_SendApprovalEmail
service-task       quote-fee "Quote state fee"  async                       (see service-tasks/quote-business-state-fee.md)
service-task       record-fee "Record the fee"  async                       (see service-tasks/record-fee.md)
service-task       generate-fee-invoice-pdf "Generate state fee invoice"  async  (see service-tasks/generate-business-fee-invoice-pdf.md)
service-task       store-fee-invoice-pdf "Store fee invoice"                (see service-tasks/store-business-fee-invoice-pdf.md)
service-task       send-approval-email "Send approval email"                (see service-tasks/send-business-approval-email.md)
receive-task       wait-for-payment "Wait for state fee payment"            message=PaymentReceived
gateway-exclusive  before-bcard "(merge)"
service-task       issue-certificate "Issue the certificate"  async        (see service-tasks/issue-certificate.md)
service-task       generate-bcard-pdf "Generate B-card extract"             (see service-tasks/generate-bcard-pdf.md)
service-task       store-bcard-pdf "Store B-card extract"                   (see service-tasks/store-bcard-pdf.md)
service-task       record-outcome "Record the outcome"  async               (see service-tasks/record-outcome.md)
gateway-exclusive  certificate-email "Has applicant email?"                 default=no-certificate-email
service-task       send-certificate-email "Send certificate email"  async      (see service-tasks/send-certificate-email.md)
service-task       send-back-email "Send sent-back email"  async            (see service-tasks/send-business-sendback-email.md)
end                approved "OÜ entered in Business Register"

flow               start -> record-applicant
flow               record-applicant -> submit-business-details
flow               submit-business-details -> load-application-facts
flow               load-application-facts -> has-pending-aoa
flow               has-pending-aoa -> attach-aoa-document          label="yes" if=${execution.hasVariable("pendingAoaDocument") and execution.getVariable("pendingAoaDocument") != null}
flow               has-pending-aoa -> needs-signatures             label="no" id=no-new-aoa
flow               attach-aoa-document -> needs-signatures
flow               needs-signatures -> auto-decide                 label="sole founder" if=${additionalFounders.elements().isEmpty()}
flow               needs-signatures -> send-applicant-tracking-email  label="has co-founders" id=has-co-founders
flow               send-applicant-tracking-email -> founder-signatures
  flow             start -> send-founder-signing-email
  flow             send-founder-signing-email -> founder-signature
  flow             founder-signature -> end
flow               founder-signatures -> all-signed
flow               all-signed -> send-back-email                   label="rejected" if=${rejectedByFounder == true}
flow               all-signed -> wait-submit-to-register           label="all signed" id=all-signed
flow               wait-submit-to-register -> auto-decide
flow               auto-decide -> auto-approval
flow               auto-approval -> has-applicant-email            label="auto-approved" if=${autoDecision == "approve"}
flow               auto-approval -> review-business-registration   label="needs review" id=needs-review
flow               review-business-registration -> decision
flow               decision -> has-applicant-email                 label="approved" if=${decision == "approve"}
flow               decision -> send-back-email                     label="sent back" id=sent-back
flow               has-applicant-email -> quote-fee                label="valid email" if=${applicantHasEmail}
flow               has-applicant-email -> before-bcard             id=no-email
flow               quote-fee -> record-fee
flow               record-fee -> generate-fee-invoice-pdf
flow               generate-fee-invoice-pdf -> store-fee-invoice-pdf
flow               store-fee-invoice-pdf -> send-approval-email
flow               send-approval-email -> wait-for-payment
flow               wait-for-payment -> before-bcard
flow               before-bcard -> issue-certificate
flow               issue-certificate -> generate-bcard-pdf
flow               generate-bcard-pdf -> store-bcard-pdf
flow               store-bcard-pdf -> record-outcome
flow               record-outcome -> certificate-email
flow               certificate-email -> send-certificate-email      label="valid email" if=${applicantHasEmail}
flow               certificate-email -> approved                    id=no-certificate-email
flow               send-certificate-email -> approved
flow               send-back-email -> submit-business-details
```

`consent=founder` on the applicant task adds the `ConsentPartiesListener`
of [`consent.md`](consent.md) on complete; because the parties live in the
case record, it gets `partiesFromRecord` and only resets the confirmations,
the consent round and the flags. The parties fact `additionalFounders` that
the subprocess loops over comes from `load-application-facts`.

## Forms

| Form id | BPMN task | Audience | Spec |
|---|---|---|---|
| `business-details` | `Task_SubmitBusinessDetails` | initiator | [`forms/business-details.md`](forms/business-details.md) |
| `review-business-registration` | `Task_ReviewBusinessRegistration` | `civil-servant` group | [`forms/review-business-registration.md`](forms/review-business-registration.md) |

## Service tasks

One spec per BPMN service task; each gives the request, the payload template and the response mapping. Mail and PDF calls go to the core Patchbay integrations `mail-send` and `pdf-render` at `${patchbayBaseUrl}/api/v1/integrations/<slug>`; backend calls go to `${backendBaseUrl}/api/...`, and the engine adds `X-Internal-Token` on `/api/internal/` itself; the case record and the certificate register (`issue_certificate`) are functions of the domain registry at `${registryBaseUrl}/rpc/`, where the engine adds its registry token. Email bodies and PDFs are hand-designed pack documents under `cib7/src/main/resources/documents/`, which the payload templates only wrap.

| BPMN task | Name | Kind | Spec |
|---|---|---|---|
| `Task_RecordApplicant` | Record the applicant | case record (domain registry) | [`service-tasks/record-applicant.md`](service-tasks/record-applicant.md) |
| `Task_LoadApplicationFacts` | Load application facts | case record (domain registry) | [`service-tasks/load-application-facts.md`](service-tasks/load-application-facts.md) |
| `Task_RecordFee` | Record the fee | case record (domain registry) | [`service-tasks/record-fee.md`](service-tasks/record-fee.md) |
| `Task_RecordOutcome` | Record the outcome | case record (domain registry) | [`service-tasks/record-outcome.md`](service-tasks/record-outcome.md) |
| `Task_AttachAoaDocument` | Attach Articles of Association | case document (backend) | [`service-tasks/attach-aoa-document.md`](service-tasks/attach-aoa-document.md) |
| `Task_IssueCertificate` | Issue the certificate | certificate register (domain registry) | [`service-tasks/issue-certificate.md`](service-tasks/issue-certificate.md) |
| `Task_GenerateBcardPdf` | Generate B-card extract | PDF (`pdf-render`) | [`service-tasks/generate-bcard-pdf.md`](service-tasks/generate-bcard-pdf.md) |
| `Task_GenerateFeeInvoicePdf` | Generate state fee invoice | PDF (`pdf-render`) | [`service-tasks/generate-business-fee-invoice-pdf.md`](service-tasks/generate-business-fee-invoice-pdf.md) |
| `Task_QuoteFee` | Quote state fee | fee quote (backend) | [`service-tasks/quote-business-state-fee.md`](service-tasks/quote-business-state-fee.md) |
| `Task_SendApprovalEmail` | Send approval email | email (`mail-send`) | [`service-tasks/send-business-approval-email.md`](service-tasks/send-business-approval-email.md) |
| `Task_SendCertificateEmail` | Send certificate email | email (`mail-send`) | [`service-tasks/send-certificate-email.md`](service-tasks/send-certificate-email.md) |
| `Task_SendBackEmail` | Send sent-back email | email (`mail-send`) | [`service-tasks/send-business-sendback-email.md`](service-tasks/send-business-sendback-email.md) |
| `Task_SendFounderSigningEmail` | Send co-founder signing email | email (`mail-send`) | [`service-tasks/send-founder-signing-email.md`](service-tasks/send-founder-signing-email.md) |
| `Task_SendApplicantTrackingEmail` | Send applicant tracking email | email (`mail-send`) | [`service-tasks/send-founder-tracking-email.md`](service-tasks/send-founder-tracking-email.md) |
| `Task_StoreBcardPdf` | Store B-card extract | case document (backend) | [`service-tasks/store-bcard-pdf.md`](service-tasks/store-bcard-pdf.md) |
| `Task_StoreFeeInvoicePdf` | Store fee invoice | case document (backend) | [`service-tasks/store-business-fee-invoice-pdf.md`](service-tasks/store-business-fee-invoice-pdf.md) |

## Decisions

| BPMN task | DMN | Spec |
|---|---|---|
| `Task_AutoDecide` | `business-auto-approval` | [`decisions/business-auto-approval.md`](decisions/business-auto-approval.md) |

## Case record

The application lives in the case record
[`business-applications`](data/business-applications.md), keyed by the
case's process instance id. `business-details` writes its form fields
through the backend; `Task_RecordApplicant` writes the applicant's name and
email from the account (or the assisted case's person); `Task_RecordFee` and
`Task_RecordOutcome` write the fee and the outcome. The review form, the
co-founder page, the emails and the PDFs read it. No field of it is a
process variable; the engine holds only the facts below.

## Process variables

| Variable | Set by | Type | Notes |
|---|---|---|---|
| `initiator` | start event | String | Login of the applicant who started the case. |
| `caseRecordId` | `Task_RecordApplicant`, `Task_LoadApplicationFacts`, `Task_RecordFee`, `Task_RecordOutcome` | String | The record's key as the registry answered it (the process instance id); read only so that a failed registry call is an incident. |
| `shareCapital` | `Task_LoadApplicationFacts` (fact) | Double | Share capital in EUR, from the record. Used by the auto-approval DMN. |
| `applicantAdult` | `Task_LoadApplicationFacts` (fact) | Boolean | Whether the applicant's age is at least 18; the age itself stays in the record. Used by the auto-approval DMN. |
| `applicantResidency` | `Task_LoadApplicationFacts` (fact) | String | `"citizen"`, `"e-resident"` or `"foreign"`; `"citizen"` when the record has none (MCP path). Used by the auto-approval DMN. |
| `applicantHasEmail` | `Task_LoadApplicationFacts` (fact) | Boolean | Whether the record's applicant email is an address. Routes `Gateway_SendApprovalEmail` and `Gateway_CertificateEmail`. |
| `additionalFounders` | `Task_LoadApplicationFacts` (fact) | Json (Spin list) | `[{partyId}]` only (`p1`, `p2`, ... as the record assigned them); names and emails stay in the record. Always set (an empty list for a sole founder). Drives the signing subprocess. |
| `autoDecision` | `Task_AutoDecide` (DMN) | String | `"approve"` or `"review"`. |
| `decision` | `Task_ReviewBusinessRegistration` | String | `"approve"` or `"sendback"`. |
| `sendBackReason` | `Task_ReviewBusinessRegistration` | String | Reason for the loop-back. The applicant sees this as a banner above the form on resubmit; the React form clears it on next submit so a future cycle starts clean. |
| `pendingAoaDocument` | `Task_SubmitBusinessDetails` | Json | `{pendingKey, filename, contentType}` of a fresh Articles of Association upload, or `null` when the earlier one is kept. |
| `aoaDocumentAttachmentId` | `Task_AttachAoaDocument` | String | The stored Articles of Association. |
| `stateFee`, `stateFeeCurrency`, `stateFeeVersion` | `Task_QuoteFee` | Double, String, String | The fee the checkout will charge, and the fee rule's version. |
| `feeInvoicePdfBytes`, `feeInvoicePdfFilename` | `Task_GenerateFeeInvoicePdf` | transient byte[], transient String | Live only in the transaction that stores and mails the invoice; never written to the database. |
| `feeInvoicePdfAttachmentId` | `Task_StoreFeeInvoicePdf` | String | The stored invoice. |
| `certificateToken` | `Task_IssueCertificate` | transient String | The secret part of the certificate's public link. Lives only in the transaction that renders and stores the certificate; read by its document. |
| `certificateNumber`, `certificateIssuedOn` | `Task_IssueCertificate` | String, String | The registration code and the issue date (`YYYY-MM-DD`), as the certificate register answered them. Printed on the certificate; the number is also named in the certificate email. |
| `bcardPdfBytes`, `bcardPdfFilename` | `Task_GenerateBcardPdf` | transient byte[], transient String | Live only in the transaction that stores the B-card. |
| `bcardPdfAttachmentId` | `Task_StoreBcardPdf` | String | The stored B-card extract. |
| `consentRound` | `ConsentPartiesListener` | Long | Replaced on every submission (epoch milliseconds). Signed into every signing link; links from an earlier round get 404. |
| `founderSignatures` | `ConsentPartiesListener` + `ConsentController (founder)` | Json (Spin map) | `{<partyId>: {status, signedAt, reason?}}`. Reset on every submission to the applicant (`"applicant"`) pre-set to `"approved"`. |
| `rejectedByFounder`, `sentToRegister` | `ConsentPartiesListener` (reset to false) + `ConsentController (founder)` / `SubmitToRegister` correlation | Boolean | Drive the subprocess completion condition, the gateway after it and the public status page. |
| `paymentReceived`, `paymentReference`, `paidAmount` | `PaymentReceived` correlation (signed provider callback) | Boolean, String, Double | Written only by the backend's payment callback after the provider signature and amount check. |

## Co-founder signatures and payment

When the record lists co-founders, the engine emails the applicant a
tracking link and each co-founder a signing link
(`templates/founder-tracking-email.json.ftl`,
`templates/founder-signing-email.json.ftl`). Each link is
`${frontendBaseUrl}/consent/founder/${links.consent(execution, "founder", partyId)}`: a
capability token the `links` bean (`CapabilityLinks`) signs over the case,
the party, the consent round and a 14-day expiry. Nothing stores it. The
public `/api/public/consent/founder/{token}` endpoints act only for the
party and case the verified token names, and their status shows the other
founders' names and states, never their email or link
(docs/security.md rule 3).

The status also carries what the founder is signing, read from the case
record: `companyName`, `shareCapital`, the board members by name (personal
codes are left out of this unauthenticated page) and the Articles of
Association file name. The co-founders' names come from the record's
`additionalFounders`, matched by `partyId`.
`GET /api/public/consent/founder/{token}/documents/articles/download-url` returns a
60-second presigned GET for the articles. It resolves the document from the
token's case via `aoaDocumentAttachmentId` and serves it only when that
document belongs to the same case and has category
`founder-articles-of-association`.

| Receive task | Message | Correlation | Triggered by |
|---|---|---|---|
| `ReceiveTask_FounderSignature` (in subprocess) | `FounderSignature` | local `partyId` (from `founder.partyId`) | `POST /api/public/consent/founder/{token}` |
| `Task_WaitSubmitToRegister` | `SubmitToRegister` | `processInstanceId` | `POST /api/public/consent/founder/{token}/send` |
| `Task_WaitForPayment` | `PaymentReceived` | `processInstanceId` | The payment provider's signed callback `POST /api/public/payments/callback` (docs/security.md rule 4), after the applicant pays from `/pay/{token}` |

The approval email's pay link is `${frontendBaseUrl}/pay/${links.payment(execution)}`
(30-day expiry). The fee (EUR 265) is computed by the backend; the
callback must report exactly that amount.

## Documents

The document categories this service files (see the vehicle registration
README for the rules). Generated into
`document-service/src/main/resources/documents.json`;
the name of the issued certificate becomes `certificates.businessRegistration`
in the `catalog` texts.

| Category | By | Label (en / ar / es) |
|---|---|---|
| `founder-articles-of-association` | applicant | Articles of Association / عقد التأسيس / Estatutos sociales |
| `generated-business-fee-invoice` | system | State fee invoice / فاتورة الرسوم الحكومية / Factura de la tarifa estatal |
| `generated-certificate` | system (core) | B-card extract / مستخرج بطاقة الشركة (B-kaart) / Extracto de la tarjeta B |

## State fee

What the applicant pays after approval. Generated into the pack's
`backend/payment/business-registration.yaml`; the backend computes the fee
from it for the checkout, the provider callback and the engine's quote
([`quote-business-state-fee`](service-tasks/quote-business-state-fee.md)).

| Item | Value |
|---|---|
| Fee name | OÜ registration state fee |
| Recipient | Äriregister (Justiitsministeerium) |
| Currency | EUR |
| Amount | 265 flat |
| Version | 2026-01 |

### Fee examples

Run through the backend's fee code by the core's pack checks
(`FeeExamplesTest`).

| Amount |
|---|
| `265` |

## Flow scenarios

Run on the deployed process by the core's pack checks (`FlowScenariosTest`),
with the job executor off: a case stops at its first asynchronous step, so
these cover the routing (gateways, decisions, listeners), not the
integrations; the last two run the jobs, with every call answered by a stub.

### Scenario: a sole founder completed with only the MCP fields

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_business_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    }
  },
  "steps": [
    {
      "expectTask": "Task_SubmitBusinessDetails"
    },
    {
      "complete": "Task_SubmitBusinessDetails",
      "variables": {},
      "record": {
        "caseId": "stub",
        "shareCapital": 2500.0,
        "applicantAdult": true,
        "applicantResidency": "citizen",
        "applicantHasEmail": false,
        "additionalFounders": []
      }
    },
    {
      "expectVariables": {
        "applicantAdult": true,
        "applicantResidency": "citizen",
        "autoDecision": "review"
      }
    },
    {
      "expectTask": "Task_ReviewBusinessRegistration"
    }
  ]
}
```

The MCP surface sends no `additionalFounders` and no `applicantResidency`,
so the record's facts are an empty party list and the residency default
`citizen`; the case must still reach a decision (in demo mode `review`).
The completion carries no application data at all: the engine reads the
facts from the record.

### Scenario: the B-card extract is issued, rendered and stored

`certificateToken` is transient, so the ended case's history does not hold it.

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_business_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    },
    "POST /rpc/get_business_applications": {
      "status": 200,
      "body": {
        "caseId": "stub",
        "companyName": "Näidis OÜ",
        "shareCapital": 2500,
        "applicantFirstName": "Frida",
        "applicantLastName": "Asutaja",
        "boardMembers": [],
        "additionalFounders": []
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitBusinessDetails",
      "variables": {},
      "record": {
        "caseId": "stub",
        "shareCapital": 2500.0,
        "applicantAdult": true,
        "applicantResidency": "citizen",
        "applicantHasEmail": false,
        "additionalFounders": []
      }
    },
    {
      "complete": "Task_ReviewBusinessRegistration",
      "variables": {
        "decision": "approve"
      }
    },
    {
      "runJobs": true
    },
    {
      "expectEnded": "EndEvent_Approved"
    },
    {
      "expectCalls": {
        "POST /rpc/issue_certificate": 1,
        "POST /api/v1/integrations/pdf-render": 1,
        "POST /api/internal/documents/server-upload": 1,
        "POST /api/v1/integrations/mail-send": 0
      }
    },
    {
      "expectVariables": {
        "certificateIssuedOn": "2026-01-31",
        "certificateToken": null
      }
    }
  ]
}
```

### Scenario: an applicant with an email address is told that the certificate is ready

The first email is the state fee invoice, the second the certificate email.

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_business_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    },
    "POST /rpc/get_business_applications": {
      "status": 200,
      "body": {
        "caseId": "stub",
        "companyName": "Näidis OÜ",
        "shareCapital": 2500,
        "applicantFirstName": "Frida",
        "applicantLastName": "Asutaja",
        "boardMembers": [],
        "additionalFounders": [],
        "applicantEmail": "frida@example.com"
      }
    },
    "GET /api/internal/payments/quote/*": {
      "status": 200,
      "body": {
        "amount": 265,
        "currency": "EUR",
        "version": "2026-01"
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitBusinessDetails",
      "variables": {},
      "record": {
        "caseId": "stub",
        "shareCapital": 2500.0,
        "applicantAdult": true,
        "applicantResidency": "citizen",
        "applicantHasEmail": true,
        "additionalFounders": []
      }
    },
    {
      "complete": "Task_ReviewBusinessRegistration",
      "variables": {
        "decision": "approve"
      }
    },
    {
      "runJobs": true
    },
    {
      "expectWaitingAt": "Task_WaitForPayment"
    },
    {
      "expectCalls": {
        "POST /api/v1/integrations/mail-send": 1
      }
    },
    {
      "message": "PaymentReceived",
      "variables": {
        "paymentReceived": true,
        "paymentReference": "ref-1",
        "paidAmount": 265.0
      }
    },
    {
      "runJobs": true
    },
    {
      "expectEnded": "EndEvent_Approved"
    },
    {
      "expectCalls": {
        "POST /rpc/issue_certificate": 1,
        "POST /api/v1/integrations/pdf-render": 2,
        "POST /api/internal/documents/server-upload": 2,
        "POST /api/v1/integrations/mail-send": 2
      }
    },
    {
      "expectVariables": {
        "certificateIssuedOn": "2026-01-31",
        "certificateToken": null
      }
    }
  ]
}
```

## Variable write policy

The variables a client (SPA, MCP agent) may write, per start and per form.
`/service-builder` generates
`cib7/src/main/resources/processes/business-registration/variable-policy.json` from this
table and `VariableWritePolicyFilter` refuses anything else with 403
(docs/security.md rule 2). Everything not listed here is system-owned.

| Start / form | Client may write | Notes |
|---|---|---|
| start | none | The case starts empty, from the SPA and from MCP alike. |
| `business-details` | `pendingAoaDocument`, `sendBackReason` | Record-backed: the form's record fields (`companyName`, `shareCapital`, `boardMembers`, `applicantAge`, `applicantResidency`, `additionalFounders`) go to the case record through the backend, and its identity fields (`applicantFirstName`, `applicantLastName`, `applicantEmail`) are checked against the record and never written. `sendBackReason` is only cleared. SPA-only (not offered over MCP): the identity fields, `applicantResidency`, `additionalFounders`, `pendingAoaDocument`. |
| `review-business-registration` | `decision`, `sendBackReason` | The reviewer's decision; never on the applicant form. |

There is no **Identity** line: the applicant's name and email are written
into the case record by `Task_RecordApplicant`, not into variables.

System-owned: `initiator`, the facts of `Task_LoadApplicationFacts`,
`founderSignatures`, `rejectedByFounder`, `sentToRegister`, consent round,
`autoDecision`, `caseRecordId`, fee, PDF and attachment variables,
`certificateToken`, `certificateNumber` and `certificateIssuedOn`.

## Roles and authorization

- **Applicant** — Keycloak group `applicant` (engine sees `applicant`, no
  leading slash; see project memory on cibseven-keycloak group-path
  stripping). Owns `Task_SubmitBusinessDetails` via
  `camunda:assignee="${initiator}"`.
- **Civil servant** — Keycloak group `civil-servant`. Owns
  `Task_ReviewBusinessRegistration` via `candidateGroups="civil-servant"`.

`AuthorizationBootstrap.java` grants the applicant group READ +
CREATE_INSTANCE + READ_INSTANCE + READ_HISTORY + UPDATE_INSTANCE +
READ_TASK + UPDATE_TASK on the `businessRegistration` definition (same
shape as the `vehicleRegistration` grants — extend the bootstrap to cover
both, or widen to `ProcessDefinition:*` as captured in eng-review T9).

## Known trade-offs

- **Personal-code validation is loose.** The form enforces 11 digits but
  does not implement the Estonian personal-code checksum. A real
  registration would call out to the population registry; the POC accepts
  any 11-digit string.
- **Share-capital floor is hard-coded at €2500.** The actual Estonian
  minimum was relaxed in 2023 but the POC keeps the historical floor for
  demo clarity (auto-approve vs review story).
- **No registry-code allocation.** Real OÜ registration assigns a
  state-issued 8-digit registry code. The POC skips this: the registration
  code on the B-card is made from the process instance id.
- **Issuing, rendering and storing the B-card share one transaction.** A
  failure in any of them runs all three again. The register returns the same
  entry, and nothing of the certificate's link is kept in the engine. The
  price is that an entry can exist for a moment before its PDF is stored.
- **Send-back loop reuses the same applicant task.** The form must accept
  both first-submit and resubmit modes — banner with the reason on
  resubmit, cleared on next submit. Same pattern as vehicle-registration.

## LLM guidance

The applicant interacts with this service primarily through MCP (Claude
Desktop / Cursor / Codex). Notes for the assistant:

- If the user gives a company name without the "OÜ" suffix, ask whether to
  append it before calling start_process — the form rejects names without
  it and the user is more annoyed by an Ajv error than by one clarifying
  question.
- If the user gives share capital below 2500, ask whether they meant a
  different company form (sole proprietorship, MTÜ non-profit) — for OÜ
  the 2500 minimum is the floor.
- Call start_process with no variables: the case starts empty and the
  first task, `business-details`, collects everything. Then call
  complete_task on it with the company name, board members, share capital
  and the applicant's age. The applicant's name and email come from their
  account; do not ask for them.
- Earlier cases' company names, board members and ages are not in
  query_user_history any more (the application lives in the case record),
  so ask the applicant for them.
- Status `running` with `Review business registration` open is normal and
  typical in production takes 1–2 business days. In this POC the reviewer
  (Homer) usually acts immediately; don't tell the user the process is
  stuck unless `list_my_processes` shows no recent state change for a
  while.
- The send-back loop is recoverable. If `query_user_history('sendBackReason')`
  returns a value for a running instance, surface it to the user and offer
  to correct the previous submission rather than starting from scratch.

## Flow diagram

The block below is generated from the BPMN by
[`scripts/bpmn-to-mermaid.mjs`](../../../../scripts/bpmn-to-mermaid.mjs).
Do not edit between the markers — run the script to refresh:

```sh
cd scripts
node bpmn-to-mermaid.mjs \
  ../cib7/src/main/resources/processes/business-registration/business-registration.bpmn \
  --out ../docs/business/services/business-registration/README.md
```

<!-- bpmn-diagram:start -->
```mermaid
flowchart LR
  %% Estonian OÜ Registration
  StartEvent_1(("Registration started"))
  Task_RecordApplicant[["🔌 Record the applicant"]]
  Task_LoadApplicationFacts[["🔌 Load application facts"]]
  Task_AttachAoaDocument[["🔌 Attach Articles of Association"]]
  Task_SendApplicantTrackingEmail[["🔌 Send applicant tracking email"]]
  Task_QuoteFee[["🔌 Quote state fee"]]
  Task_RecordFee[["🔌 Record the fee"]]
  Task_GenerateFeeInvoicePdf[["🔌 Generate state fee invoice"]]
  Task_StoreFeeInvoicePdf[["🔌 Store fee invoice"]]
  Task_SendApprovalEmail[["🔌 Send approval email"]]
  Task_IssueCertificate[["🔌 Issue the certificate"]]
  Task_GenerateBcardPdf[["🔌 Generate B-card extract"]]
  Task_StoreBcardPdf[["🔌 Store B-card extract"]]
  Task_RecordOutcome[["🔌 Record the outcome"]]
  Task_SendCertificateEmail[["🔌 Send certificate email"]]
  Task_SendBackEmail[["🔌 Send sent-back email"]]
  Task_SubmitBusinessDetails["👤 Submit OÜ founding details"]
  Task_ReviewBusinessRegistration["👤 Business Register review"]
  Gateway_HasPendingAoa{"New Articles of Association?"}
  Gateway_NeedsSignatures{"Co-founder signatures needed?"}
  Gateway_AllSigned{"Anyone rejected?"}
  Gateway_AutoApproval{"Auto-approve?"}
  Gateway_Decision{"Decision?"}
  Gateway_SendApprovalEmail{"Has applicant email?"}
  Gateway_BeforeBcard{"(merge)"}
  Gateway_CertificateEmail{"Has applicant email?"}
  SubProcess_FounderSignatures[["⊞ Co-founder signatures"]]
  Task_WaitSubmitToRegister[["📥 Wait for submit-to-register"]]
  Task_WaitForPayment[["📥 Wait for state fee payment"]]
  Task_AutoDecide[/"📋 Auto-approval policy"/]
  EndEvent_Approved((("OÜ entered in Business Register")))
  Task_RecordApplicant --> Task_SubmitBusinessDetails
  Task_SubmitBusinessDetails --> Task_LoadApplicationFacts
  Task_LoadApplicationFacts --> Gateway_HasPendingAoa
  Gateway_HasPendingAoa -- "yes" --> Task_AttachAoaDocument
  Gateway_HasPendingAoa -. "no (default)" .-> Gateway_NeedsSignatures
  Task_AttachAoaDocument --> Gateway_NeedsSignatures
  Gateway_NeedsSignatures -- "sole founder" --> Task_AutoDecide
  Gateway_NeedsSignatures -. "has co-founders (default)" .-> Task_SendApplicantTrackingEmail
  Task_SendApplicantTrackingEmail --> SubProcess_FounderSignatures
  SubProcess_FounderSignatures --> Gateway_AllSigned
  Gateway_AllSigned -- "rejected" --> Task_SendBackEmail
  Gateway_AllSigned -. "all signed (default)" .-> Task_WaitSubmitToRegister
  Task_WaitSubmitToRegister --> Task_AutoDecide
  Gateway_SendApprovalEmail -- "valid email" --> Task_QuoteFee
  Gateway_SendApprovalEmail -. "default" .-> Gateway_BeforeBcard
  Task_QuoteFee --> Task_RecordFee
  Task_RecordFee --> Task_GenerateFeeInvoicePdf
  Task_GenerateFeeInvoicePdf --> Task_StoreFeeInvoicePdf
  Task_StoreFeeInvoicePdf --> Task_SendApprovalEmail
  Task_SendApprovalEmail --> Task_WaitForPayment
  Task_WaitForPayment --> Gateway_BeforeBcard
  Gateway_BeforeBcard --> Task_IssueCertificate
  Task_IssueCertificate --> Task_GenerateBcardPdf
  Task_GenerateBcardPdf --> Task_StoreBcardPdf
  Task_StoreBcardPdf --> Task_RecordOutcome
  Task_RecordOutcome --> Gateway_CertificateEmail
  Gateway_CertificateEmail -- "valid email" --> Task_SendCertificateEmail
  Gateway_CertificateEmail -. "default" .-> EndEvent_Approved
  Task_SendCertificateEmail --> EndEvent_Approved
  StartEvent_1 --> Task_RecordApplicant
  Task_AutoDecide --> Gateway_AutoApproval
  Gateway_AutoApproval -- "auto-approved" --> Gateway_SendApprovalEmail
  Gateway_AutoApproval -. "needs review (default)" .-> Task_ReviewBusinessRegistration
  Task_ReviewBusinessRegistration --> Gateway_Decision
  Gateway_Decision -- "approved" --> Gateway_SendApprovalEmail
  Gateway_Decision -. "sent back (default)" .-> Task_SendBackEmail
  Task_SendBackEmail --> Task_SubmitBusinessDetails
```
<!-- bpmn-diagram:end -->

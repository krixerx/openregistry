# Vehicle Registration

**Status:** active (POC)
**Process key:** `vehicleRegistration`
**BPMN:** [`cib7/src/main/resources/processes/vehicle-registration/vehicle-registration.bpmn`](../../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-registration.bpmn)
**DMN:** [`cib7/src/main/resources/processes/vehicle-registration/vehicle-auto-approval.dmn`](../../../../cib7/src/main/resources/processes/vehicle-registration/vehicle-auto-approval.dmn)

**When to read this:** before changing the vehicle-registration flow, its forms,
or its integrations. Cross-cutting topics (platform architecture, engine config,
form contract) live in [`docs/architecture.md`](../../../../docs/architecture.md),
[`docs/cib7.md`](../../../../docs/cib7.md), [`docs/frontend.md`](../../../../docs/frontend.md),
and [`docs/human-role-react-forms-spec.md`](../../../../docs/human-role-react-forms-spec.md).

## Catalog

How the services page and the payment page present the service. Generated
into the pack's `frontend/catalog.json` and `frontend/locales/<lang>/catalog.json`.

| Item | Value |
|---|---|
| Category | `travel` |
| Summary | en: Register a vehicle from the national catalog. · ar: سجّل مركبة من الدليل الوطني. · es: Registre un vehículo del catálogo nacional. |
| Fee name | en: Vehicle registration state fee · ar: الرسوم الحكومية لتسجيل المركبة · es: Tarifa estatal de registro del vehículo |
| Issuer | `transport-authority`, tone `primary`: name Transpordiamet (every language); sub en: Estonian Transport Authority · ar: هيئة النقل الإستونية · es: Autoridad de Transporte de Estonia |

Display names (process, task and activity `name=` in the BPMN) are
translated in the pack's `names` namespace; see the service-builder
skill §8.1.

## What this service does

An applicant submits personal details and optionally a list of co-owners.
When co-owners are listed, the engine emails each one a signed capability
link to a public confirmation page; every co-owner has to approve before the case
can proceed. Once all co-owners have signed, any owner can click "Send to
process" to forward the case to the engine — at which point it follows
the original path: fetch a price from an external API, run a DMN decision
to see whether the case auto-approves, and otherwise route to a civil
servant for review. The civil servant can approve or send the case back
for corrections (which loops to the applicant). On approval, the applicant
is emailed if they provided a valid address, and again when the certificate
is ready. A rejection from any co-owner
also loops the case back to the applicant, with the rejection reason.

## Flow

Ids are kebab-case; the BPMN id is the kind's prefix (`Task_`, `Gateway_`,
`SubProcess_`, `EndEvent_`) plus the id in PascalCase, unless `id=` names
it. A service task without `async` runs in the transaction of the step
before it: the fee invoice, the certificate and its link's token are
transient values (see Process variables) that must not cross a transaction.

```
start              Registration started                                     initiator=initiator id=StartEvent_1
service-task       record-owner "Record the owner"                          (see service-tasks/record-owner.md)
user-task          submit-details "Submit owner & vehicle details"          form=owner-vehicle role=initiator consent=owner
service-task       load-application-facts "Load application facts"  async   (see service-tasks/load-application-facts.md)
gateway-exclusive  has-pending-upload "New ID document?"                    default=no-new-id-document
service-task       attach-id-document "Attach owner ID document"  async     (see service-tasks/attach-id-document.md)
gateway-exclusive  needs-confirmation "Co-owner signatures needed?"         default=has-co-owners
service-task       send-applicant-tracking-email "Send owner tracking email"  async  (see service-tasks/send-owner-tracking-email.md)
subprocess-multi   owner-confirmations "Co-owner signatures"                over=additionalOwners as=owner sequential=false until=${rejectedByOwner == true}
  service-task     send-owner-confirm-email "Send co-owner signing email"  async  (see service-tasks/send-owner-signing-email.md)
  receive-task     owner-confirmation "Wait for owner confirmation"         message=OwnerConfirmation correlate=partyId from=${owner.prop('partyId').stringValue()} id=ReceiveTask_OwnerConfirmation
end-subprocess     owner-confirmations
gateway-exclusive  all-confirmed "Anyone rejected?"                         default=all-confirmed
receive-task       wait-send-to-process "Wait for owner to submit"          message=SendToProcess
service-task       get-price "Look up vehicle in registry"  async           (see service-tasks/look-up-vehicle.md)
business-rule-task auto-decide "Auto-approval policy"                       decision=vehicle-auto-approval result=autoDecision
gateway-exclusive  auto-approval "Auto-approve?"                            default=needs-review
user-task          review "Transport Authority review"                      form=vehicle-review group=civil-servant
boundary-timer     review-reminder "Every 2 min"                            attached-to=review non-interrupting cycle=R/PT2M id=BoundaryEvent_ReviewReminder
service-task       send-reminder-email "Send reviewer reminder email"  async  (see service-tasks/send-reviewer-reminder-email.md)
end                reminder-sent "Reminder sent"
gateway-exclusive  decision "Decision?"                                     default=sent-back
gateway-exclusive  has-applicant-email "Has applicant email?"               default=no-email id=Gateway_SendApprovalEmail
service-task       quote-fee "Quote state fee"  async                       (see service-tasks/quote-state-fee.md)
service-task       record-fee "Record the fee"  async                       (see service-tasks/record-fee.md)
service-task       generate-pdf "Generate state fee invoice"  async         (see service-tasks/generate-fee-invoice-pdf.md)
service-task       store-approval-pdf "Store fee invoice"                   (see service-tasks/store-fee-invoice-pdf.md)
service-task       send-approval-email "Send state fee invoice email"       (see service-tasks/send-fee-invoice-email.md)
receive-task       wait-for-payment "Wait for state fee payment"            message=PaymentReceived
gateway-exclusive  before-certificate "(merge)"
service-task       issue-certificate "Issue the certificate"  async        (see service-tasks/issue-certificate.md)
service-task       generate-certificate-pdf "Generate vehicle registration certificate"  (see service-tasks/generate-certificate-pdf.md)
service-task       store-certificate-pdf "Store registration certificate"   (see service-tasks/store-certificate-pdf.md)
service-task       record-outcome "Record the outcome"  async               (see service-tasks/record-outcome.md)
gateway-exclusive  certificate-email "Has applicant email?"                 default=no-certificate-email
service-task       send-certificate-email "Send certificate email"  async      (see service-tasks/send-certificate-email.md)
service-task       send-back-email "Send \"sent back\" email"  async        (see service-tasks/send-sendback-email.md)
end                approved "Vehicle registered"

flow               start -> record-owner
flow               record-owner -> submit-details
flow               submit-details -> load-application-facts
flow               load-application-facts -> has-pending-upload
flow               has-pending-upload -> attach-id-document         label="yes" if=${execution.hasVariable("pendingIdDocument") and execution.getVariable("pendingIdDocument") != null}
flow               has-pending-upload -> needs-confirmation         label="no" id=no-new-id-document
flow               attach-id-document -> needs-confirmation
flow               needs-confirmation -> get-price                  label="sole owner" if=${additionalOwners.elements().isEmpty()}
flow               needs-confirmation -> send-applicant-tracking-email  label="has co-owners" id=has-co-owners
flow               send-applicant-tracking-email -> owner-confirmations
  flow             start -> send-owner-confirm-email
  flow             send-owner-confirm-email -> owner-confirmation
  flow             owner-confirmation -> end
flow               owner-confirmations -> all-confirmed
flow               all-confirmed -> send-back-email                 label="rejected" if=${rejectedByOwner == true}
flow               all-confirmed -> wait-send-to-process            label="all confirmed" id=all-confirmed
flow               wait-send-to-process -> get-price
flow               get-price -> auto-decide
flow               auto-decide -> auto-approval
flow               auto-approval -> has-applicant-email             label="auto-approved" if=${autoDecision == "approve"}
flow               auto-approval -> review                          label="needs review" id=needs-review
flow               review-reminder -> send-reminder-email
flow               send-reminder-email -> reminder-sent
flow               review -> decision
flow               decision -> has-applicant-email                  label="approved" if=${decision == "approve"}
flow               decision -> send-back-email                      label="sent back" id=sent-back
flow               has-applicant-email -> quote-fee                 label="valid email" if=${applicantHasEmail}
flow               has-applicant-email -> before-certificate        id=no-email
flow               quote-fee -> record-fee
flow               record-fee -> generate-pdf
flow               generate-pdf -> store-approval-pdf
flow               store-approval-pdf -> send-approval-email
flow               send-approval-email -> wait-for-payment
flow               wait-for-payment -> before-certificate
flow               before-certificate -> issue-certificate
flow               issue-certificate -> generate-certificate-pdf
flow               generate-certificate-pdf -> store-certificate-pdf
flow               store-certificate-pdf -> record-outcome
flow               record-outcome -> certificate-email
flow               certificate-email -> send-certificate-email      label="valid email" if=${applicantHasEmail}
flow               certificate-email -> approved                    id=no-certificate-email
flow               send-certificate-email -> approved
flow               send-back-email -> submit-details
```

The existing BPMN keeps its flow ids (`Flow_HasPendingUpload_Skip`,
`Flow_NeedsConfirmation_TrackingEmail` and so on); a regeneration names the
new ones the same way. `consent=owner` on the owner task adds the
`ConsentPartiesListener` of [`consent.md`](consent.md) on complete; because
the parties live in the case record, it gets `partiesFromRecord` and only
resets the confirmations, the consent round and the flags. The parties fact
`additionalOwners` that the subprocess loops over comes from
`load-application-facts`.

## Flow diagram

The block below is generated from the BPMN by
[`scripts/bpmn-to-mermaid.mjs`](../../../../scripts/bpmn-to-mermaid.mjs).
Do not edit between the markers — run the script to refresh:

```sh
cd scripts
node bpmn-to-mermaid.mjs \
  ../cib7/src/main/resources/processes/vehicle-registration/vehicle-registration.bpmn \
  --out ../docs/business/services/vehicle-registration/README.md
```

Legend: 👤 user task · 🔌 HTTP service task · 📋 DMN business-rule task ·
📥 receive task · ⊞ embedded (sub)process · ⏱ timer ·
diamond = exclusive gateway · dashed edge = default flow or
non-interrupting boundary attachment.

`SubProcess_OwnerConfirmations` is a parallel multi-instance embedded
subprocess; inside each instance the BPMN runs `Send owner confirmation
email` → `Wait for owner confirmation` (receiveTask, message
`OwnerConfirmation` correlated on local `partyId`). The instance count
comes from the `additionalOwners` fact (party ids) at runtime, and the
subprocess completes early as soon as any instance writes
`rejectedByOwner=true` at process scope.

<!-- bpmn-diagram:start -->
```mermaid
flowchart LR
  %% Vehicle Registration
  StartEvent_1(("Registration started"))
  Task_RecordOwner[["🔌 Record the owner"]]
  Task_LoadApplicationFacts[["🔌 Load application facts"]]
  Task_AttachIdDocument[["🔌 Attach owner ID document"]]
  Task_SendApplicantTrackingEmail[["🔌 Send owner tracking email"]]
  Task_GetPrice[["🔌 Look up vehicle in registry"]]
  Task_SendReminderEmail[["🔌 Send reviewer reminder email"]]
  Task_QuoteFee[["🔌 Quote state fee"]]
  Task_RecordFee[["🔌 Record the fee"]]
  Task_GeneratePdf[["🔌 Generate state fee invoice"]]
  Task_StoreApprovalPdf[["🔌 Store fee invoice"]]
  Task_IssueCertificate[["🔌 Issue the certificate"]]
  Task_GenerateCertificatePdf[["🔌 Generate vehicle registration certificate"]]
  Task_StoreCertificatePdf[["🔌 Store registration certificate"]]
  Task_RecordOutcome[["🔌 Record the outcome"]]
  Task_SendCertificateEmail[["🔌 Send certificate email"]]
  Task_SendApprovalEmail[["🔌 Send state fee invoice email"]]
  Task_SendBackEmail[["🔌 Send &quot;sent back&quot; email"]]
  Task_SubmitDetails["👤 Submit owner & vehicle details"]
  Task_Review["👤 Transport Authority review"]
  Gateway_HasPendingUpload{"New ID document?"}
  Gateway_NeedsConfirmation{"Co-owner signatures needed?"}
  Gateway_AllConfirmed{"Anyone rejected?"}
  Gateway_AutoApproval{"Auto-approve?"}
  Gateway_Decision{"Decision?"}
  Gateway_SendApprovalEmail{"Has applicant email?"}
  Gateway_BeforeCertificate{"(merge)"}
  Gateway_CertificateEmail{"Has applicant email?"}
  SubProcess_OwnerConfirmations[["⊞ Co-owner signatures"]]
  Task_WaitSendToProcess[["📥 Wait for owner to submit"]]
  Task_WaitForPayment[["📥 Wait for state fee payment"]]
  Task_AutoDecide[/"📋 Auto-approval policy"/]
  BoundaryEvent_ReviewReminder(("⏱ Every 2 min"))
  EndEvent_ReminderSent((("Reminder sent")))
  EndEvent_Approved((("Vehicle registered")))
  Task_Review -. attached (non-interrupting) .-> BoundaryEvent_ReviewReminder
  StartEvent_1 --> Task_RecordOwner
  Task_RecordOwner --> Task_SubmitDetails
  Task_SubmitDetails --> Task_LoadApplicationFacts
  Task_LoadApplicationFacts --> Gateway_HasPendingUpload
  Gateway_HasPendingUpload -- "yes" --> Task_AttachIdDocument
  Gateway_HasPendingUpload -. "no (default)" .-> Gateway_NeedsConfirmation
  Task_AttachIdDocument --> Gateway_NeedsConfirmation
  Gateway_NeedsConfirmation -- "sole owner" --> Task_GetPrice
  Gateway_NeedsConfirmation -. "has co-owners (default)" .-> Task_SendApplicantTrackingEmail
  Task_SendApplicantTrackingEmail --> SubProcess_OwnerConfirmations
  SubProcess_OwnerConfirmations --> Gateway_AllConfirmed
  Gateway_AllConfirmed -- "rejected" --> Task_SendBackEmail
  Gateway_AllConfirmed -. "all confirmed (default)" .-> Task_WaitSendToProcess
  Task_WaitSendToProcess --> Task_GetPrice
  Task_GetPrice --> Task_AutoDecide
  Task_AutoDecide --> Gateway_AutoApproval
  Gateway_AutoApproval -- "auto-approved" --> Gateway_SendApprovalEmail
  Gateway_AutoApproval -. "needs review (default)" .-> Task_Review
  BoundaryEvent_ReviewReminder --> Task_SendReminderEmail
  Task_SendReminderEmail --> EndEvent_ReminderSent
  Task_Review --> Gateway_Decision
  Gateway_Decision -- "approved" --> Gateway_SendApprovalEmail
  Gateway_SendApprovalEmail -- "valid email" --> Task_QuoteFee
  Task_QuoteFee --> Task_RecordFee
  Task_RecordFee --> Task_GeneratePdf
  Task_GeneratePdf --> Task_StoreApprovalPdf
  Task_StoreApprovalPdf --> Task_SendApprovalEmail
  Gateway_SendApprovalEmail -. "default" .-> Gateway_BeforeCertificate
  Gateway_BeforeCertificate --> Task_IssueCertificate
  Task_IssueCertificate --> Task_GenerateCertificatePdf
  Task_GenerateCertificatePdf --> Task_StoreCertificatePdf
  Task_StoreCertificatePdf --> Task_RecordOutcome
  Task_RecordOutcome --> Gateway_CertificateEmail
  Gateway_CertificateEmail -- "valid email" --> Task_SendCertificateEmail
  Gateway_CertificateEmail -. "default" .-> EndEvent_Approved
  Task_SendCertificateEmail --> EndEvent_Approved
  Task_SendApprovalEmail --> Task_WaitForPayment
  Task_WaitForPayment --> Gateway_BeforeCertificate
  Gateway_Decision -. "sent back (default)" .-> Task_SendBackEmail
  Task_SendBackEmail --> Task_SubmitDetails
```
<!-- bpmn-diagram:end -->

## Forms

| Form id | BPMN task | Audience | Spec |
|---|---|---|---|
| `owner-vehicle` | `Task_SubmitDetails` | applicant (initiator) | [`forms/owner-vehicle.md`](forms/owner-vehicle.md) |
| `vehicle-review` | `Task_Review` | `civil-servant` group | [`forms/vehicle-review.md`](forms/vehicle-review.md) |
| n/a (public page) | n/a — public REST | each co-owner (email link) | [`frontend/src/pages/ConsentPage.tsx`](../../../../frontend/src/pages/ConsentPage.tsx) (`/consent/owner/<token>`) |

Each form is a Camunda form (`<form id>.form`) deployed with the process; see
[Form files](../../../service-files.md#form-files). The owner
confirmation page is NOT a BPMN form — it's a public, unauthenticated SPA
route reached from `${frontendBaseUrl}/consent/owner/{token}` email links
and backed by `/api/public/consent/owner/**`, the backend's generic co-signing
endpoint configured by [`consent.md`](consent.md)
([`ConsentController`](../../../../backend/src/main/java/com/openregistry/backend/consent/ConsentController.java)).

## Service tasks (integrations)

One spec per BPMN service task; each gives the request, the payload template and the response mapping. Mail and PDF calls go to the core Patchbay integrations `mail-send` and `pdf-render` at `${patchbayBaseUrl}/api/v1/integrations/<slug>`; backend calls go to `${backendBaseUrl}/api/...`, and the engine adds `X-Internal-Token` on `/api/internal/` itself; the vehicle lookup, the case record and the certificate register (`issue_certificate`) go to the domain registry at `${registryBaseUrl}/rpc/<fn>_<name>`, where the engine adds its registry token. Email bodies and PDFs are hand-designed pack documents under `cib7/src/main/resources/documents/`, which the payload templates only wrap.

| BPMN task | Name | Kind | Spec |
|---|---|---|---|
| `Task_RecordOwner` | Record the owner | case record (domain registry) | [`service-tasks/record-owner.md`](service-tasks/record-owner.md) |
| `Task_LoadApplicationFacts` | Load application facts | case record (domain registry) | [`service-tasks/load-application-facts.md`](service-tasks/load-application-facts.md) |
| `Task_RecordFee` | Record the fee | case record (domain registry) | [`service-tasks/record-fee.md`](service-tasks/record-fee.md) |
| `Task_RecordOutcome` | Record the outcome | case record (domain registry) | [`service-tasks/record-outcome.md`](service-tasks/record-outcome.md) |
| `Task_AttachIdDocument` | Attach owner ID document | case document (backend) | [`service-tasks/attach-id-document.md`](service-tasks/attach-id-document.md) |
| `Task_IssueCertificate` | Issue the certificate | certificate register (domain registry) | [`service-tasks/issue-certificate.md`](service-tasks/issue-certificate.md) |
| `Task_GenerateCertificatePdf` | Generate vehicle registration certificate | PDF (`pdf-render`) | [`service-tasks/generate-certificate-pdf.md`](service-tasks/generate-certificate-pdf.md) |
| `Task_GeneratePdf` | Generate state fee invoice | PDF (`pdf-render`) | [`service-tasks/generate-fee-invoice-pdf.md`](service-tasks/generate-fee-invoice-pdf.md) |
| `Task_GetPrice` | Look up vehicle in registry | registry read (domain registry) | [`service-tasks/look-up-vehicle.md`](service-tasks/look-up-vehicle.md) |
| `Task_QuoteFee` | Quote state fee | fee quote (backend) | [`service-tasks/quote-state-fee.md`](service-tasks/quote-state-fee.md) |
| `Task_SendApprovalEmail` | Send state fee invoice email | email (`mail-send`) | [`service-tasks/send-fee-invoice-email.md`](service-tasks/send-fee-invoice-email.md) |
| `Task_SendOwnerConfirmEmail` | Send co-owner signing email | email (`mail-send`) | [`service-tasks/send-owner-signing-email.md`](service-tasks/send-owner-signing-email.md) |
| `Task_SendApplicantTrackingEmail` | Send owner tracking email | email (`mail-send`) | [`service-tasks/send-owner-tracking-email.md`](service-tasks/send-owner-tracking-email.md) |
| `Task_SendReminderEmail` | Send reviewer reminder email | email (`mail-send`) | [`service-tasks/send-reviewer-reminder-email.md`](service-tasks/send-reviewer-reminder-email.md) |
| `Task_SendCertificateEmail` | Send certificate email | email (`mail-send`) | [`service-tasks/send-certificate-email.md`](service-tasks/send-certificate-email.md) |
| `Task_SendBackEmail` | Send "sent back" email | email (`mail-send`) | [`service-tasks/send-sendback-email.md`](service-tasks/send-sendback-email.md) |
| `Task_StoreCertificatePdf` | Store registration certificate | case document (backend) | [`service-tasks/store-certificate-pdf.md`](service-tasks/store-certificate-pdf.md) |
| `Task_StoreApprovalPdf` | Store fee invoice | case document (backend) | [`service-tasks/store-fee-invoice-pdf.md`](service-tasks/store-fee-invoice-pdf.md) |

## Decisions

| BPMN task | DMN | Spec |
|---|---|---|
| `Task_AutoDecide` | `vehicle-auto-approval` (`singleEntry` -> `autoDecision`) | [`decisions/vehicle-auto-approval.md`](decisions/vehicle-auto-approval.md) |

## Receive tasks (message correlation)

| BPMN task | Message | Correlation | Triggered by |
|---|---|---|---|
| `ReceiveTask_OwnerConfirmation` (in subprocess) | `OwnerConfirmation` | local `partyId` (set from `owner.partyId` via inputOutput) | `POST /api/public/consent/owner/{token}` (approve or reject). The backend takes `processInstanceId` and `partyId` from the verified token only. |
| `Task_WaitSendToProcess` | `SendToProcess` | `processInstanceId` | `POST /api/public/consent/owner/{token}/send` |
| `Task_WaitForPayment` | `PaymentReceived` | `processInstanceId` | The payment provider's signed callback `POST /api/public/payments/callback` (docs/security.md rule 4), after the applicant pays from the public `/pay/{token}` page. Sets `paymentReceived`, `paymentReference`, `paidAmount`. |

Confirmation and pay links carry a capability token minted by the `links`
bean (`CapabilityLinks`) when the email is rendered: an HMAC over the case,
the party, the purpose, the consent round and an expiry (14 days for
confirmations, 30 for payment). The token is never stored; the backend's
`CapabilityLinkVerifier` checks the signature, expiry, purpose and that the
round equals the case's current `consentRound`. Any failure is the same 404
(docs/security.md rule 3).

`patchbayBaseUrl` (Patchbay, the integration service), `backendBaseUrl` and
`registryBaseUrl` (the domain registry) are exposed as JUEL variables by
`OutboundConfiguration`, `frontendBaseUrl` by `FrontendConfiguration`. Email
and PDF calls go to the core integrations `mail-send` and `pdf-render` at
`${patchbayBaseUrl}/api/v1/integrations/<slug>`; backend calls go to
`${backendBaseUrl}/api/...`; the vehicle lookup goes to
`${registryBaseUrl}/rpc/lookup_vehicles`. The engine adds `X-API-Key` on
Patchbay's integrations, `X-Internal-Token` on the backend's `/api/internal/`
and its registry token as `Authorization: Bearer` on the registry's `/rpc/`
itself, so no connector sets any of these headers. The
`pdf` bean is `PdfHelper`, the `links` bean `CapabilityLinks`. See [`docs/cib7.md`](../../../../docs/cib7.md) for the
wiring.

## Case record

The application lives in the case record
[`vehicle-applications`](data/vehicle-applications.md), keyed by the case's
process instance id. `owner-vehicle` writes its form fields through the
backend; `Task_RecordOwner` writes the owner's name and email from the
account (or the assisted case's person); `Task_RecordFee` and
`Task_RecordOutcome` write the fee and the outcome. The review form, the
co-owner page, the emails and the PDFs read it. No field of it is a
process variable; the engine holds only the facts below.

## Process variables

| Variable | Set by | Type | Notes |
|---|---|---|---|
| `initiator` | start event | String | Login of the owner who started the case. |
| `caseRecordId` | `Task_RecordOwner`, `Task_LoadApplicationFacts`, `Task_RecordFee`, `Task_RecordOutcome` | String | The record's key as the registry answered it (the process instance id); read only so that a failed registry call is an incident. |
| `ownerAdult` | `Task_LoadApplicationFacts` (fact) | Boolean | Whether the owner's age is at least 18; the age itself stays in the record. Used by the auto-approval DMN. |
| `objectId` | `Task_LoadApplicationFacts` (fact) | String | The VIN the owner chose; drives `Task_GetPrice`. |
| `applicantHasEmail` | `Task_LoadApplicationFacts` (fact) | Boolean | Whether the record's owner email is an address. Routes `Gateway_SendApprovalEmail` and `Gateway_CertificateEmail`. |
| `additionalOwners` | `Task_LoadApplicationFacts` (fact) | Json (Spin list) | `[{partyId}]` only (`p1`, `p2`, ... as the record assigned them); names and emails stay in the record. Always set (an empty list for a sole owner). Drives the signing subprocess. |
| `pendingIdDocument` | `Task_SubmitDetails` | Json | `{pendingKey, filename, contentType}` of a fresh ID document upload, or `null` when the earlier one is kept. |
| `idDocumentAttachmentId` | `Task_AttachIdDocument` | String | The stored ID document. |
| `consentRound` | `ConsentPartiesListener` | Long | Replaced on every submission (epoch milliseconds). Signed into every confirmation link; links from an earlier round get 404. |
| `ownerConfirmations` | `ConsentPartiesListener` + `ConsentController (owner)` | Json (Spin map) | `{<partyId>: {status, signedAt, reason?}}`. Reset on every submission to the owner (`"applicant"`) pre-set to `"approved"`. Updated on every approve / reject. |
| `rejectedByOwner` | `ConsentPartiesListener` (reset) + `ConsentController (owner)` (reject) | Boolean | Drives the multi-instance `completionCondition` and the post-subprocess `Gateway_AllConfirmed`. |
| `sentToProcess` | `ConsentPartiesListener` (reset) + `SendToProcess` correlation | Boolean | Surfaced to the SPA via the status endpoint. |
| `price`, `vehicleMake`, `vehicleModel`, `vehicleYear`, `vehicleFuelType`, `vehicleAgeYears` | `Task_GetPrice` | Double, String, String, Integer, String, Integer | The registry's facts about the vehicle; `price` and `vehicleAgeYears` feed the DMN. |
| `autoDecision` | `Task_AutoDecide` (DMN) | String | `"approve"` or `"review"`. |
| `decision` | `Task_Review` | String | `"approve"` or `"sendback"`. |
| `sendBackReason` | `Task_Review` OR `ConsentController (owner)` (reject) | String | Reason for the loop-back. The owner-reject path writes `"Owner rejected the application: <reason>"` (no name, so no personal data reaches the engine). |
| `stateFee`, `stateFeeCurrency`, `stateFeeVersion` | `Task_QuoteFee` | Double, String, String | The fee the checkout will charge, and the fee rule's version. |
| `approvalPdfBytes`, `approvalPdfFilename` | `Task_GeneratePdf` | transient byte[], transient String | Live only in the transaction that stores and mails the invoice; never written to the database. |
| `approvalPdfAttachmentId` | `Task_StoreApprovalPdf` | String | The stored invoice. |
| `certificateToken` | `Task_IssueCertificate` | transient String | The secret part of the certificate's public link. Lives only in the transaction that renders and stores the certificate; read by its document. |
| `certificateNumber`, `certificateIssuedOn` | `Task_IssueCertificate` | String, String | The certificate number and the issue date (`YYYY-MM-DD`), as the certificate register answered them. Printed on the certificate; the number is also named in the certificate email. |
| `certificatePdfBytes`, `certificatePdfFilename` | `Task_GenerateCertificatePdf` | transient byte[], transient String | Live only in the transaction that stores the certificate. |
| `certificatePdfAttachmentId` | `Task_StoreCertificatePdf` | String | The stored certificate. |
| `paymentReceived`, `paymentReference`, `paidAmount` | `PaymentReceived` correlation (signed provider callback) | Boolean, String, Double | Written only by the backend's payment callback after the provider signature and amount check. |

## Documents

The document categories this service files. Generated, together with the
other services' categories, into
`document-service/src/main/resources/documents.json`; labels
go into the `catalog` texts as `documents.<category>`. `by: applicant` may be
uploaded by a signed-in user; `by: system` is filed only by the engine
through the internal endpoints (its name starts with `generated-`). The
issued certificate is the core's `generated-certificate`; its label is the
certificate's name, generated as `certificates.vehicleRegistration` and shown
on the public page that checks a certificate.

| Category | By | Label (en / ar / es) |
|---|---|---|
| `applicant-id-document` | applicant | ID document / وثيقة الهوية / Documento de identidad |
| `generated-approval-pdf` | system | Approval PDF / مستند الموافقة (PDF) / PDF de aprobación |
| `generated-certificate` | system (core) | Vehicle registration certificate / شهادة تسجيل المركبة / Certificado de registro del vehículo |

## State fee

What the applicant pays after approval. Generated into the pack's
`backend/payment/vehicle-registration.yaml`; the backend computes the fee
from it for the checkout, the provider callback and the engine's quote
([`quote-state-fee`](service-tasks/quote-state-fee.md)), so the invoice and
the charge cannot differ.

| Item | Value |
|---|---|
| Fee name | Vehicle registration state fee |
| Recipient | Transpordiamet |
| Currency | EUR |
| Amount | by `price` (the registry value, set by `look-up-vehicle`): below 5000: 25; below 20000: 75; otherwise 150 |
| Version | 2026-01 |

The tier variable must be one the engine sets, never one a client writes
(docs/security.md rule 4); `PackConformanceTest` checks this.

### Fee examples

Run through the backend's fee code by the core's pack checks
(`FeeExamplesTest`): the tier variable as the engine may hold it (a JSON
literal; a missing price, or one formatted with thousands separators), and
the amount charged.

| price | Amount |
|---|---|
| `4999` | `25` |
| `5000` | `75` |
| `19999` | `75` |
| `20000` | `150` |
| `null` | `25` |
| `"38,000"` | `150` |

## Flow scenarios

Run on the deployed process by the core's pack checks (`FlowScenariosTest`),
with the job executor off: a case stops at its first asynchronous step, so
these cover the routing (gateways, decisions, listeners), not the
integrations; the last two run the jobs, with every call answered by a stub. The completion carries no application data: `record` is what
the case record's facts answer.

### Scenario: a sole owner without a new ID document

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    }
  },
  "steps": [
    {
      "expectTask": "Task_SubmitDetails"
    },
    {
      "complete": "Task_SubmitDetails",
      "variables": {
        "pendingIdDocument": null,
        "sendBackReason": ""
      },
      "record": {
        "caseId": "stub",
        "ownerAdult": true,
        "objectId": "WP0AB2A91KS123456",
        "applicantHasEmail": false,
        "additionalOwners": []
      }
    },
    {
      "expectVariables": {
        "ownerAdult": true,
        "objectId": "WP0AB2A91KS123456"
      }
    },
    {
      "expectWaitingAt": "Task_GetPrice"
    }
  ]
}
```

### Scenario: a new ID document is attached first

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitDetails",
      "variables": {
        "pendingIdDocument": {
          "pendingKey": "pending/bart/1/id.pdf",
          "filename": "id.pdf",
          "contentType": "application/pdf"
        },
        "sendBackReason": ""
      },
      "record": {
        "caseId": "stub",
        "ownerAdult": true,
        "objectId": "WP0AB2A91KS123456",
        "applicantHasEmail": false,
        "additionalOwners": []
      }
    },
    {
      "expectWaitingAt": "Task_AttachIdDocument"
    }
  ]
}
```

### Scenario: a co-owner must sign

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitDetails",
      "variables": {
        "pendingIdDocument": null,
        "sendBackReason": ""
      },
      "record": {
        "caseId": "stub",
        "ownerAdult": true,
        "objectId": "WP0AB2A91KS123456",
        "applicantHasEmail": true,
        "additionalOwners": [
          {
            "partyId": "p1"
          }
        ]
      }
    },
    {
      "expectVariables": {
        "rejectedByOwner": false,
        "sentToProcess": false
      }
    },
    {
      "expectWaitingAt": "Task_SendApplicantTrackingEmail"
    }
  ]
}
```

### Scenario: the certificate is issued, rendered and stored

`certificateToken` is transient, so the ended case's history does not hold it.

```json
{
  "start": {
    "initiator": "bart"
  },
  "http": {
    "POST /rpc/update_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    },
    "POST /rpc/lookup_vehicles": {
      "status": 200,
      "body": {
        "vin": "TMBJC23456789012X",
        "make": "Škoda",
        "model": "Octavia",
        "year": 2010,
        "value": 3000,
        "fuelType": "petrol",
        "ageYears": 16
      }
    },
    "POST /rpc/get_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub",
        "firstName": "Ants",
        "lastName": "Avaldaja",
        "age": 34,
        "additionalOwners": []
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitDetails",
      "variables": {
        "pendingIdDocument": null,
        "sendBackReason": ""
      },
      "record": {
        "caseId": "stub",
        "ownerAdult": true,
        "objectId": "TMBJC23456789012X",
        "applicantHasEmail": false,
        "additionalOwners": []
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
        "autoDecision": "approve",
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
    "POST /rpc/update_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub"
      }
    },
    "POST /rpc/lookup_vehicles": {
      "status": 200,
      "body": {
        "vin": "TMBJC23456789012X",
        "make": "Škoda",
        "model": "Octavia",
        "year": 2010,
        "value": 3000,
        "fuelType": "petrol",
        "ageYears": 16
      }
    },
    "POST /rpc/get_vehicle_applications": {
      "status": 200,
      "body": {
        "caseId": "stub",
        "firstName": "Ants",
        "lastName": "Avaldaja",
        "age": 34,
        "additionalOwners": [],
        "applicantEmail": "ants@example.com"
      }
    },
    "GET /api/internal/payments/quote/*": {
      "status": 200,
      "body": {
        "amount": 25,
        "currency": "EUR",
        "version": "2026-01"
      }
    }
  },
  "steps": [
    {
      "complete": "Task_SubmitDetails",
      "variables": {
        "pendingIdDocument": null,
        "sendBackReason": ""
      },
      "record": {
        "caseId": "stub",
        "ownerAdult": true,
        "objectId": "TMBJC23456789012X",
        "applicantHasEmail": true,
        "additionalOwners": []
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
        "paidAmount": 25.0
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
        "autoDecision": "approve",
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
`cib7/src/main/resources/processes/vehicle-registration/variable-policy.json` from this
table and `VariableWritePolicyFilter` refuses anything else with 403
(docs/security.md rule 2). Everything not listed here is system-owned.

| Start / form | Client may write | Notes |
|---|---|---|
| start | none | The case starts empty, from the SPA and from MCP alike. |
| `owner-vehicle` | `pendingIdDocument`, `sendBackReason` | Record-backed: the form's record fields (`age`, `objectId`, `additionalOwners`) go to the case record through the backend, and its identity fields (`firstName`, `lastName`, `applicantEmail`) are checked against the record and never written. `sendBackReason` is only cleared. SPA-only (not offered over MCP): the identity fields, `sendBackReason`. |
| `vehicle-review` | `decision`, `sendBackReason` | The reviewer's decision; never on the applicant form. |

There is no **Identity** line: the owner's name and email are written into
the case record by `Task_RecordOwner`, not into variables.

System-owned: `initiator`, the facts of `Task_LoadApplicationFacts`,
`ownerConfirmations`, `rejectedByOwner`, `sentToProcess`, consent round,
`price`, vehicle lookup results, `autoDecision`, `caseRecordId`, fee, PDF
and attachment variables, `certificateToken`, `certificateNumber` and
`certificateIssuedOn`.

## Roles and authorization

- **Applicant** — Keycloak group `applicant` (engine sees `applicant`, no
  leading slash; see project memory on the cibseven-keycloak group-path
  stripping). Owns `Task_SubmitDetails` via `camunda:assignee="${initiator}"`.
- **Civil servant** — Keycloak group `civil-servant`. Owns `Task_Review` via
  `candidateGroups="civil-servant"`.
- **Co-owners** — NOT Keycloak users. They authorise themselves to the
  public confirmation endpoints by presenting the capability token
  embedded in their email link. The `/api/public/**` filter chain
  ([`SecurityConfig`](../../../../backend/src/main/java/com/openregistry/backend/security/SecurityConfig.java))
  is `permitAll()`; the token IS the credential. It acts for one owner of
  one case in one round, and the status endpoint shows other owners' names
  and states only, never their email or link.

## Known trade-offs

- The boundary reminder uses `R/PT2M` for demo visibility. In production,
  switch to `R/PT1D` or `R/PT8H` in the BPMN.
- The owner's email comes from the account into the case record; the
  registry's fact `applicantHasEmail` decides whether the owner is invoiced
  by email, so the mail task never runs on an address that is not one.
- Send-back loop reuses the same `Task_SubmitDetails`. The form must accept
  both first-submit and resubmit modes — check the form for that.
- The token carries the process instance id, so lookup needs no scan and
  no token index.
- Resubmission after an owner reject starts a new consent round. Old
  confirmation links return 404 once the applicant resubmits, so a
  leaked-but-stale link can't be used to spoof a signature on a later
  round. Rotating `LINK_SIGNING_SECRET` invalidates every link at once.
- The vehicle list is public: the owner form reads it anonymously from the
  domain registry through the ingress (`GET /registry/vehicles`), which is
  acceptable only because it is harmless reference data with no owner in it
  (docs/security.md rule 5). The lookup by VIN is not public: only the
  engine's registry token may call it.
- A VIN the registry does not hold stops the case with an incident at
  `Task_GetPrice` rather than routing it to review: the form only offers
  VINs from the list, so a missing one means a tampered or stale value, and
  an incident is where an officer looks at it.
- Issuing, rendering and storing the certificate share one transaction, so a
  failure in any of them runs all three again. The register returns the same
  entry, and nothing of the certificate's link is kept in the engine. The
  price is that an entry can exist for a moment before its PDF is stored.
- Treat the `FRONTEND_BASE_URL` env var like a secret-bearing redirect:
  the links it prefixes are credentials, so only set it to a host you
  control.

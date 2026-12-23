# Service task: `send-certificate-email`

**Task id:** `send-certificate-email`
**BPMN task id:** `Task_SendCertificateEmail`
**Display name:** `Send certificate email`
**Connector:** `http-connector`
**Async-before:** `true`

Tells the applicant that the certificate is ready and where in the portal to find it.

## Request

| Field | Value |
|---|---|
| Method | `POST` |
| URL | `${patchbayBaseUrl}/api/v1/integrations/mail-send` |
| Headers | `Content-Type: application/json` |

Downstream: Patchbay integration `mail-send` (v1), which hands the mail to the mail system (Mailpit here).

## Payload (request body)

```
payload-template: business-certificate-ready-email.json.ftl
```

**Documents:** `documents/email/business-certificate-ready.ftl` (body) and `documents/email/business-certificate-ready-subject.ftl` (subject), with their `_es` variants, hand-designed, not generated. The template only wraps them.

```ftl
<#--
  mail-send payload (Patchbay integration, v1) for Task_SendCertificateEmail in
  business-registration.bpmn: tells the applicant that the certificate is ready.
  Sent only when the fact applicantHasEmail holds, so there is no fallback
  recipient. The name and email come from the case record (records.get).

  No attachment and no link to the certificate: the PDF and the token of its
  public link are transient and gone by now, and a mailbox is not a protected
  place.

  The body is the document documents/email/business-certificate-ready.ftl;
  the subject is documents/email/business-certificate-ready-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-certificate-ready-subject", execution)?json_string}",
  "text": "${documents.text("business-certificate-ready", execution)?json_string}"
}
```

## Example

Rendered with these case variables by the core's pack checks
(`TemplateExamplesTest`), also with a hostile suffix on every string.
`"$record"` is the case record `records.get(execution)` answers.

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "applicantFirstName": "Frida",
    "applicantLastName": "Asutaja",
    "applicantEmail": "frida@example.com"
  },
  "certificateNumber": "1a1b2c3d"
}
```

| Path | Expected |
|---|---|
| `/from/email` | `"process@openregistry.local"` |
| `/subject` | `"Your B-card extract is ready"` |
| `/to/0/email` | `"frida@example.com"` |
| `/to/0/name` | `"Frida Asutaja"` |
| `/text` | `contains "Service: Estonian OÜ Registration"` |
| `/text` | `contains "Certificate number: 1a1b2c3d"` |
| `/text` | `contains "Sign in to the portal at http://localhost:3000 and open the My files page"` |
| `/text` | `lacks "localhost:3000/"` |

## Example: a case in Spanish

```json
{
  "$record": {
    "companyName": "Näidis OÜ",
    "applicantFirstName": "Frida",
    "applicantLastName": "Asutaja",
    "applicantEmail": "frida@example.com"
  },
  "certificateNumber": "1a1b2c3d",
  "caseLanguage": "es"
}
```

| Path | Expected |
|---|---|
| `/subject` | `"Su extracto de la tarjeta B está disponible"` |
| `/text` | `contains "Servicio: Registro de una OÜ en Estonia"` |
| `/text` | `contains "Número de certificado: 1a1b2c3d"` |
| `/text` | `contains "“Mis archivos”"` |
| `/text` | `lacks "localhost:3000/"` |

## Example: a hostile name

```json
{
  "$record": {
    "companyName": "Näidis \"A\" \\ <b> OÜ",
    "applicantFirstName": "Frida",
    "applicantLastName": "Asutaja",
    "applicantEmail": "frida@example.com"
  },
  "certificateNumber": "1a1b2c3d"
}
```

| Path | Expected |
|---|---|
| `/text` | `contains "Company: Näidis \"A\" \\ <b> OÜ"` |
| `/to/0/email` | `"frida@example.com"` |

## Response mapping

None: fire-and-forget. A failed call becomes an incident after the engine's retries.

## Notes

- Reached only when the fact `applicantHasEmail` holds (`Gateway_CertificateEmail`); without an address the case ends with no email.
- Asynchronous, after `Task_RecordOutcome`: the certificate is already stored (`Task_StoreBcardPdf`) and the outcome recorded, so a mail failure touches neither. The case stays open until the mail is sent or an administrator resolves the incident.
- The email carries no attachment, no certificate link and no deep link. The PDF and the link's token are transient and gone by this step, a mailbox is not a protected place, and the portal drops a deep link's path when the reader has to sign in.
- `certificateNumber` has no default in the documents: an email without the number is an incident, not a mail.

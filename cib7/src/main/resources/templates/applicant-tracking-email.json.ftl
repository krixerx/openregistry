<#--
  mail-send payload (Patchbay integration, v1) for the "Send owner tracking email"
  service task in vehicle-registration.bpmn.

  Sent once at the start of the co-owner signing phase. The owner is
  pre-confirmed by the form submission, so the link mainly
  exists so the owner sees the same page as every other co-owner and
  can click "Send to Transport Authority" once the round of signatures
  completes.

  The owner's name and email come from the case record (records.get);
  reserved beans frontendBaseUrl and links are in scope. The token is minted by
  links.consent(execution, "owner", "applicant") and never stored (docs/security.md
  rule 3).

  The body is the pack document documents/email/vehicle-applicant-tracking.ftl;
  the subject is documents/email/vehicle-applicant-tracking-subject.ftl.
-->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-applicant-tracking-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-applicant-tracking", execution)?json_string}"
}

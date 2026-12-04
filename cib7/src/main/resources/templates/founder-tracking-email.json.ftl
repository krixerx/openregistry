<#--
  mail-send payload (Patchbay integration, v1) for the "Send applicant tracking email"
  service task in business-registration.bpmn.

  Sent once at the start of the co-founder signing phase. The applicant is
  pre-confirmed by the form submission, so the link mainly
  exists so the applicant sees the same page as every other co-founder
  and can click "Submit to register" once the round of signatures
  completes.

  Scope: process variables applicantFirstName, applicantLastName,
  applicantEmail, additionalFounders, companyName; reserved beans
  frontendBaseUrl and links. The token is minted by
  links.consent(execution, "founder", "applicant") and never stored (docs/security.md
  rule 3).

  The body is the pack document documents/email/business-founder-tracking.ftl;
  the subject is documents/email/business-founder-tracking-subject.ftl.
-->
<#assign fullName = (applicantFirstName!"") + " " + (applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister POC" },
  "to": [ { "email": "${(applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-founder-tracking-subject", execution)?json_string}",
  "text": "${documents.text("business-founder-tracking", execution)?json_string}"
}

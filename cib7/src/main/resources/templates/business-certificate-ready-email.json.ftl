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

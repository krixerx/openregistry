<#-- mail-send payload for Task_SendCertificateEmail (business-registration.bpmn). No
     attachment and no link to the certificate, because a mailbox is not a protected place. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-certificate-ready-subject", execution)?json_string}",
  "text": "${documents.text("business-certificate-ready", execution)?json_string}"
}

<#-- mail-send payload for Task_SendCertificateEmail (vehicle-registration.bpmn). No
     attachment and no link to the certificate, because a mailbox is not a protected place. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-certificate-ready-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-certificate-ready", execution)?json_string}"
}

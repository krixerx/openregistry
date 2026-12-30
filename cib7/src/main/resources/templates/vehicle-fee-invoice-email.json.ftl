<#-- mail-send payload for Task_SendApprovalEmail (vehicle-registration.bpmn). The email links to the invoice
     and carries no attachment. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-invoice-ready-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-invoice-ready", execution)?json_string}"
}

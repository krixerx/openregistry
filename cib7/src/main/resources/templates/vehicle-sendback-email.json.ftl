<#-- mail-send payload for Task_SendBackEmail (vehicle-registration.bpmn). Without an email in
     the record it goes to the initiator's demo address. -->
<#assign record = records.get(execution)>
<#assign applicantEmail = record.applicantEmail!"">
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign toEmail = applicantEmail?contains("@")?then(applicantEmail, (initiator!"applicant") + "@openregistry.local")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${toEmail?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-sendback-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-sendback", execution)?json_string}"
}

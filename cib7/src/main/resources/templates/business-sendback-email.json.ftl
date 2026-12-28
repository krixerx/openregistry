<#-- mail-send payload for Task_SendBackEmail (business-registration.bpmn). Without an email
     in the record it goes to the initiator's demo address. -->
<#assign record = records.get(execution)>
<#assign applicantEmail = record.applicantEmail!"">
<#assign toEmail = applicantEmail?contains("@")?then(applicantEmail, (initiator!"applicant") + "@openregistry.local")>
{
  "from":    { "email": "process@openregistry.local", "name": "Äriregister" },
  "to":      [ { "email": "${toEmail?json_string}" } ],
  "subject": "${documents.text("business-sendback-subject", execution)?json_string}",
  "text":    "${documents.text("business-sendback", execution)?json_string}"
}

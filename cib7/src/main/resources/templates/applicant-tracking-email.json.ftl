<#-- mail-send payload for "Send owner tracking email" (vehicle-registration.bpmn). The owner
     has signed with the form already, and gets the link to see who else has, and to send the
     case on. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-applicant-tracking-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-applicant-tracking", execution)?json_string}"
}

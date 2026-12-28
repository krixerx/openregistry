<#-- mail-send payload for "Send applicant tracking email" (business-registration.bpmn). The
     applicant has signed with the form already, and gets the link to see who else has, and to
     send the case on. -->
<#assign record = records.get(execution)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
{
  "from": { "email": "process@openregistry.local", "name": "Äriregister" },
  "to": [ { "email": "${(record.applicantEmail!"")?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("business-founder-tracking-subject", execution)?json_string}",
  "text": "${documents.text("business-founder-tracking", execution)?json_string}"
}

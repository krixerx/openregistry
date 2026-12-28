<#-- mail-send payload for Task_SendReminderEmail (vehicle-registration.bpmn). -->
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "civil-servant@openregistry.local", "name": "Transport Authority officer" } ],
  "subject": "${documents.text("vehicle-reviewer-reminder-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-reviewer-reminder", execution)?json_string}"
}

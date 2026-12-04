<#--
  mail-send payload (Patchbay integration, v1) for Task_SendReminderEmail in
  vehicle-registration.bpmn: the reminder to the Transport Authority while a
  case waits for review. The body is the pack document
  documents/email/vehicle-reviewer-reminder.ftl; the subject is
  documents/email/vehicle-reviewer-reminder-subject.ftl.
-->
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet POC" },
  "to": [ { "email": "civil-servant@openregistry.local", "name": "Transport Authority officer" } ],
  "subject": "${documents.text("vehicle-reviewer-reminder-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-reviewer-reminder", execution)?json_string}"
}

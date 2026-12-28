<#-- move-pending payload for Task_AttachIdDocument (vehicle-registration.bpmn).
     Gateway_HasPendingUpload makes sure there is a document. -->
{
  "pendingKey": "${pendingIdDocument.prop("pendingKey").stringValue()?json_string}",
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${pendingIdDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingIdDocument.prop("contentType").stringValue()?json_string}",
  "category": "applicant-id-document"
}

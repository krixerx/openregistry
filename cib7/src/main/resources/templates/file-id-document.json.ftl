<#-- POST /v1/uploads/file for Task_AttachIdDocument (vehicle-registration.bpmn).
     Gateway_HasPendingUpload makes sure there is a document. -->
{
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
  "pendingKey": "${pendingIdDocument.prop("pendingKey").stringValue()?json_string}",
  "category": "applicant-id-document",
  "filename": "${pendingIdDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingIdDocument.prop("contentType").stringValue()?json_string}"
}

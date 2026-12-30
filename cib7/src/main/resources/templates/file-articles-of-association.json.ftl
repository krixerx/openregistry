<#-- POST /v1/uploads/file for Task_AttachAoaDocument (business-registration.bpmn).
     Gateway_HasPendingAoa makes sure there is a document. -->
{
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
  "pendingKey": "${pendingAoaDocument.prop("pendingKey").stringValue()?json_string}",
  "category": "founder-articles-of-association",
  "filename": "${pendingAoaDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingAoaDocument.prop("contentType").stringValue()?json_string}"
}

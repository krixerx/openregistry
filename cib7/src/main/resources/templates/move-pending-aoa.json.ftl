<#-- move-pending payload for Task_AttachAoaDocument (business-registration.bpmn).
     Gateway_HasPendingAoa makes sure there is a document. -->
{
  "pendingKey": "${pendingAoaDocument.prop("pendingKey").stringValue()?json_string}",
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${pendingAoaDocument.prop("filename").stringValue()?json_string}",
  "contentType": "${pendingAoaDocument.prop("contentType").stringValue()?json_string}",
  "category": "founder-articles-of-association"
}

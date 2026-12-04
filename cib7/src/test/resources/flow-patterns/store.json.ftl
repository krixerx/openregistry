<#-- Fixture payload (documents/server-upload) of flow-patterns.bpmn: files this item's document. -->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(docName!"")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-certificate",
  "base64": "${pdf.encode(docBytes)}"
}

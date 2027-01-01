<#-- Fixture payload (mail-send) of flow-patterns.bpmn: names this item's document. -->
{
  "to": [{"email": "a@example.test"}],
  "subject": "Document",
  "text": "${(docId!"")?json_string}"
}

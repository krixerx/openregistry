<#-- Fixture payload of flow-patterns.bpmn: one document per item. -->
{
  "template": "example",
  "owner": {"type": "case", "id": "${execution.processInstanceId?json_string}"},
  "requestKey": "doc-${loopCounter?c}",
  "data": {"name": "${((item.prop("name").stringValue())!"")?json_string}"}
}

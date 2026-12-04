<#-- Fixture payload (pdf-render v1) of flow-patterns.bpmn: one document per item. -->
{
  "html": "<p>${((item.prop("name").stringValue())!"")?json_string}</p>",
  "filename": "doc-${loopCounter?c}.pdf"
}

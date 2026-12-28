<#-- pdf-render payload for Task_GenerateBcardPdf (business-registration.bpmn); the document
     is documents/pdf/bcard-extract.ftlh. -->
<#assign record = records.get(execution)>
{
  "html": "${documents.html("bcard-extract", execution)?json_string}",
  "filename": "bcard-extract-${(record.companyName!"OU")?json_string}.pdf"
}

<#-- pdf-render payload for Task_GeneratePdf (vehicle-registration.bpmn); the document is
     documents/pdf/vehicle-fee-invoice.ftlh. -->
{
  "html": "${documents.html("vehicle-fee-invoice", execution)?json_string}",
  "filename": "state-fee-invoice-${(objectId!"vehicle")?json_string}.pdf"
}

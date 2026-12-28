<#-- pdf-render payload for Task_GenerateFeeInvoicePdf (business-registration.bpmn); the
     document is documents/pdf/business-fee-invoice.ftlh. -->
<#assign record = records.get(execution)>
{
  "html": "${documents.html("business-fee-invoice", execution)?json_string}",
  "filename": "state-fee-invoice-${(record.companyName!"OU")?json_string}.pdf"
}

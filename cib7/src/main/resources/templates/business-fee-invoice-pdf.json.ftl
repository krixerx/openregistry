<#--
  pdf-render payload (Patchbay integration, v1) for the state fee invoice task in business-registration.bpmn: the OÜ state fee invoice.

  The document itself (layout, values, fee rules) is the pack's
  documents/pdf/business-fee-invoice.ftlh, rendered by the engine's `documents` bean on
  the shared documents/_brand.ftlh layout with the case record as `record`; this
  template only wraps it in JSON (?json_string) with a file name, whose company
  name it reads from the case record.
-->
<#assign record = records.get(execution)>
{
  "html": "${documents.html("business-fee-invoice", execution)?json_string}",
  "filename": "state-fee-invoice-${(record.companyName!"OU")?json_string}.pdf"
}

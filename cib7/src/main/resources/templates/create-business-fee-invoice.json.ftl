<#-- POST /v1/documents for Task_GenerateFeeInvoicePdf (business-registration.bpmn). -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.applicantFirstName!"") + " " + (record.applicantLastName!""))?trim>
{
  "template": "business-fee-invoice",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "founder": {
<#if (record.applicantEmail!"")?has_content>
      "email": "${record.applicantEmail?json_string}",
</#if>
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}"
    },
    "company": {
      "name": "${(record.companyName!"")?json_string}",
      "shareCapital": ${record.shareCapital?c}
    },
    "stateFee": ${stateFee?c}
  }
}

<#-- POST /v1/documents for Task_GenerateBcardPdf (business-registration.bpmn). The token is
     transient, so it can be read only in the transaction that issued the certificate. -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.applicantFirstName!"") + " " + (record.applicantLastName!""))?trim>
<#assign residency = record.applicantResidency!"">
{
  "template": "bcard-extract",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "certificate": {
      "number": "${certificateNumber?json_string}",
      "issuedOn": "${certificateIssuedOn?json_string}",
      "token": "${certificateToken?json_string}"
    },
    "company": {
      "name": "${(record.companyName!"")?json_string}",
      "shareCapital": ${record.shareCapital?c}
    },
    "boardMembers": [
<#list (record.boardMembers)![] as m>
<#assign memberName = (m.firstName!"") + " " + (m.lastName!"")>
      { "fullName": "${memberName?json_string}", "personalCode": "${(m.personalCode!"")?json_string}" }<#sep>,</#sep>
</#list>
    ],
    "founder": {
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}",
      "residency": "${residency?has_content?then(residency, "citizen")?json_string}"
    },
    "additionalFounders": [<#list (record.additionalFounders)![] as f>"${(f.name!"")?json_string}"<#sep>, </#sep></#list>]
  }
}

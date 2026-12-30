<#-- POST /v1/documents for Task_GeneratePdf (vehicle-registration.bpmn). -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.firstName!"") + " " + (record.lastName!""))?trim>
{
  "template": "vehicle-fee-invoice",
  "owner": { "type": "case", "id": "${execution.processInstanceId?json_string}" },
<#if caseLanguage?has_content>
  "language": "${caseLanguage?json_string}",
</#if>
  "data": {
    "owner": {
      "fullName": "${fullName?has_content?then(fullName, "-")?json_string}",
<#if (record.applicantEmail!"")?has_content>
      "email": "${record.applicantEmail?json_string}",
</#if>
      "age": ${record.age?c}
    },
    "vehicle": {
      "make": "${(vehicleMake!"")?json_string}",
      "model": "${(vehicleModel!"")?json_string}",
      "year": ${vehicleYear?c},
<#if vehicleFuelType?has_content>
      "fuelType": "${vehicleFuelType?json_string}",
</#if>
<#if (vehicleAgeYears!0) gt 0>
      "ageYears": ${vehicleAgeYears?c},
</#if>
      "vin": "${objectId?json_string}",
      "declaredValue": ${price?c}
    },
    "stateFee": ${stateFee?c}
  }
}

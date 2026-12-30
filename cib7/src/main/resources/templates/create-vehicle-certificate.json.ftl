<#-- POST /v1/documents for Task_GenerateCertificatePdf (vehicle-registration.bpmn). The token is
     transient, so it can be read only in the transaction that issued the certificate. -->
<#assign record = records.get(execution)>
<#assign fullName = ((record.firstName!"") + " " + (record.lastName!""))?trim>
{
  "template": "vehicle-certificate",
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
    "vehicle": {
      "make": "${(vehicleMake!"")?json_string}",
      "model": "${(vehicleModel!"")?json_string}",
      "year": ${vehicleYear?c},
<#if vehicleFuelType?has_content>
      "fuelType": "${vehicleFuelType?json_string}",
</#if>
      "vin": "${objectId?json_string}",
      "declaredValue": ${price?c}
    },
    "owner": { "fullName": "${fullName?has_content?then(fullName, "-")?json_string}", "age": ${record.age?c} },
    "coOwners": [<#list (record.additionalOwners)![] as o>"${(o.name!"")?json_string}"<#sep>, </#sep></#list>],
    "initiator": "${initiator?json_string}"
  }
}

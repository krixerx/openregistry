<#-- update_vehicle_applications payload for Task_RecordOwner (vehicle-registration.bpmn).
     What `caseOwner` does not know is sent as null. -->
<#assign o = caseOwner.of(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "firstName": <#if o.givenName??>"${o.givenName?json_string}"<#else>null</#if>,
    "lastName": <#if o.familyName??>"${o.familyName?json_string}"<#else>null</#if>,
    "applicantEmail": <#if o.email??>"${o.email?json_string}"<#else>null</#if>
  }
}

<#--
  update_vehicle_applications payload (domain registry) for Task_RecordOwner in
  vehicle-registration.bpmn: writes the case owner's name and email into the case
  record right after the start. caseOwner.of(execution) answers them from Keycloak, or
  from personSnapshot in an assisted case; one it does not know is sent as JSON null.
  The record's key is the process instance id; the engine adds its registry token.
-->
<#assign o = caseOwner.of(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "firstName": <#if o.givenName??>"${o.givenName?json_string}"<#else>null</#if>,
    "lastName": <#if o.familyName??>"${o.familyName?json_string}"<#else>null</#if>,
    "applicantEmail": <#if o.email??>"${o.email?json_string}"<#else>null</#if>
  }
}

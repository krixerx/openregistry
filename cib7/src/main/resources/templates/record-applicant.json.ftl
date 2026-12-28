<#-- update_business_applications payload for Task_RecordApplicant
     (business-registration.bpmn). What `caseOwner` does not know is sent as null. -->
<#assign o = caseOwner.of(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "applicantFirstName": <#if o.givenName??>"${o.givenName?json_string}"<#else>null</#if>,
    "applicantLastName": <#if o.familyName??>"${o.familyName?json_string}"<#else>null</#if>,
    "applicantEmail": <#if o.email??>"${o.email?json_string}"<#else>null</#if>
  }
}

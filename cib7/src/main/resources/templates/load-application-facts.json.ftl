<#--
  facts_business_applications payload (domain registry) for Task_LoadApplicationFacts in
  business-registration.bpmn: asks for the routing facts of the submitted application.
  The record's key is the process instance id; the engine adds its registry token.
-->
{
  "case_id": "${execution.processInstanceId?json_string}"
}

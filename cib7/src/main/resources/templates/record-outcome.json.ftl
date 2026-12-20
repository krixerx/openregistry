<#--
  update_business_applications payload (domain registry) for Task_RecordOutcome in
  business-registration.bpmn: marks the application approved before the end event,
  so the outcome outlives the engine's history.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "outcome": "approved"
  }
}

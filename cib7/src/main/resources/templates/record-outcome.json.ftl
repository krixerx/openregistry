<#-- update_business_applications payload for Task_RecordOutcome (business-registration.bpmn).
     The outcome must outlive the engine's history. -->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "outcome": "approved"
  }
}

<#-- update_business_applications payload for Task_RecordFee (business-registration.bpmn).
     With the fee rule's version, so a later rule does not change this case. -->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "feeAmount": ${stateFee?c},
    "feeCurrency": "${stateFeeCurrency?json_string}",
    "feeVersion": "${stateFeeVersion?json_string}"
  }
}

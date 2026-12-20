<#--
  update_business_applications payload (domain registry) for Task_RecordFee in
  business-registration.bpmn: stores the fee Task_QuoteFee quoted, with the fee
  rule's version, so a later change to the fee does not rewrite this case.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "feeAmount": ${stateFee?c},
    "feeCurrency": "${stateFeeCurrency?json_string}",
    "feeVersion": "${stateFeeVersion?json_string}"
  }
}

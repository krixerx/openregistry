<#-- issue_certificate payload for Task_IssueCertificate (business-registration.bpmn). Anyone
     with the extract sees the subject, so it is the company's name only. -->
<#assign record = records.get(execution)>
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "businessRegistration",
    "number": "${("1" + execution.processInstanceId?replace("-", "")?substring(0, 7))?json_string}",
    "subject": "${record.companyName?json_string}",
    "rosetteSeed": "${execution.processInstanceId?json_string}"
  }
}

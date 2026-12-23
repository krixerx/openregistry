<#--
  issue_certificate payload (domain registry) for Task_IssueCertificate in
  business-registration.bpmn: the registration code and the company it is for.
  The subject is shown to anyone who holds the extract, so it is the company's
  name only, without its founders or board.
-->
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

<#-- issue_certificate payload for Task_IssueCertificate (vehicle-registration.bpmn). Anyone
     with the certificate sees the subject, so it names no owner. -->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "vehicleRegistration",
    "number": "${("EE" + execution.processInstanceId?substring(0, 8)?upper_case)?json_string}",
    "subject": "${(vehicleMake + " " + vehicleModel + ", VIN " + objectId)?json_string}",
    "rosetteSeed": "${execution.processInstanceId?json_string}"
  }
}

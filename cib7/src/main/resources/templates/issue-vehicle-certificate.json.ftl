<#--
  issue_certificate payload (domain registry) for Task_IssueCertificate in
  vehicle-registration.bpmn: the certificate's number and the vehicle it is
  for. The subject is shown to anyone who holds the certificate, so it is the
  vehicle only and names no owner.
-->
{
  "case_id": "${execution.processInstanceId?json_string}",
  "row": {
    "serviceKey": "vehicleRegistration",
    "number": "${("EE" + execution.processInstanceId?substring(0, 8)?upper_case)?json_string}",
    "subject": "${(vehicleMake + " " + vehicleModel + ", VIN " + objectId)?json_string}",
    "rosetteSeed": "${execution.processInstanceId?json_string}"
  }
}

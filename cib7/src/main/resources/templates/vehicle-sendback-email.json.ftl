<#--
  mail-send payload (Patchbay integration, v1) for Task_SendBackEmail in
  vehicle-registration.bpmn: tells the applicant the case came back, after a
  reviewer's send-back or a co-owner's rejection (both write sendBackReason).
  The body is the pack document documents/email/vehicle-sendback.ftl;
  the subject is documents/email/vehicle-sendback-subject.ftl.

  Same recipient rule as the business send-back email: the owner's email
  from the case record, else the initiator's demo address.
-->
<#assign record = records.get(execution)>
<#assign applicantEmail = record.applicantEmail!"">
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign toEmail = applicantEmail?contains("@")?then(applicantEmail, (initiator!"applicant") + "@openregistry.local")>
{
  "from": { "email": "process@openregistry.local", "name": "Transpordiamet" },
  "to": [ { "email": "${toEmail?json_string}", "name": "${fullName?json_string}" } ],
  "subject": "${documents.text("vehicle-sendback-subject", execution)?json_string}",
  "text": "${documents.text("vehicle-sendback", execution)?json_string}"
}

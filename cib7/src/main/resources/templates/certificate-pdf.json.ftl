<#-- pdf-render payload for Task_GenerateCertificatePdf (vehicle-registration.bpmn); the
     document is documents/pdf/vehicle-certificate.ftlh. -->
{
  "html": "${documents.html("vehicle-certificate", execution)?json_string}",
  "filename": "vehicle-registration-certificate-${execution.processInstanceId?json_string}.pdf"
}

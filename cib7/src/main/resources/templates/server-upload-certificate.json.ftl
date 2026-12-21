<#--
  /api/internal/documents/server-upload payload for Task_StoreCertificatePdf in
  vehicle-registration.bpmn. Sends the certificate PDF bytes (certificatePdfBytes,
  a transient output of Task_GenerateCertificatePdf in this same transaction) as a
  base64 string; the backend stores it under category generated-certificate.
-->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(certificatePdfFilename!"certificate.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-certificate",
  "base64": "${pdf.encode(certificatePdfBytes)}"
}

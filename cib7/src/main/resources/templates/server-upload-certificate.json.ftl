<#-- server-upload payload for Task_StoreCertificatePdf (vehicle-registration.bpmn). The PDF
     is transient, so it can be read only in the transaction that made it. -->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(certificatePdfFilename!"certificate.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-certificate",
  "base64": "${pdf.encode(certificatePdfBytes)}"
}

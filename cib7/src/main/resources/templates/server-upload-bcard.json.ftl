<#-- server-upload payload for Task_StoreBcardPdf (business-registration.bpmn). The category
     is generated-certificate, because the extract is this service's certificate. -->
{
  "processInstanceId": "${execution.processInstanceId?json_string}",
  "filename": "${(bcardPdfFilename!"bcard-extract.pdf")?json_string}",
  "contentType": "application/pdf",
  "category": "generated-certificate",
  "base64": "${pdf.encode(bcardPdfBytes)}"
}

<#-- For TransientPdfTest: reads the transient PDF set by the generate task. -->
{"filename": "${pdfFilename?json_string}", "base64": "${pdf.encode(pdfBytes)}"}

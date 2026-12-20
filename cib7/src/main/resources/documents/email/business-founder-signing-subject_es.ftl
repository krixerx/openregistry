<#--
  Email subject: business-founder-signing, Spanish variant. One line of plain text; the renderer
  trims it.
-->
<#assign applicantName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
Firma solicitada: ${record.companyName!""} (persona fundadora: ${applicantName})

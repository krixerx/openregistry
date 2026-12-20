<#--
  Email subject: business-founder-signing. One line of plain text; the payload template
  templates/founder-signing-email.json.ftl puts it into the Mailpit JSON. The renderer trims it.
-->
<#assign applicantName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
Please sign: ${record.companyName!""} (founder: ${applicantName})

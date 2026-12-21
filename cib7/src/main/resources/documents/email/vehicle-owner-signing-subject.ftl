<#--
  Email subject: vehicle-owner-signing. One line of plain text; the payload template
  templates/owner-confirmation-email.json.ftl puts it into the Mailpit JSON. The renderer trims it.
-->
<#assign applicantName = (record.firstName!"") + " " + (record.lastName!"")>
Please sign: vehicle registration with ${applicantName}

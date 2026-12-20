<#--
  Email body: business-sendback. Plain text; the payload template templates/business-sendback-email.json.ftl
  puts it into the Mailpit JSON. Sees the case variables, the case record as `record`, execution,
  frontendBaseUrl, links and brand (DocumentRenderer).
-->
<#assign toEmail = ((record.applicantEmail!"")?contains("@"))?then(record.applicantEmail, (initiator!"applicant") + "@openregistry.local")>
Tere ${(record.applicantFirstName!"")} ${(record.applicantLastName!"")},

Your Estonian OÜ registration for "${(record.companyName!"")}" was sent back for
corrections by the Business Register reviewer.

Reason: ${(sendBackReason!"")}

Please open the portal at ${(frontendBaseUrl!"http://localhost:3000")} and
update your founding details. The reviewer's reason will be shown at the
top of the form.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

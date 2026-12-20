<#--
  Email body: business-founder-signing. Plain text; the payload template templates/founder-signing-email.json.ftl
  puts it into the Mailpit JSON. Sees the case variables, the case record as `record`, execution,
  frontendBaseUrl, links and brand (DocumentRenderer).
-->
<#assign partyId = founder.prop("partyId").stringValue()>
<#assign founderName = "">
<#list (record.additionalFounders)![] as p><#if (p.partyId!"") == partyId><#assign founderName = p.name!""></#if></#list>
<#assign founderToken = links.consent(execution, "founder", partyId)>
<#assign applicantName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign signUrl = frontendBaseUrl + "/consent/founder/" + founderToken>
Tere ${founderName},

${applicantName} has named you as a co-founder of ${record.companyName!""} and
needs your signature on the Articles of Association before the OÜ can be
entered in the Estonian Business Register (äriregister).

Open this link to review the founding details and approve or reject:
${signUrl}

If you reject, the case is sent back to ${applicantName} with the reason
you provide. Once every co-founder has signed, any founder can click
"Submit to register" on the signing page to forward the case to the
Business Register.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

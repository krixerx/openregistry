<#--
  Email body: business-founder-tracking. Plain text; the payload template templates/founder-tracking-email.json.ftl
  puts it into the Mailpit JSON. Sees the case variables, the case record as `record`, execution,
  frontendBaseUrl, links and brand (DocumentRenderer).
-->
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign signUrl = frontendBaseUrl + "/consent/founder/" + links.consent(execution, "founder", "applicant")>
<#assign extraCount = additionalFounders.elements()?size>
Tere ${record.applicantFirstName!""},

Your registration for ${record.companyName!""} has been submitted and is now
waiting for ${extraCount} co-founder signature<#if extraCount != 1>s</#if>
before it can be sent to the Business Register.

Track the signatures and forward the case once everyone has signed:
${signUrl}

Your own signature is recorded automatically. Once every co-founder has
signed, any founder can click "Submit to register" on the page above.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

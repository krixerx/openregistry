<#--
  Email body: business-approval. Plain text; the payload template templates/business-approval-email.json.ftl
  puts it into the Mailpit JSON. Sees the case variables, the case record as `record`, execution,
  frontendBaseUrl, links and brand (DocumentRenderer).
-->
<#assign caseRef = execution.processInstanceId>
<#assign regCode = "1" + caseRef?replace("-", "")?substring(0, 7)>
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign members>
<#list (record.boardMembers)![] as m>
- ${m.firstName!""} ${m.lastName!""} (isikukood ${m.personalCode!""})
</#list>
</#assign>
<#assign capitalNumber = record.shareCapital!0>
<#assign residencyRaw = (record.applicantResidency!"citizen")>
<#if residencyRaw == "e-resident">
  <#assign residencyLabel = "e-resident">
<#elseif residencyRaw == "foreign">
  <#assign residencyLabel = "foreign founder">
<#else>
  <#assign residencyLabel = "Estonian citizen">
</#if>
Tere ${(record.applicantFirstName!"")} ${(record.applicantLastName!"")},

Your Estonian OÜ has been approved by the Business Register and the
state fee invoice is attached. Pay the listed amount and your B-card
extract will be issued.

Business Register code:  ${regCode}
Company:                 ${(record.companyName!"")}
Share capital:           ${capitalNumber?string("0.00")} EUR
Founder residency:       ${residencyLabel}
Board members:
${members}
Decision made by:        ${((autoDecision!"")=="approve")?then("automated decision table (DMN)", "manual review by the Business Register")}

Pay the state fee here:
${frontendBaseUrl}/pay/${links.payment(execution)}

Once payment is received, the B-card extract will be available in the My
processes page in the SPA.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

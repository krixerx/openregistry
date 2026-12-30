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

Your Estonian OÜ has been approved by the Business Register. Pay the
state fee and your B-card extract will be issued.

Business Register code:  ${regCode}
Company:                 ${(record.companyName!"")}
Share capital:           ${capitalNumber?string("0.00")} EUR
Founder residency:       ${residencyLabel}
Board members:
${members}
Decision made by:        ${((autoDecision!"")=="approve")?then("automated decision table (DMN)", "manual review by the Business Register")}

Pay the state fee here:
${frontendBaseUrl}/pay/${links.payment(execution)}

Download the state fee invoice here:
${frontendBaseUrl}/invoice/${links.invoice(execution)}

Once payment is received, the B-card extract will be available on the My
processes page of the portal.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

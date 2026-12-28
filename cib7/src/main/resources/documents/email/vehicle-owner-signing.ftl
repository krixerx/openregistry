<#assign partyId = owner.prop("partyId").stringValue()>
<#assign ownerName = "">
<#list (record.additionalOwners)![] as p><#if (p.partyId!"") == partyId><#assign ownerName = p.name!""></#if></#list>
<#assign ownerToken = links.consent(execution, "owner", partyId)>
<#assign applicantName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign confirmUrl = frontendBaseUrl + "/consent/owner/" + ownerToken>
Hello ${ownerName},

${applicantName} has named you as a co-owner of a vehicle registration
with Transpordiamet and needs your signature before it can proceed.

Open this link to review the registration and approve or reject:
${confirmUrl}

If you reject, the case is sent back to ${applicantName} with the reason
you provide. Once every co-owner has signed, any owner can click "Send
to Transport Authority" on the confirmation page to forward the case for
review.

Thanks,
Transpordiamet

<#include "/email/_footer.ftl">

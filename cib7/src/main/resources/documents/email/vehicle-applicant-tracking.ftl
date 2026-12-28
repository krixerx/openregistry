<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign confirmUrl = frontendBaseUrl + "/consent/owner/" + links.consent(execution, "owner", "applicant")>
<#assign extraCount = ((record.additionalOwners)![])?size>
Hi ${record.firstName!""},

Your vehicle registration has been submitted to Transpordiamet and is now
waiting for ${extraCount} co-owner signature<#if extraCount != 1>s</#if>
before it can be reviewed.

Track the signatures and forward the case once everyone has signed:
${confirmUrl}

Your own signature is recorded automatically. Once every co-owner has
signed, any owner can click "Send to Transport Authority" on the page
above.

Thanks,
Transpordiamet

<#include "/email/_footer.ftl">

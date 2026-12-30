<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign payUrl = frontendBaseUrl + "/pay/" + links.payment(execution)>
Hi ${record.firstName!""},

Your vehicle registration with Transpordiamet has been approved. Pay the
state fee to complete the registration. Once the payment is received, your
Vehicle Registration Certificate (tehniline pass) will be issued.

Owner: ${fullName}
Vehicle code: ${objectId!""}
Vehicle value: €${price?string("0.00")}

Pay the state fee here:
${payUrl}

Download the state fee invoice here:
${frontendBaseUrl}/invoice/${links.invoice(execution)}

Thanks,
Transpordiamet

<#include "/email/_footer.ftl">

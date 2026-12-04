<#--
  Email body: vehicle-owner-signing, Spanish variant of vehicle-owner-signing.ftl. Plain text; the
  payload template templates/owner-confirmation-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign ownerName = owner.prop("name").stringValue()>
<#assign ownerEmail = owner.prop("email").stringValue()>
<#assign ownerToken = links.consent(execution, "owner", owner.prop("partyId").stringValue())>
<#assign applicantName = (firstName!"") + " " + (lastName!"")>
<#assign confirmUrl = frontendBaseUrl + "/consent/owner/" + ownerToken>
Hola, ${ownerName}:

${applicantName} indicó que usted es cotitular en un registro de vehículo
ante Transpordiamet y necesita su firma para continuar.

Abra este enlace para revisar el registro y aprobarlo o rechazarlo:
${confirmUrl}

Si lo rechaza, el trámite se devuelve a ${applicantName} con el motivo que
indique. Cuando se hayan registrado todas las firmas de cotitulares,
cualquier titular puede hacer clic en “Enviar para su trámite” en la página
de confirmación para remitir el trámite a revisión.

Atentamente,
Transpordiamet POC

<#include "/email/_footer.ftl">

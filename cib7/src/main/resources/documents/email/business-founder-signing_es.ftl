<#--
  Email body: business-founder-signing, Spanish variant of business-founder-signing.ftl. Plain
  text; the payload template templates/founder-signing-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign founderName = founder.prop("name").stringValue()>
<#assign founderEmail = founder.prop("email").stringValue()>
<#assign founderToken = links.consent(execution, "founder", founder.prop("partyId").stringValue())>
<#assign applicantName = (applicantFirstName!"") + " " + (applicantLastName!"")>
<#assign signUrl = frontendBaseUrl + "/consent/founder/" + founderToken>
Hola, ${founderName}:

${applicantName} indicó que usted es persona cofundadora de ${companyName!""}
y necesita su firma en los estatutos sociales antes de que la OÜ pueda
inscribirse en el Registro Mercantil de Estonia (äriregister).

Abra este enlace para revisar los datos de constitución y aprobarlos o
rechazarlos:
${signUrl}

Si los rechaza, el trámite se devuelve a ${applicantName} con el motivo que
indique. Cuando todas las personas cofundadoras hayan firmado, cualquier
persona fundadora puede hacer clic en “Enviar al registro” en la página de
firma para remitir el trámite al Registro Mercantil.

Atentamente,
Äriregister POC

<#include "/email/_footer.ftl">

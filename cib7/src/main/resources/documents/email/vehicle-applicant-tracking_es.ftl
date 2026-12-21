<#--
  Email body: vehicle-applicant-tracking, Spanish variant of vehicle-applicant-tracking.ftl. Plain
  text; the payload template templates/applicant-tracking-email.json.ftl puts it into the Mailpit
  JSON.
-->
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#assign confirmUrl = frontendBaseUrl + "/consent/owner/" + links.consent(execution, "owner", "applicant")>
<#assign extraCount = ((record.additionalOwners)![])?size>
Hola, ${record.firstName!""}:

Su registro de vehículo se presentó a Transpordiamet. Antes de su revisión,
está a la espera de <#if extraCount == 1>1 firma de cotitular<#else>${extraCount} firmas de cotitulares</#if>.

Siga las firmas y remita el trámite cuando todas estén registradas:
${confirmUrl}

Su propia firma se registra automáticamente. Cuando se hayan registrado
todas las firmas de cotitulares, cualquier titular puede hacer clic en
“Enviar para su trámite” en esa página.

Atentamente,
Transpordiamet

<#include "/email/_footer.ftl">

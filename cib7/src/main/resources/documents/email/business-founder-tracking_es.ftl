<#--
  Email body: business-founder-tracking, Spanish variant of business-founder-tracking.ftl. Plain
  text; the payload template templates/founder-tracking-email.json.ftl puts it into the Mailpit JSON.
-->
<#assign fullName = (record.applicantFirstName!"") + " " + (record.applicantLastName!"")>
<#assign signUrl = frontendBaseUrl + "/consent/founder/" + links.consent(execution, "founder", "applicant")>
<#assign extraCount = additionalFounders.elements()?size>
Hola, ${record.applicantFirstName!""}:

Se presentó su registro de ${record.companyName!""}. Antes de enviarse al Registro
Mercantil, está a la espera de <#if extraCount == 1>la firma de una persona cofundadora<#else>${extraCount} firmas de personas cofundadoras</#if>.

Siga las firmas y remita el trámite cuando todas estén registradas:
${signUrl}

Su propia firma se registra automáticamente. Cuando todas las personas
cofundadoras hayan firmado, cualquier persona fundadora puede hacer clic en
“Enviar al registro” en esa página.

Atentamente,
Äriregister

<#include "/email/_footer.ftl">

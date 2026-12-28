Hola, ${record.applicantFirstName!""} ${record.applicantLastName!""}:

Su empresa quedó inscrita en el Registro Mercantil y el extracto de la
tarjeta B está disponible.

Servicio: Registro de una OÜ en Estonia
Empresa: ${record.companyName!""}
Número de certificado: ${certificateNumber}

Inicie sesión en el portal en ${frontendBaseUrl} y abra la página
“Mis archivos” para descargarlo.

Atentamente,
Äriregister

<#include "/email/_footer.ftl">

<#--
  Email body: vehicle-certificate-ready, Spanish variant of vehicle-certificate-ready.ftl. Plain text; the payload
  template templates/vehicle-certificate-ready-email.json.ftl puts it into the mail-send JSON.
-->
Hola, ${record.firstName!""}:

Su vehículo quedó registrado en Transpordiamet y el certificado de
registro del vehículo está disponible.

Servicio: Registro de vehículos
Número de certificado: ${certificateNumber}

Inicie sesión en el portal en ${frontendBaseUrl} y abra la página
“Mis archivos” para descargarlo.

Atentamente,
Transpordiamet

<#include "/email/_footer.ftl">

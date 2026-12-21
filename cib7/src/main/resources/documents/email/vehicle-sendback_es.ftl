<#--
  Email body: vehicle-sendback, Spanish variant of vehicle-sendback.ftl. Plain text; the payload
  template templates/vehicle-sendback-email.json.ftl puts it into the Mailpit JSON.
-->
Hola, ${record.firstName!""}:

La Autoridad de Transporte devolvió su registro de vehículo para
correcciones.

Motivo: ${sendBackReason!""}

Abra la página “Mis trámites” del portal y vuelva a presentarlo cuando
tenga todo listo.

Atentamente,
Transpordiamet

<#include "/email/_footer.ftl">

<#--
  Email body: vehicle-reviewer-reminder, Spanish variant of vehicle-reviewer-reminder.ftl. Plain
  text; the payload template templates/reviewer-reminder-email.json.ftl puts it into the Mailpit
  JSON.
-->
Un registro de vehículo presentado por ${record.firstName!""} ${record.lastName!""} está a
la espera de la revisión de la Autoridad de Transporte. Abra la página
“Tareas” del portal.

<#include "/email/_footer.ftl">

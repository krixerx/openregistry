<#--
  Email body: vehicle-certificate-ready. Plain text; the payload template templates/vehicle-certificate-ready-email.json.ftl
  puts it into the mail-send JSON. It holds no certificate, no link that opens one and no deep link:
  the reader signs in and opens My files (the page's label in the portal).
-->
Hi ${record.firstName!""},

Your vehicle is registered with Transpordiamet, and the vehicle
registration certificate is ready.

Service: Vehicle Registration
Certificate number: ${certificateNumber}

Sign in to the portal at ${frontendBaseUrl} and open the My files page to
download it.

Thanks,
Transpordiamet

<#include "/email/_footer.ftl">

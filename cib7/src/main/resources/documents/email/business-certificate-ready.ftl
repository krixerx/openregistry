<#--
  Email body: business-certificate-ready. Plain text; the payload template templates/business-certificate-ready-email.json.ftl
  puts it into the mail-send JSON. It holds no certificate, no link that opens one and no deep link:
  the reader signs in and opens My files (the page's label in the portal).
-->
Tere ${record.applicantFirstName!""} ${record.applicantLastName!""},

Your company is entered in the Business Register, and its B-card extract
is ready.

Service: Estonian OÜ Registration
Company: ${record.companyName!""}
Certificate number: ${certificateNumber}

Sign in to the portal at ${frontendBaseUrl} and open the My files page to
download it.

Tervitustega,
Äriregister

<#include "/email/_footer.ftl">

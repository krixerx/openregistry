<#-- No certificate and no link to one, because a mailbox is not a protected place. "My files"
     is the name of the page in the portal. -->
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

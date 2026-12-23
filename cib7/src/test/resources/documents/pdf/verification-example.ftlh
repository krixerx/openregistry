<#-- For DocumentMarksTest and TransientTokenDocumentTest: a certificate that ends with the shared verification block. -->
<#import "/_brand.ftlh" as b>
<@b.page title="Certificate">
  <h1>Certificate</h1>
  <@b.verification token=certificateToken number=certificateNumber issuedOn=certificateIssuedOn
    seed=execution.processInstanceId colour="#1f6b45" heading="Check this certificate" instruction="Scan the code, then compare the details on the page with this paper."
    addressLabel="The page opens at" numberLabel="Certificate number" issuedOnLabel="Issued on" />
</@b.page>

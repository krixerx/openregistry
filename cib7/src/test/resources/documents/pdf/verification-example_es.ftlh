<#-- For DocumentMarksTest and TransientTokenDocumentTest: a certificate that ends with the shared verification block. -->
<#import "/_brand.ftlh" as b>
<@b.page title="Certificado">
  <h1>Certificado</h1>
  <@b.verification token=certificateToken number=certificateNumber issuedOn=certificateIssuedOn
    seed=execution.processInstanceId colour="#1f6b45" heading="Verifique este certificado" instruction="Escanee el código y compare los datos de la página con este documento."
    addressLabel="La página se abre en" numberLabel="Número de certificado" issuedOnLabel="Fecha de emisión" />
</@b.page>

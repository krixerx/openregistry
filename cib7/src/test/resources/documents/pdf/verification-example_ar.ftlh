<#-- For DocumentMarksTest and TransientTokenDocumentTest: a certificate that ends with the shared verification block. -->
<#import "/_brand.ftlh" as b>
<@b.page title="شهادة">
  <h1>شهادة</h1>
  <@b.verification token=certificateToken number=certificateNumber issuedOn=certificateIssuedOn
    seed=execution.processInstanceId colour="#1f6b45" heading="التحقق من هذه الشهادة" instruction="امسح الرمز ضوئيًا، ثم قارن البيانات في الصفحة بهذه الورقة."
    addressLabel="تُفتح الصفحة على" numberLabel="رقم الشهادة" issuedOnLabel="تاريخ الإصدار" />
</@b.page>

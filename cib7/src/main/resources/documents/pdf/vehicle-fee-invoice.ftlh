<#import "/_brand.ftlh" as b>
<#assign fullName = (record.firstName!"") + " " + (record.lastName!"")>
<#-- Also accepts a price that comes as text, like "38,000". -->
<#assign rawPrice = (price!0)>
<#if rawPrice?is_number>
  <#assign vehicleValue = rawPrice>
<#else>
  <#assign vehicleValue = rawPrice?replace(",", "")?replace(" ", "")?replace(" ", "")?replace("$", "")?replace("€", "")?number>
</#if>
<#-- The fee of Task_QuoteFee, which is what the checkout charges. -->
<#assign fee = stateFee>
<#assign reference = execution.processInstanceId>
<@b.page title="State fee invoice" accent="#003c7a">
  <div class="header rule">
    <div>
      <h1>State fee invoice</h1>
      <div class="org">Transpordiamet &mdash; Estonian Transport Authority</div>
    </div>
    <div class="meta">
      Invoice: <strong>SF-${reference?substring(0, 8)?upper_case}</strong><br/>
      Service: Vehicle registration<br/>
      Status: <strong>Awaiting payment</strong>
    </div>
  </div>

  <h2>Registered owner</h2>
  <table>
    <tr><th>Full name</th><td>${fullName}</td></tr>
    <tr><th>Age</th><td>${(record.age!0)}</td></tr>
    <tr><th>Email</th><td><#if (record.applicantEmail!"")?has_content>${record.applicantEmail}<#else>&mdash;</#if></td></tr>
  </table>

  <h2>Vehicle</h2>
  <table>
    <tr><th>Make &amp; model</th><td>${(vehicleMake!"")} ${(vehicleModel!"")}</td></tr>
    <tr><th>Year</th><td>${(vehicleYear!0)} <#if (vehicleAgeYears!0) gt 0>(${vehicleAgeYears} years old)</#if></td></tr>
    <tr><th>Fuel type</th><td><#if vehicleFuelType?has_content>${vehicleFuelType}<#else>&mdash;</#if></td></tr>
    <tr><th>VIN</th><td>${(objectId!"")}</td></tr>
    <tr><th>Declared value</th><td>&euro;${vehicleValue?string("0.00")}</td></tr>
  </table>

  <h2>Payment details</h2>
  <table>
    <tr><th>Recipient</th><td>Transpordiamet</td></tr>
    <tr><th>IBAN</th><td>EE89 3300 3334 1110 3007</td></tr>
    <tr><th>Reference number</th><td>${reference}</td></tr>
  </table>

  <div class="amount-due">
    Amount due
    <strong>&euro;${fee?string("0.00")}</strong>
  </div>

  <div class="footer">
    Auto-generated document &mdash; no signature required. Process instance: ${reference}.
  </div>
</@b.page>

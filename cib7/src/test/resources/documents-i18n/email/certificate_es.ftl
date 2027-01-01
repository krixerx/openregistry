<#import "/_layout.ftl" as layout>
<#import "/_labels.ftl" as labels>
<@layout.page title=labels.heading>
<p>Tasa ${amount?string("0.00")} de ${year}</p>
</@layout.page>

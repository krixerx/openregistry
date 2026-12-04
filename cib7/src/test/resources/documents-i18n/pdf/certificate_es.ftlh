<#import "/_layout.ftlh" as layout>
<#import "/_labels.ftlh" as labels>
<@layout.page title=labels.heading>
<p>Tasa ${amount?string("0.00")} de ${year}</p>
</@layout.page>

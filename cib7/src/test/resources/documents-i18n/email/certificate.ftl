<#import "/_layout.ftl" as layout>
<#import "/_labels.ftl" as labels>
<@layout.page title=labels.heading>
<p>Fee ${amount?string("0.00")} for ${year}</p>
</@layout.page>

<#import "/_layout.ftlh" as layout>
<#import "/_labels.ftlh" as labels>
<@layout.page title=labels.heading>
<p>Fee ${amount?string("0.00")} for ${year}</p>
</@layout.page>

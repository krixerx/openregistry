#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/business-fee-invoice_es.json")
#let data = input.data
#let accent = rgb("#0b6e4f")

#show: page-of.with(
  input,
  lang: "es",
  title: "Factura de la tarifa estatal",
  issued-through: "Emitido mediante",
  logo-alt: "Logotipo de " + input.brand.name,
)

#header(
  accent,
  rule: 2pt + accent,
  [Factura de la tarifa estatal],
  [Registro Mercantil de Estonia (Äriregister)],
  [
    Factura: *RF-#upper(input.reference.slice(0, 8))* \
    Servicio: Registro de una OÜ (vía rápida) \
    Estado: *Pendiente de pago*
  ],
)

#section(accent)[Persona fundadora]
#fields(
  ([Nombre completo], entered(data.founder.fullName)),
  ([Correo electrónico], or-dash(data.founder.at("email", default: none))),
)

#section(accent)[Empresa]
#fields(
  ([Nombre de la empresa], entered(data.company.name)),
  ([Código de registro], [1#input.reference.replace("-", "").slice(0, 7)]),
  ([Capital social], euro(data.company.shareCapital)),
)

#section(accent)[Datos de pago]
#fields(
  ([Beneficiario], [Äriregister (Justiitsministeerium)]),
  ([IBAN], [EE76 1010 2200 2401 4115]),
  ([Número de referencia], entered(input.reference)),
)

#amount-due(accent, [Monto a pagar], data.stateFee)

#footer[Documento generado automáticamente: no requiere firma. Instancia del proceso: #entered(input.reference).]

#import "/templates/openregistry/_layout.typ": *

#let input = json("/data/openregistry/business-fee-invoice.json")
#let data = input.data
#let accent = rgb("#0b6e4f")

#show: page-of.with(
  input,
  lang: "en",
  title: "State fee invoice",
  issued-through: "Issued through",
  logo-alt: "Logo of " + input.brand.name,
)

#header(
  accent,
  rule: 2pt + accent,
  [State fee invoice],
  [Äriregister — Estonian Business Register],
  [
    Invoice: *RF-#upper(input.reference.slice(0, 8))* \
    Service: OÜ registration (fast-track) \
    Status: *Awaiting payment*
  ],
)

#section(accent)[Founder]
#fields(
  ([Full name], entered(data.founder.fullName)),
  ([Email], or-dash(data.founder.at("email", default: none))),
)

#section(accent)[Company]
#fields(
  ([Company name], entered(data.company.name)),
  ([Registration code], [1#input.reference.replace("-", "").slice(0, 7)]),
  ([Share capital], euro(data.company.shareCapital)),
)

#section(accent)[Payment details]
#fields(
  ([Recipient], [Äriregister (Justiitsministeerium)]),
  ([IBAN], [EE76 1010 2200 2401 4115]),
  ([Reference number], entered(input.reference)),
)

#amount-due(accent, [Amount due], data.stateFee)

#footer[Auto-generated document — no signature required. Process instance: #entered(input.reference).]

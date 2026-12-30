// The shared parts of every document: page, headings, fields and the verification block.
// Texts have no defaults, so a template cannot print those of another language by mistake.

#let grey = rgb("#555555")
#let rule-colour = rgb("#dddddd")
// Amiri before the bundled Noto Sans Arabic, whose letters do not copy as entered.
#let fallbacks = ("Amiri", "Noto Sans CJK SC")
#let body-fonts = ("Source Sans 3", ..fallbacks)
#let mono-fonts = ("Noto Sans Mono", ..fallbacks)

/// A text from the data. In Spanish, Typst would repeat a hyphen at a line break, and the value
/// would no longer print as entered; the language of a name is unknown anyway.
#let entered(value) = text(lang: "und", hyphenate: false, value)

#let code(value) = text(font: mono-fonts, size: 0.92em, entered(value))

/// Two decimals and a point in every language, as the portal prints amounts.
#let euro(amount) = {
  let cents = int(calc.round(amount * 100))
  let rest = str(calc.rem(cents, 100))
  "€" + str(calc.quo(cents, 100)) + "." + if rest.len() < 2 { "0" } + rest
}

/// `2026-12-23` as `23/12/2026`.
#let day(iso) = iso.split("-").rev().join("/")

#let or-dash(value) = if value == none or value == "" { [—] } else { entered(value) }

/// A text in the second language of a certificate.
#let also(lang, body, size: 0.8em) = text(lang: lang, size: size, weight: "regular", fill: grey, body)

/// The page, its title and the line that names the portal.
#let page-of(input, lang: none, title: none, issued-through: none, logo-alt: none, also-issued-through: none, body) = {
  set document(title: title)
  set page(paper: "a4", margin: (x: 17mm, y: 13mm))
  set text(lang: lang, size: 10.5pt, font: body-fonts, fill: rgb("#1a1a1a"), overhang: false)
  set par(leading: 0.55em, spacing: 0.9em)
  set list(indent: 0.4em, spacing: 0.7em)
  let brand = input.brand
  grid(
    columns: (auto, 1fr),
    column-gutter: 3mm,
    align: horizon,
    if brand.logo != none {
      image(bytes(brand.logo.bytes), format: brand.logo.format, height: 7.5mm, alt: logo-alt)
    },
    text(size: 9pt, fill: grey)[
      #issued-through #brand.name
      #if also-issued-through != none [\ #also(..also-issued-through.pos(), size: 0.9em) ]
    ],
  )
  v(1mm)
  body
}

/// The bordered part of a certificate.
#let certificate-frame(accent, body) = block(
  width: 100%,
  stroke: 1.5pt + accent,
  radius: 4pt,
  inset: (x: 9mm, top: 6mm, bottom: 5mm),
  body,
)

/// The title and authority on the left, `meta` on the right.
#let header(accent, title, authority, meta, rule: 0.5pt + rule-colour) = {
  block(width: 100%, stroke: (bottom: rule), inset: (bottom: 3.5mm), below: 4.5mm, grid(
    columns: (1fr, auto),
    column-gutter: 6mm,
    {
      show heading: set text(size: 17pt, fill: accent)
      show heading: set block(below: 2.2mm)
      heading(level: 1, title)
      text(size: 9.5pt, fill: grey, authority)
    },
    align(right, text(size: 9.5pt, fill: grey, meta)),
  ))
}

#let section(accent, title) = {
  show heading: set text(size: 11pt, fill: accent)
  show heading: set block(above: 4.5mm, below: 2.8mm)
  heading(level: 2, title)
}

/// Label and value pairs. A definition list, because Typst tags no row headers in a table.
#let fields(..rows) = {
  let label-width = 48mm
  set strong(delta: 0)
  set terms(separator: none, hanging-indent: label-width, spacing: 2.8mm)
  terms(..rows.pos().map(((label, value)) => {
    let (main, other) = if type(label) == array { label } else { (label, none) }
    let term = box(width: label-width, text(fill: grey, main + if other != none [\ #other]))
    // In a box of its own, a value that wraps does not start its second line below the label.
    terms.item(term, box(width: 1fr, value))
  }))
}

/// Who issued a certificate, and for which case.
#let stamp(left, right) = block(
  width: 100%,
  above: 5mm,
  stroke: (top: 0.5pt + rule-colour),
  inset: (top: 3mm),
  text(size: 9pt, fill: grey, grid(columns: (1fr, auto), column-gutter: 6mm, left, align(end, right))),
)

#let amount-due(accent, label, amount) = block(
  width: 100%,
  breakable: false,
  above: 8mm,
  fill: accent.lighten(93%),
  stroke: (left: 3pt + accent),
  inset: (x: 5mm, y: 4mm),
)[
  #label \
  #text(size: 16pt, fill: accent, strong(euro(amount)))
]

#let footer(body) = block(
  width: 100%,
  above: 10mm,
  stroke: (top: 0.5pt + rule-colour),
  inset: (top: 3mm),
  text(size: 8.5pt, fill: grey, body),
)

/// How anyone checks the certificate. It never stands on a page of its own.
#let verification(input, certificate, qr-alt: none, rosette-alt: none, heading: none, instruction: none, address: none, number: none, issued-on: none) = {
  let line(label, value) = [#label: #text(fill: rgb("#1a1a1a"), value)]
  block(width: 100%, breakable: false, above: 5mm, stroke: (top: 0.5pt + rule-colour), inset: (top: 4mm), grid(
    columns: (30mm, 1fr, 30mm),
    column-gutter: 6mm,
    align: horizon,
    image(bytes(input.marks.qr), format: "svg", width: 30mm, alt: qr-alt),
    text(size: 9pt, fill: rgb("#444444"))[
      #strong(heading)

      #instruction

      #line(address, entered(input.portal)) \
      #line(number, code(certificate.number)) \
      #line(issued-on, day(certificate.issuedOn))
    ],
    image(bytes(input.marks.rosette), format: "svg", width: 30mm, alt: rosette-alt),
  ))
}

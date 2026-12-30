---
name: document-renderer-conventions
description: Rules for writing, changing or reviewing PDF templates and the image that renders them: document-renderer/ (Typst templates, fonts, Dockerfile) and the descriptors, schemas and examples in document-service/. Use before adding or changing a PDF document, updating pdfgenrs or a font, when a PDF misses text or a render fails, and when running /review.
---

# document-renderer conventions

`document-renderer/` is `pdfgenrs` with our Typst templates. The document service builds its input,
calls it and files the PDF. How to add a document: `docs/service-files.md`, "PDF documents".

Severity: **BLOCKER P1** is a security or data-integrity fault, **BLOCKER P2** a fault that breaks
behaviour, **BLOCKER P3** a quality fault; all three block a commit. **WARNING** needs a stated reason
to skip. **INFO** is advice. `/review` uses these levels.

## Rules

| ID | Severity | Rule |
|---|---|---|
| DR1 | BLOCKER P1 | The renderer has no auth: it stays on `documents-render` with the document service alone, with no port and no way out (`NetworkTest`) |
| DR2 | BLOCKER P1 | Nothing the renderer answers or logs is passed on or logged by us except its error type: the rest can hold a person's name |
| DR3 | BLOCKER P1 | A certificate's token never reaches the renderer as text, only inside the finished QR code |
| DR4 | BLOCKER P2 | A value from the data is printed with `entered(..)` or `code(..)`, see [DR4](#dr4) |
| DR5 | BLOCKER P2 | A template takes data only from its own JSON file, never builds markup from it (`eval`), and calculates no fact: it may format |
| DR6 | BLOCKER P2 | Text uses the font lists of `_layout.typ`: a character no font has stops the document, and the order of the Arabic fonts matters, see [DR6](#dr6) |
| DR7 | BLOCKER P2 | Every image has an alternative text in the document's language, labels and values are Typst `terms`, and a passage in another language is marked with it |
| DR8 | BLOCKER P2 | A template has a variant in every language of the portal, a descriptor, a schema that refuses unknown fields, and a `short` and a `long` example |
| DR9 | BLOCKER P2 | `pdfgenrs`, veraPDF and the fonts are pinned by digest, checksum or commit, and the licence list follows the version |
| DR10 | WARNING | Look at the PDFs in `document-service/target/rendered/` after a change; the check does not see an ugly page |

## Details

### DR4

In a Spanish text Typst repeats a hyphen at a line break, as Spanish spelling asks. A long name such as
`Fernández-Villaverde` then prints and copies with two hyphens, so the certificate no longer shows the
name that is in the register. `entered(..)` gives the value no language and turns hyphenation off.
English pages do not show the fault, and short names hide it, so the `long` examples have a different
hyphenated value in every field.

A value that wraps must also sit in a box of its own (`fields` does this), or its second line starts
below the label's translation.

### DR6

The bundled Noto Sans Arabic draws a dotted letter as a base and a dot, and both come out as text, so
a copied name has doubled letters. Amiri does not, and therefore stands before it. Readers still
differ in the order of Arabic words, so the check looks for each word by itself.

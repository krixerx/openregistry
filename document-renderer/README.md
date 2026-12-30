# document-renderer

Turns our Typst templates into PDF. It is [pdfgenrs](https://github.com/navikt/pdfgenrs), pinned by
version and digest, with `templates/` and the fonts it lacks. Only the document service calls it, on
a network of its own; what a caller sends and how a template is approved is in
[the document service's README](../document-service/README.md#creating-a-pdf).

| Folder | Holds |
|---|---|
| `templates/openregistry/` | `<name>.typ` in English, `<name>_<lang>.typ` for every other language, `_layout.typ` with the shared parts |
| `licences/` | the licences of the fonts and of `pdfgenrs` with its Rust packages |
| `test/run-tests.sh` | the check of the finished PDFs |

The fonts are not in git: the build downloads them from pinned commits and compares their checksums.

## Checking

```bash
sh document-renderer/test/run-tests.sh      # needs Docker, JDK 25 and Maven
```

It builds the image and runs the document service's tests tagged `renderer`: every example in
`document-service/src/test/resources/examples/`, in every language, with the input the service really
builds. They check the texts, the language, the title, the page count, the texts of the images, that
the QR code opens the right address, and with veraPDF that each PDF meets PDF/UA-1 and PDF/A-2a.
The PDFs stay in `document-service/target/rendered/`; look at them after changing a template.

What the check cannot see is a person's to judge: the look on paper, and how a screen reader reads it.

## Updating pdfgenrs or a font

Change the version and digest in the `Dockerfile` (or a font's commit and checksum), run
`python scripts/list-renderer-licences.py > document-renderer/licences/rust-packages.md`, and run the
check, which fails when that list is for another version. A package with a new kind of licence needs a
decision.

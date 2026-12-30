# The document renderer: pdfgenrs with our templates and the fonts it lacks. No shell inside.

FROM ghcr.io/navikt/pdfgenrs:1.0.66@sha256:7a0c54bd6b8be6ba7dba0227cd0f06b43626a9325b66f3001b6c158aa404c7fd

ADD --chmod=0644 --checksum=sha256:ab391c4147d054c48976e98322ad0eefe1427aa0e0502a12a4c75d80a70cfcd7 https://raw.githubusercontent.com/google/fonts/c29af71b7353b0de06f47579a7d0ed1091d82664/ofl/amiri/Amiri-Regular.ttf /app/fonts/
ADD --chmod=0644 --checksum=sha256:cfccb794268e7d573d857e6d6a67f89cf8a053e8ffd85dfa0c8ec1bb36fc4827 https://raw.githubusercontent.com/google/fonts/c29af71b7353b0de06f47579a7d0ed1091d82664/ofl/amiri/Amiri-Bold.ttf /app/fonts/
ADD --chmod=0644 --checksum=sha256:2c76254f6fc379fddfce0a7e84fb5385bb135d3e399294f6eeb6680d0365b74b https://raw.githubusercontent.com/notofonts/noto-cjk/a99a4354c68964f6bfac488d01010b1fb6d9178a/Sans/OTF/SimplifiedChinese/NotoSansCJKsc-Regular.otf /app/fonts/
ADD --chmod=0644 --checksum=sha256:b5f0d1a190a7f9b43c310a8850630af12553df32c4c050543f9059732d9b4c0a https://raw.githubusercontent.com/notofonts/noto-cjk/a99a4354c68964f6bfac488d01010b1fb6d9178a/Sans/OTF/SimplifiedChinese/NotoSansCJKsc-Bold.otf /app/fonts/
ADD --chmod=0644 --checksum=sha256:db4d43374dcaf3d613296f6305c98b6c6a6a479fafa0c59fc4b5f3d3fafbf7d0 https://raw.githubusercontent.com/notofonts/notofonts.github.io/3a2262c1710440df154ef613c8d7a206c51035d8/fonts/NotoSansMono/hinted/ttf/NotoSansMono-Regular.ttf /app/fonts/
ADD --chmod=0644 --checksum=sha256:036922e0b16d008fec7ced395a26c8bc6b110cc15cdb8b7757c433ff1864959b https://raw.githubusercontent.com/notofonts/notofonts.github.io/3a2262c1710440df154ef613c8d7a206c51035d8/fonts/NotoSansMono/hinted/ttf/NotoSansMono-Bold.ttf /app/fonts/

COPY licences /app/licences
COPY templates /app/templates

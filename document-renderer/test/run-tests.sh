#!/bin/sh
# Renders every example of the document service with this image and checks the PDFs. Needs Docker
# and a JDK 25 with Maven.
set -eu

module=$(cd "$(dirname "$0")/.." && pwd)
image=openregistry-document-renderer:test

version=$(sed -n 's/^FROM .*pdfgenrs:\([0-9.]*\)@.*/\1/p' "$module/Dockerfile")
grep -qxF "# Rust packages in pdfgenrs $version" "$module/licences/rust-packages.md" || {
  echo "licences/rust-packages.md is not for pdfgenrs $version; run"
  echo "python scripts/list-renderer-licences.py > document-renderer/licences/rust-packages.md"
  exit 1
}

docker build -q -t "$image" "$module" >/dev/null
mvn -B -f "$module/../document-service/pom.xml" test \
  -Dgroups=renderer -DexcludedGroups= -Drenderer.image="$image"

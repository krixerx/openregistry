"""Lists the Rust packages of the pinned pdfgenrs and their licences.

Usage: python scripts/list-renderer-licences.py > document-renderer/licences/rust-packages.md
"""

import io
import re
import sys
import tarfile
import tomllib
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

DOCKERFILE = Path(__file__).parent.parent / "document-renderer" / "Dockerfile"
# Taken from git, so crates.io has no licence for them; read from their Cargo.toml.
FROM_GIT = {"citationberg": "MIT OR Apache-2.0"}


def fetch(url):
    request = urllib.request.Request(url, headers={"User-Agent": "licence-list"})
    for attempt in range(3):
        try:
            return urllib.request.urlopen(request, timeout=25).read()
        except OSError:
            if attempt == 2:
                raise


def licence(package):
    name, version = package["name"], package["version"]
    if not package.get("source", "").startswith("registry+"):
        return FROM_GIT[name]
    crate = fetch(f"https://static.crates.io/crates/{name}/{name}-{version}.crate")
    manifest = tarfile.open(fileobj=io.BytesIO(crate)).extractfile(f"{name}-{version}/Cargo.toml")
    stated = tomllib.loads(manifest.read().decode())["package"]
    return stated.get("license") or f"see {stated['license-file']} in the package"


def main():
    sys.stdout.reconfigure(encoding="utf-8", newline="\n")
    release = re.search(r"^FROM ghcr\.io/navikt/pdfgenrs:([\d.]+)@", DOCKERFILE.read_text(), re.M)[1]
    lock = fetch(f"https://raw.githubusercontent.com/navikt/pdfgenrs/{release}/Cargo.lock").decode()
    packages = [p for p in tomllib.loads(lock)["package"] if p["name"] != "pdfgenrs"]
    with ThreadPoolExecutor(24) as pool:
        licences = list(pool.map(licence, packages))
    print(f"# Rust packages in pdfgenrs {release}\n")
    print("Written by `scripts/list-renderer-licences.py`. The source of each is on")
    print("`https://crates.io/crates/<name>/<version>`, unchanged.\n")
    print("| Package | Version | Licence |\n|---|---|---|")
    for package, stated in zip(packages, licences):
        print(f"| {package['name']} | {package['version']} | {stated} |")


if __name__ == "__main__":
    main()

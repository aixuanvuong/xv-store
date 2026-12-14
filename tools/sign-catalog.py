#!/usr/bin/env python3
"""Sign docs/catalog.json for XV Store catalog updates.

The app verifies SHA256withECDSA (EC P-256) against the public key embedded in
Data.kt (CatalogUpdate.KEY). The private key lives outside the repo at
~/workspace/build-tools/keystore/xv-catalog-signing.pem (created on first run,
chmod 600, never committed, never printed).

Writes docs/catalog.sig (base64) and docs/version.json, then verifies the
signature with the public key before reporting success. Also prints the
public key (base64 DER) so it can be pasted into Data.kt when rotating keys.

Usage: python3 tools/sign-catalog.py [--key PATH]
"""
import argparse
import base64
import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_KEY = Path.home() / "workspace/build-tools/keystore/xv-catalog-signing.pem"


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, check=True, **kw)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--key", default=str(DEFAULT_KEY))
    args = ap.parse_args()
    key = Path(args.key).expanduser()

    catalog = ROOT / "docs/catalog.json"
    if not catalog.exists():
        print("docs/catalog.json missing; run tools/build-catalog.py first", file=sys.stderr)
        return 1
    data = catalog.read_bytes()
    meta = json.loads(data)

    if not key.exists():
        key.parent.mkdir(parents=True, exist_ok=True)
        run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", str(key)])
        os.chmod(key, 0o600)
        print(f"created new EC P-256 signing key at {key} (chmod 600)")

    sig = run(["openssl", "dgst", "-sha256", "-sign", str(key)], input=data).stdout
    pub_pem = run(["openssl", "ec", "-in", str(key), "-pubout"]).stdout
    pub_der = run(["openssl", "ec", "-in", str(key), "-pubout", "-outform", "DER"]).stdout

    # Verify before writing anything the app will trust.
    tmp_pub = ROOT / "docs/.pub.pem.tmp"
    tmp_sig = ROOT / "docs/.raw.sig.tmp"
    try:
        tmp_pub.write_bytes(pub_pem)
        tmp_sig.write_bytes(sig)
        run(["openssl", "dgst", "-sha256", "-verify", str(tmp_pub),
             "-signature", str(tmp_sig), str(catalog)])
    finally:
        tmp_pub.unlink(missing_ok=True)
        tmp_sig.unlink(missing_ok=True)

    (ROOT / "docs/catalog.sig").write_text(base64.b64encode(sig).decode() + "\n")
    (ROOT / "docs/version.json").write_text(
        json.dumps({"generated": meta["generated"], "apps": len(meta["apps"])}) + "\n"
    )
    print(f"signed docs/catalog.json ({len(meta['apps'])} apps, generated {meta['generated']}); signature verified")
    print("public key (base64 DER, for Data.kt CatalogUpdate.KEY):")
    print(base64.b64encode(pub_der).decode())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

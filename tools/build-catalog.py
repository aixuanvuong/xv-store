#!/usr/bin/env python3
"""Build the XV Store curated catalog from the upstream Open Shelf snapshot.

Reads catalog/selection.json (repo + room + packs) and catalog/upstream.json.gz
(metadata snapshot), validates every pick, and writes docs/catalog.json plus
the bundled app/src/main/assets/catalog.json. Metadata is copied unchanged
except the room remapping recorded in selection.json. Hand-written
"playstore_apps" entries (source=playstore, verified TV package names) are
appended as-is with empty apks/releases: they install through Google Play.

Usage: python3 tools/build-catalog.py [--generated YYYY-MM-DD]
Then sign with: python3 tools/sign-catalog.py
"""
import argparse
import copy
import gzip
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
STREAMS = re.compile(
    r"iptv|\bm3u8?\b|xtream|debrid|torbox|torrserv|stremio|cloudstream|live ?tv\b|电视直播|直播源|tvbox",
    re.IGNORECASE,
)


def load_upstream():
    gz = ROOT / "catalog/upstream.json.gz"
    plain = ROOT / "catalog/upstream.json"
    if gz.exists():
        return json.loads(gzip.decompress(gz.read_bytes()))
    return json.loads(plain.read_text())


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--generated", help="override generated date (YYYY-MM-DD)")
    args = ap.parse_args()

    selection = json.loads((ROOT / "catalog/selection.json").read_text())
    upstream = load_upstream()
    by_repo = {a["repo"]: a for a in upstream["apps"]}
    generated = args.generated or selection["generated"]

    apps, errors = [], []
    for pick in selection["apps"]:
        repo = pick["repo"]
        src = by_repo.get(repo)
        if src is None:
            errors.append(f"{repo}: not in upstream catalog")
            continue
        if src.get("archived"):
            errors.append(f"{repo}: archived upstream")
        if not src.get("apks"):
            errors.append(f"{repo}: no APKs")
        if (src.get("minSdk") or 0) > 26:
            errors.append(f"{repo}: minSdk {src.get('minSdk')} > 26")
        hay = " ".join(str(src.get(k, "")) for k in ("name", "note", "desc", "repo", "package"))
        if STREAMS.search(hay + " " + str(src.get("topics"))):
            errors.append(f"{repo}: matches IPTV/stream blocklist")
        app = copy.deepcopy(src)
        app["room"] = pick["room"]
        apps.append(app)

    for pick in selection.get("playstore_apps", []):
        pkg = pick.get("package", "")
        if not re.fullmatch(r"[a-zA-Z][\w]*(\.[a-zA-Z][\w]*)+", pkg):
            errors.append(f"playstore {pkg!r}: bad package name")
            continue
        if any(a.get("package") == pkg for a in apps):
            errors.append(f"playstore {pkg}: package already in catalog")
            continue
        hay = " ".join(str(pick.get(k, "")) for k in ("name", "note", "desc", "maker"))
        if STREAMS.search(hay):
            errors.append(f"playstore {pkg}: matches IPTV/stream blocklist")
        apps.append({
            "id": "play-" + pkg.replace(".", "-"),
            "source": "playstore",
            "repo": f"playstore/{pkg}",
            "name": pick["name"],
            "package": pkg,
            "versionCode": 0,
            "versionName": None,
            "minSdk": pick.get("minSdk"),
            "room": pick["room"],
            "note": pick["note"],
            "desc": pick.get("desc", ""),
            "maker": pick["maker"],
            "stars": 0,
            "licence": None,
            "archived": False,
            "topics": [],
            "downloads": 0,
            "perms": [],
            "version": "",
            "date": "",
            "certSha256": None,
            "art": {},
            "apks": [],
            "releases": [],
        })

    chosen = {a["repo"] for a in apps}
    for pack in selection["packs"]:
        missing = [r for r in pack["repos"] if r not in chosen]
        if missing:
            errors.append(f"pack {pack['id']}: repos not selected: {missing}")

    if errors:
        print("catalog validation failed:", file=sys.stderr)
        for e in errors:
            print(" -", e, file=sys.stderr)
        return 1

    catalog = {
        "generated": generated,
        "apps": apps,
        "packs": selection["packs"],
        "trendSince": upstream.get("trendSince"),
    }
    text = json.dumps(catalog, ensure_ascii=False, separators=(",", ":")) + "\n"
    for out in (ROOT / "docs/catalog.json", ROOT / "app/src/main/assets/catalog.json"):
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(text)
        print(f"wrote {out.relative_to(ROOT)} ({len(text)} bytes)")
    print(f"catalog: {len(apps)} apps, {len(selection['packs'])} packs, generated {generated}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Package-normalized three-way file comparison between upstream mpvRx and QuantumMPV.

mpvRx lives in app.gyrolet.mpvrx and QuantumMPV in com.quantummpv.app, so a plain diff reports every
Kotlin file as different. This maps upstream paths and package names onto QuantumMPV's, then sorts
every file by what happened to it since the last shared commit. It reads git objects only and
changes nothing. See docs/UPSTREAM_SYNC_INVENTORY.md.

  git clone https://github.com/Riteshp2001/mpvRx /tmp/mpvRx
  python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0
  python3 tools/upstream_sync_compare.py /tmp/mpvRx v3.2.0 --list upstream-changed-only
"""
from __future__ import annotations

import argparse
import collections
import hashlib
import io
import subprocess
import tarfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MERGE_BASE = "a83c34932760eb0b20b54bbecda2e232b8ff1946"  # upstream v2.2.2, the last shared commit
RENAMES = ((b"app.gyrolet.mpvrx", b"com.quantummpv.app"), (b"app/gyrolet/mpvrx", b"com/quantummpv/app"))
AREAS = (
    ("app/src/main/java/", "kotlin"),
    ("app/src/test/", "tests"),
    ("app/src/androidTest/", "tests"),
    ("app/src/main/res/", "res"),
    ("app/src/main/assets/", "assets"),
    ("app/src/", "other-src"),
    (".github/", "ci"),
    ("website/", "site-docs"),
    ("fastlane/", "site-docs"),
    ("docs/", "site-docs"),
)


def normalize(data: bytes) -> bytes:
    for old, new in RENAMES:
        data = data.replace(old, new)
    return data


def tree(repo: Path, ref: str, upstream: bool) -> dict[str, str]:
    """Map of path to content hash for every file at ref."""
    archive = subprocess.run(["git", "-C", str(repo), "archive", ref], check=True, capture_output=True).stdout
    files = {}
    with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
        for member in tar:
            if not member.isfile():
                continue
            data = tar.extractfile(member).read()
            path = member.name
            if upstream:
                data, path = normalize(data), normalize(path.encode()).decode()
            files[path] = hashlib.sha1(data).hexdigest()
    return files


def classify(base: str | None, upstream: str | None, target: str | None) -> str:
    if upstream == target:
        return "identical" if upstream else "deleted-in-both"
    if base is None:
        return "added-in-both-differently" if upstream and target else "upstream-only" if upstream else "quantummpv-only"
    if upstream is None:
        return "upstream-deleted-quantummpv-" + ("changed" if target != base else "unchanged")
    if target is None:
        return "quantummpv-deleted-upstream-" + ("changed" if upstream != base else "unchanged")
    if upstream == base:
        return "quantummpv-changed-only"
    return "upstream-changed-only" if target == base else "changed-in-both"


def area(path: str) -> str:
    return next((name for prefix, name in AREAS if path.startswith(prefix)), "build-root")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("upstream_repo", type=Path, help="a local clone of Riteshp2001/mpvRx")
    parser.add_argument("upstream_ref", help="upstream tag or commit to compare, for example v3.2.0")
    parser.add_argument("--base", default=MERGE_BASE, help="last shared commit (default: %(default)s)")
    parser.add_argument("--target", default="HEAD", help="QuantumMPV ref (default: %(default)s)")
    parser.add_argument("--list", metavar="CATEGORY", help="print the files of one category instead of the table")
    args = parser.parse_args()

    base = tree(args.upstream_repo, args.base, upstream=True)
    upstream = tree(args.upstream_repo, args.upstream_ref, upstream=True)
    target = tree(ROOT, args.target, upstream=False)
    categories = collections.defaultdict(list)
    for path in sorted(set(base) | set(upstream) | set(target)):
        categories[classify(base.get(path), upstream.get(path), target.get(path))].append(path)

    if args.list:
        print("\n".join(categories.get(args.list, [])))
        return
    areas = sorted({area(path) for paths in categories.values() for path in paths})
    print(f"{'category':38}" + "".join(f"{name:>11}" for name in areas) + f"{'total':>8}")
    for category in sorted(categories):
        counts = collections.Counter(area(path) for path in categories[category])
        row = "".join(f"{counts.get(name, 0):>11}" for name in areas)
        print(f"{category:38}{row}{len(categories[category]):>8}")


if __name__ == "__main__":
    main()

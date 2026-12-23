#!/usr/bin/env python3
"""Offline checks for tools/upstream_sync.py: classification, keyed strings merge, flags and config consistency."""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import upstream_sync as u  # noqa: E402

# classify: same vocabulary as upstream_sync_compare.py
assert u.classify("b", "b", "b") == "identical"
assert u.classify("b", "u", "b") == "upstream-changed-only"
assert u.classify("b", "u", "t") == "changed-in-both"
assert u.classify("b", "b", "t") == "quantummpv-changed-only"
assert u.classify(None, "u", None) == "upstream-only"
assert u.classify("b", None, "b") == "upstream-deleted-quantummpv-unchanged"
assert u.classify("b", "u", None) == "quantummpv-deleted-upstream-changed"

# keyed strings merge: add missing keys, take upstream-only edits, keep QuantumMPV's value when both edited
res = lambda *e: ("<resources>\n" + "".join(f'    <string name="{k}">{v}</string>\n' for k, v in e) + "</resources>\n").encode()
base = res(("a", "1"), ("b", "1"), ("c", "1"))
cur = res(("a", "1"), ("b", "Q"), ("c", "Q"))
up = res(("a", "2"), ("b", "2"), ("c", "1"), ("d", "mpvRx new"))
kept, merged, st = u.merge_strings(cur, base, up)
m = u.entries(merged)
assert m["a"].endswith(">2</string>") and m["b"].endswith(">Q</string>") and m["c"].endswith(">Q</string>") and "d" in m
assert (kept, st) == (1, {"added": 1, "updated": 1, "brand": 1})
assert merged.rstrip().endswith(b"</resources>")
assert u.merge_strings(cur, cur, cur)[1] == cur  # no-op keeps bytes

# version catalog parsing
toml = '[versions]\nmpvlib = "1.1.11.1"\n[libraries]\nmpvlib-standard = { module = "x:mpvlib", version.ref = "mpvlib" }\n[plugins]\n'
v = u.toml_versions(toml)
assert v["versions:mpvlib"] == "1.1.11.1" and v["libraries:mpvlib-standard"] == "x:mpvlib@mpvlib"

# commit flags
assert u.commit_flags("fix(secure-folder): sanitize path traversal", []) == "security"
assert u.commit_flags("chore: bump", ["gradle/libs.versions.toml", "app/schemas/x/30.json"]) == "migration;deps"
assert u.commit_flags("refactor: tidy", []) == ""

# declarations feed the unresolved-import check
pkg, names = u.decls("package com.quantummpv.app.ui.x\n\ninternal class Foo\nprivate fun <T> List<T>.bar() = 1\nconst val BAZ = 1\n")
assert pkg == "com.quantummpv.app.ui.x" and {"Foo", "bar", "BAZ"} <= names
assert u.RES.findall("android.R.string.ok R.string.cancel") == [("string", "cancel")]

# portability thresholds
row = lambda **k: {"status": "conflict", "conflicts": 1, "delta": 10, "flags": "", **k}
assert u.portability(row()) == "adapt-small"
assert u.portability(row(conflicts=5, delta=300)) == "adapt-large"
assert u.portability(row(conflicts=9)) == "architectural"
assert u.portability(row(status="clean")) == "clean-patch"
assert u.portability(row(status="clean", flags="cross-group-dep;")) == "clean-needs-other-group"
assert u.portability(row(status="new-file", flags="binary;")) == "binary-review"

# config consistency: every group has metadata and acceptance, every feature points at a group, regexes compile
c = u.cfg()
ids = {g["id"] for g in c["groups"]}
assert ids == set(c["wg_meta"]), ids ^ set(c["wg_meta"])
assert all(f["wg"] in ids and f["probes"] and f["release"] in c["releases"] for f in c["features"])
assert all(m["accept"]["unit"] and m["accept"]["manual"] for m in c["wg_meta"].values())
g = u.Groups(c)
assert g.of("app/src/main/java/com/quantummpv/app/ui/player/controls/A.kt") == "WG-03-player-controls-ui"
assert g.of("app/src/main/java/com/quantummpv/app/ui/player/PlayerActivity.kt") == "WG-02-player-core"
assert g.of("app/src/sideload/java/com/quantummpv/app/domain/torrent/T.kt") == "WG-11-ytdlp-torrent-flavors"
assert g.of(".github/readme/hero.svg") == "excluded" and g.of("app/src/main/res/mipmap-hdpi/ic.png") == "excluded"
assert g.is_protected("app/build.gradle.kts") and g.is_protected("native-artifacts.json") and not g.is_protected("app/src/main/java/com/quantummpv/app/ui/A.kt")
assert all(re.compile(p) for e in c["exclusions"] for p in e["paths"])
print("ok")

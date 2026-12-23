#!/usr/bin/env python3
"""Offline regression tests for tools/upstream_sync.py. Builds throwaway git repositories; needs no network and no upstream remote."""
import contextlib
import io
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import upstream_sync as u  # noqa: E402
import upstream_sync_report as rep  # noqa: E402

TOOLS = Path(__file__).parent


def sh(cwd, *args, **kw):
    env = {**os.environ, "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t", "GIT_CONFIG_GLOBAL": "/dev/null"}
    r = subprocess.run(["git", "-C", str(cwd), *args], capture_output=True, text=True, env=env, **kw)
    assert r.returncode == 0, (args, r.stderr)
    return r.stdout.strip()


def write(root, files):
    for p, text in files.items():
        f = Path(root) / p
        if text is None:
            f.unlink()
            continue
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text)


def run_cli(*args):
    r = subprocess.run([sys.executable, str(TOOLS / "upstream_sync.py"), *args], capture_output=True, text=True)
    return r.returncode, r.stdout + r.stderr


# ---------------------------------------------------------------- pure functions (regressions from the first audit)
assert u.classify("b", "u", "t") == "changed-in-both" and u.classify(None, "u", None) == "upstream-only"
res = lambda *e: ("<resources>\n" + "".join(f'    <string name="{k}">{v}</string>\n' for k, v in e) + "</resources>\n").encode()
kept, merged, st = u.merge_strings(res(("a", "1"), ("b", "Q"), ("c", "Q")), res(("a", "1"), ("b", "1"), ("c", "1")), res(("a", "2"), ("b", "2"), ("c", "1"), ("d", "mpvRx new")))
m = u.entries(merged)
assert m["a"].endswith(">2</string>") and m["b"].endswith(">Q</string>") and "d" in m and (kept, st["added"], st["brand"]) == (1, 1, 1)
assert u.toml_versions('[versions]\nmpvlib = "1.1.11.1"\n')["versions:mpvlib"] == "1.1.11.1"
assert u.commit_flags("fix: sanitize path traversal", []) == "security"
assert u.RES.findall("android.R.string.ok R.string.cancel") == [("string", "cancel")]
row = lambda **k: {"status": "conflict", "conflicts": 1, "delta": 10, "flags": "", **k}
assert u.portability(row()) == "adapt-small" and u.portability(row(conflicts=9)) == "architectural"
assert u.portability(row(status="new-file", flags="binary;")) == "binary-review"
assert "decision" in u.PENDING  # unresolved decisions are pending work, not silently closed
assert u.expand_scopes("fix(x): thing (S01\u2013S03, S15)") == ["S01", "S02", "S03", "S15"] and u.expand_scopes("no scope here") == []

# ---------------------------------------------------------------- group ids: exact, short, ambiguous, unknown
ids = ["WG-01-native-mpvlib", "WG-14-security-updates", "WG-15-ai-misc", "WG-16-resources-i18n", "WG-17-build-deps"]
for tok in ("WG-14-security-updates", "wg-14-security-updates", "14", "wg14", "WG-14", "security", "sec"):
    assert u.resolve_group(tok, ids) == "WG-14-security-updates", tok
assert u.resolve_group("1", ids) == "WG-01-native-mpvlib"
for bad in ("nope", "w", "wg-1x", "99", ""):
    try:
        u.resolve_group(bad, ids)
    except SystemExit as e:
        assert e.code == 2, bad
    else:
        raise AssertionError(f"{bad!r} accepted")
code, out = run_cli("accept", "--group", "nope")
assert code == 2 and "unknown group" in out
code, out = run_cli("list", "--group", "w")
assert code == 2 and "ambiguous" in out
code, out = run_cli("list", "--group", "99")
assert code == 2

# ---------------------------------------------------------------- ledger validation and resolution
def ledger_file(entries):
    f = Path(tempfile.mkdtemp()) / "decisions.json"
    f.write_text(json.dumps({"schema": 1, "decisions": entries}))
    return f

good = {"id": "D1", "match": {"path": r"Bar\.kt$"}, "decision": "keep", "status": "approved", "reason": "r", "source": "s", "decided_by": "me", "date": "2026-01-01"}
real_ledger = u.LEDGER_PATH
try:
    for broken in ({**good, "decided_by": None}, {**good, "decision": "delete"}, {**good, "reason": ""}, {**good, "status": "proposed", "state": "superseded"},
                   {**good, "match": {"path": "x", "feature": "y"}}):
        u.LEDGER_PATH = ledger_file([broken])
        try:
            u.load_ledger()
        except ValueError:
            pass
        else:
            raise AssertionError(f"accepted invalid ledger entry {broken}")
    u.LEDGER_PATH = ledger_file([good, {**good, "id": "D1"}])
    try:
        u.load_ledger()
    except ValueError:
        pass
    else:
        raise AssertionError("duplicate ledger ids accepted")
finally:
    u.LEDGER_PATH = real_ledger
assert u.load_ledger(), "the committed ledger must load"  # fails on an invalid committed ledger

# ---------------------------------------------------------------- feature states: absence of an identifier is never proof
ev = lambda hits=0, alt=False, tests=False: {"hits": hits, "alt": alt, "tests": tests}
f2 = {"probes": [["a"], ["b"]]}
assert u.feature_state(f2, ev(2), False) == "implemented" and u.feature_state(f2, ev(1), False) == "partial"
assert u.feature_state(f2, ev(0, True, True), False) == "equivalent"
assert u.feature_state(f2, ev(0, True, False), True) == "needs-review"  # alternative without tests
assert u.feature_state(f2, ev(0), False) == "needs-review"  # nothing corroborates absence
assert u.feature_state(f2, ev(0), True) == "missing"
feat = {"id": "F", "evidence": ["abc1234"], "paths": []}
c_ = lambda st: [{"hash": "abc1234ff", "subject": "x", "status": st}]
assert u.corroborated(feat, c_("conflict"), []) and not u.corroborated(feat, c_("in-master"), [])
assert u.corroborated({"id": "F", "paths": ["Foo"]}, [], [{"path": "a/Foo.kt", "class": "new-file-copy"}])
assert not u.corroborated({"id": "F", "paths": ["Foo"]}, [], [{"path": "a/Foo.kt", "class": "done"}])
assert not u.corroborated({"id": "F"}, [], [])

# ---------------------------------------------------------------- fixture: upstream, QuantumMPV, origin
tmp = Path(tempfile.mkdtemp(prefix="usync-test-"))
up_bare, origin_bare, work, upw = tmp / "Riteshp2001" / "mpvRx.git", tmp / "origin.git", tmp / "qm", tmp / "upw"
for d in (up_bare, origin_bare):
    d.mkdir(parents=True)
    sh(d, "init", "-q", "--bare", "-b", "master")
UP = "app/src/main/java/app/gyrolet/mpvrx"
QM = "app/src/main/java/com/quantummpv/app"
sh(tmp, "clone", "-q", str(up_bare), str(upw))
write(upw, {f"{UP}/Foo.kt": "package app.gyrolet.mpvrx\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n}\n", f"{UP}/Bar.kt": "package app.gyrolet.mpvrx\n\nclass Bar\n", "README.md": "mpvRx\n"})
sh(upw, "add", "-A"), sh(upw, "commit", "-qm", "base")
sh(upw, "branch", "-M", "master"), sh(upw, "tag", "v1.0.0")
base_sha = sh(upw, "rev-parse", "HEAD")
write(upw, {f"{UP}/Foo.kt": "package app.gyrolet.mpvrx\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n  fun three() = 3\n}\n", f"{UP}/Bar.kt": None,
            f"{UP}/New.kt": "package app.gyrolet.mpvrx\n\nimport app.gyrolet.mpvrx.Foo\n\nclass New(val f: Foo)\n"})
sh(upw, "add", "-A"), sh(upw, "commit", "-qm", "feat: three, drop Bar, add New"), sh(upw, "tag", "v1.1.0")
sh(upw, "push", "-q", str(up_bare), "master", "--tags")
# QuantumMPV: the base commit with the package renamed, plus its own commit; origin has the same master
sh(tmp, "clone", "-q", str(origin_bare), str(work))
sh(work, "fetch", "-q", str(up_bare), "master")
sh(work, "checkout", "-q", "-b", "master", base_sha)
write(work, {f"{UP}/Foo.kt": None, f"{UP}/Bar.kt": None, "README.md": None})
write(work, {f"{QM}/Foo.kt": "package com.quantummpv.app\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n}\n", f"{QM}/Bar.kt": "package com.quantummpv.app\n\nclass Bar\n", "README.md": "QuantumMPV\n"})
sh(work, "add", "-A"), sh(work, "commit", "-qm", "quantum: rename package")
sh(work, "remote", "set-url", "origin", str(origin_bare)), sh(work, "push", "-q", "origin", "master")
sh(work, "tag", "qm-1.0")  # a QuantumMPV tag that setup must never touch

cfg = {"upstream": "Riteshp2001/mpvRx", "base": base_sha, "base_tag": "v1.0.0", "target": "v1.1.0", "releases": ["v1.1.0"], "parity_prs": [], "fork": "x/y",
       "rename": [["app.gyrolet.mpvrx", "com.quantummpv.app"], ["app/gyrolet/mpvrx", "com/quantummpv/app"]], "protected": [r"^README"],
       "exclusions": [{"id": "docs", "reason": "r", "paths": [r"^README"]}], "groups": [{"id": "WG-01-core", "title": "t", "paths": [r"^app/src/"]}]}
saved = (u.ROOT, u.OUT, u.CACHE, u.MASTER)
u.ROOT, u.OUT, u.CACHE, u.MASTER = work, tmp / "data", tmp / "cache", "master"
try:
    # --- setup: identity check, non-destructive, namespaced tags
    sh(work, "remote", "add", "upstream", str(up_bare))
    sh(work, "config", "--add", "remote.upstream.fetch", "+refs/heads/custom:refs/remotes/upstream/custom")
    cfg_before = sh(work, "config", "--get-all", "remote.upstream.fetch")
    tags_before = sh(work, "for-each-ref", "refs/tags")
    ns = type("A", (), {"remote": "upstream", "target": "master"})()
    with contextlib.redirect_stdout(io.StringIO()):
        assert u.cmd_setup(ns, cfg) == 0
    assert sh(work, "config", "--get-all", "remote.upstream.fetch") == cfg_before, "setup rewrote the remote's fetch config"
    assert sh(work, "for-each-ref", "refs/tags") == tags_before and "v1.1.0" not in tags_before, "setup touched refs/tags"
    assert sh(work, "rev-parse", "refs/upstream-tags/v1.1.0^{commit}") and sh(work, "rev-parse", "refs/remotes/upstream/master")
    # wrong repository behind the remote name: refuse and change nothing
    sh(work, "remote", "add", "evil", str(origin_bare))
    ns.remote = "evil"
    with contextlib.redirect_stderr(io.StringIO()) as err:
        assert u.cmd_setup(ns, cfg) == 2
    assert "not Riteshp2001/mpvRx" in err.getvalue() and sh(work, "remote", "get-url", "evil") == str(origin_bare)
    # identity: pinned base that is not the tagged commit
    ns.remote = "upstream"
    with contextlib.redirect_stderr(io.StringIO()) as err:
        assert u.cmd_setup(ns, {**cfg, "base": sh(work, "rev-parse", "HEAD")}) == 2
    assert "identity check failed" in err.getvalue()
    # an upstream tag that moved is an error, not a silent overwrite
    write(upw, {"extra.txt": "x"})
    sh(upw, "add", "-A"), sh(upw, "commit", "-qm", "later"), sh(upw, "tag", "-f", "v1.1.0"), sh(upw, "push", "-q", "-f", str(up_bare), "master", "--tags")
    with contextlib.redirect_stderr(io.StringIO()) as err:
        assert u.cmd_setup(ns, cfg) == 2
    assert "tag moved" in err.getvalue() or "fetch failed" in err.getvalue()
    sh(work, "update-ref", "-d", "refs/upstream-tags/v1.1.0")
    with contextlib.redirect_stdout(io.StringIO()):
        assert u.cmd_setup(ns, cfg) == 0  # refreshed after the tag was dropped locally

    # --- stale master snapshot
    with contextlib.redirect_stdout(io.StringIO()):
        assert u.check_stale(ns, cfg) == 0
    other = tmp / "other"
    sh(tmp, "clone", "-q", str(origin_bare), str(other))
    write(other, {"later.txt": "x"})
    sh(other, "add", "-A"), sh(other, "commit", "-qm", "origin moved on"), sh(other, "push", "-q", "origin", "HEAD:master")
    with contextlib.redirect_stderr(io.StringIO()) as err:
        assert u.check_stale(ns, cfg) == 3
    assert "STALE" in err.getvalue()
    u.OUT.mkdir(parents=True)
    (u.OUT / "meta.json").write_text(json.dumps({"target_sha": "0" * 40, "upstream_sha": sh(work, "rev-parse", "refs/upstream-tags/v1.1.0")}))
    (u.OUT / "refs.json").write_text(json.dumps({"master_full": "0" * 40}))
    assert "built from master" in u.data_fresh(cfg)

    # --- files: classification, ledger, proposals, isolated bundles
    tag_before = sh(work, "rev-parse", "refs/upstream-tags/v1.1.0")
    rows, manifest = u.analyze(cfg, "master", patches=True)
    by = {r["path"].rsplit("/", 1)[-1]: r for r in rows}
    assert by["Foo.kt"]["class"] == "clean-patch" and by["New.kt"]["class"] in ("new-file-copy", "new-file-needs-other-group")
    assert by["Bar.kt"]["class"] == "decision" and by["Bar.kt"]["proposal"] in ("keep", "port"), "an unresolved deletion must stay pending"
    assert by["README.md"]["class"] in ("excluded", "qmpv-only", "done")
    pending = [r for r in rows if r["class"] in u.PENDING]
    assert by["Bar.kt"] in pending
    u.LEDGER_PATH = ledger_file([good])
    rows2, _ = u.analyze(cfg, "master")
    bar = next(r for r in rows2 if r["path"].endswith("Bar.kt"))
    assert bar["class"] == "decided-keep" and bar["decision"] == "D1:keep:approved" and bar["class"] not in u.PENDING
    u.LEDGER_PATH = ledger_file([{**good, "decision": "port"}])
    assert next(r for r in u.analyze(cfg, "master")[0] if r["path"].endswith("Bar.kt"))["class"] == "decision", "an approved port must stay pending"
    u.LEDGER_PATH = real_ledger
    bdir = u.CACHE / "patches" / f"{sh(work, 'rev-parse', 'master')[:9]}-{tag_before[:9]}"
    mf = json.loads((bdir / "manifest.json").read_text())
    b = mf["bundles"]["WG-01-core"]
    assert b["textual_apply"] == "pass" and b["build_compatibility"] == "not-verified" and (bdir / "WG-01-core.patch").exists()
    assert not list((u.CACHE / "patches").glob("*.patch")), "bundles must live in a per-commit directory"
    # a bundle that no longer applies is reported, not hidden
    write(work, {f"{QM}/Foo.kt": "package com.quantummpv.app\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n  fun three() = 3\n}\n"})
    sh(work, "add", "-A"), sh(work, "commit", "-qm", "master moves: already has three()")
    rows3, mf3 = u.analyze(cfg, "master", patches=True)
    assert next(r for r in rows3 if r["path"].endswith("Foo.kt"))["class"] == "done"
    assert (u.CACHE / "patches").is_dir() and len(list((u.CACHE / "patches").iterdir())) == 2, "second target commit gets its own bundle directory"

    # --- features: alternative probes run on master, callers and tests count, absence needs corroboration
    write(work, {f"{QM}/Own.kt": "package com.quantummpv.app\n\nclass OwnDesign\n", "app/src/test/java/OwnDesignTest.kt": "class OwnDesignTest\n", f"{QM}/Use.kt": "val u = Foo()\n"})
    sh(work, "add", "-A"), sh(work, "commit", "-qm", "own design")
    feats = [{"id": "F1", "release": "v1.1.0", "wg": "WG-01-core", "title": "t", "probes": [["Foo", "", 2]], "evidence": []},
             {"id": "F2", "release": "v1.1.0", "wg": "WG-01-core", "title": "t", "probes": [["class New"]], "alt": [["OwnDesign"]], "tests": [["OwnDesignTest"]], "evidence": []},
             {"id": "F3", "release": "v1.1.0", "wg": "WG-01-core", "title": "t", "probes": [["class New"]], "alt": [["OwnDesign"]], "evidence": []},
             {"id": "F4", "release": "v1.1.0", "wg": "WG-01-core", "title": "t", "probes": [["class New"]], "evidence": []},
             {"id": "F5", "release": "v1.1.0", "wg": "WG-01-core", "title": "t", "probes": [["class New"]], "evidence": [], "paths": ["New\\.kt$"]}]
    # probes ignore test sources unless asked; min_files counts callers besides the definition
    assert u.probe_files("master", ["OwnDesignTest"]) == 0 and u.probe_files("master", ["OwnDesignTest"], tests=True) == 1
    assert u.probe_files("master", ["Foo"]) >= 2 and not u.probe_hit("master", ["class Foo", "", 3])
    u.write_csv(u.OUT / "files.csv", rows3, u.FILE_COLS)
    u.write_csv(u.OUT / "commits.csv", [], ["hash", "subject", "status"])
    c2 = {**cfg, "features": feats}
    with contextlib.redirect_stdout(io.StringIO()):
        assert u.cmd_features(ns, c2) == 0
    st = {f["id"]: f["state"] for f in json.loads((u.OUT / "features.json").read_text())}
    assert st == {"F1": "implemented", "F2": "equivalent", "F3": "needs-review", "F4": "needs-review", "F5": "missing"}, st
    # an alternative that exists only on a draft PR head is reported for that head and not credited to master
    sh(work, "branch", "pr-head", "master~1")
    sh(work, "update-ref", "refs/pr/1", "pr-head")
    with contextlib.redirect_stdout(io.StringIO()):
        assert u.cmd_features(ns, {**c2, "parity_prs": [1]}) == 0
    f2 = next(f for f in json.loads((u.OUT / "features.json").read_text()) if f["id"] == "F2")
    assert f2["states"]["master"] == "equivalent" and f2["states"]["#1"] == "needs-review"
except AssertionError:
    raise
finally:
    u.ROOT, u.OUT, u.CACHE, u.MASTER = saved
    u.LEDGER_PATH = real_ledger

# ---------------------------------------------------------------- the committed plan satisfies its own rules
c = u.cfg()
assert rep.validate_plan(c) == [], rep.validate_plan(c)
ids = {g["id"] for g in c["groups"]}
assert ids == set(c["wg_meta"]) and all(f["wg"] in ids and f["probes"] and f["release"] in c["releases"] for f in c["features"])
assert all(m["accept"]["unit"] and m["accept"]["manual"] for m in c["wg_meta"].values())
assert all(g.get("pr") is None or g["pr"] in c["parity_prs"] for g in c["plan"]["hosts"].values())
assert all(v in c["parity_prs"] for v in c["plan"]["feature_hosts"].values())
assert all(x["verdict"] and x["basis"] for x in c["wg14"])
g = u.Groups(c)
assert g.of("app/src/main/java/com/quantummpv/app/ui/player/controls/A.kt") == "WG-03-player-controls-ui" and g.of(".github/readme/hero.svg") == "excluded"
bad_edge = {}  # no cross-group edges: order is R1, the hosts by number, R2 last
shared_prs = {str(n): {"commits_shared_with_other_prs": 5 if n in (265, 271) else 0} for n in c["parity_prs"]}
trains, _ = rep.merge_order(c, shared_prs, bad_edge)
order = [n for t_ in trains for n in t_]
assert order[:3] == ["R1", "R2", "R3"] and order.index("#265") < order.index("#271") and all(len(t_) == 1 for t_ in trains)
trains, _ = rep.merge_order(c, shared_prs, {("WG-08-database-snapshots-stats", "WG-02-player-core"): 3, ("WG-02-player-core", "WG-08-database-snapshots-stats"): 3})
assert any({"#265", "#271"} <= set(t_) for t_ in trains), "mutual imports must form one train"
print("ok")

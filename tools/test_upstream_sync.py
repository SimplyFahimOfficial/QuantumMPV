#!/usr/bin/env python3
"""Offline regression tests for tools/upstream_sync.py. Builds throwaway git repositories; needs no network and no upstream remote."""
import contextlib
import io
import json
import os
import re
import signal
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
assert m["a"].endswith(">1</string>") and m["b"].endswith(">Q</string>") and "d" in m and (kept, st["added"], st["held"], st["brand"]) == (1, 1, 2, 1), "rewording of a key QuantumMPV has is held back"
assert "d" not in u.entries(u.merge_strings(res(("a", "1")), res(("a", "1")), res(("d", "x")), hold=frozenset({"d"}))[1])
assert "x" not in u.entries(u.merge_strings(res(("a", "1")), res(), b'<resources>\n    <string name="x" tools:ignore="Y">1</string>\n</resources>\n')[1]), "an entry using an undeclared prefix is held"
assert u.entries(u.merge_strings(b'<resources xmlns:tools="t">\n</resources>\n', b"", b'<resources>\n    <string name="x" tools:ignore="Y">1</string>\n</resources>\n')[1]).get("x")
assert u.entries(u.drop_entries(res(("a", "1"), ("zz_b", "2"), ("c", "3")), "^zz_", frozenset({"c"}))) == u.entries(res(("a", "1")))
_cd = b'<resources>\n  <string name="app_icon_x"><![CDATA[a</string><b>]]></string>\n  <string name="keep"><![CDATA[<string name="app_icon_x">q</string>]]></string>\n  <string name="app_icon_y">z</string>\n</resources>\n'
assert u.drop_entries(_cd, "^app_icon_", frozenset()) == b'<resources>\n  <string name="keep"><![CDATA[<string name="app_icon_x">q</string>]]></string>\n</resources>\n', "CDATA and look-alike markup survive filtering"
signal.alarm(20)  # a backtracking entry pattern would hang here instead of failing
for blocks in ("<![CDATA[]]>" * 5000, "<![CDATA[" + "]]><![CDATA[" * 5000):
    assert u.entries(('<string name="a">' + blocks).encode()) == {}
signal.alarm(0)
assert u.entries(b'<string name="a"><![CDATA[x]y]]z]]]></string>') == {"a": '<string name="a"><![CDATA[x]y]]z]]]></string>'}
class _Side:
    def __init__(self, files): self.files = files
    def read(self, path): return self.files.get(path)
_d = "app/src/main/res/values/plurals.xml"
assert u.diverged_defaults(_Side({_d: res(("n", "files"))}), _Side({_d: res(("n", "selected files"))}), "app/src/main/res/values-fr/plurals.xml") == {"n"}, "plurals and arrays files get the same default check"
_led = [{"id": "D1", "decision": "keep", "status": "proposed", "match": {"path": "x"}, "rx": re.compile("x")}, {"id": "D2", "decision": "keep", "status": "approved", "match": {"path": "x"}, "rx": re.compile("x")}]
assert u.ledger_hit(_led, path="x")["id"] == "D2" and u.ledger_hit(_led[:1], path="x")["id"] == "D1" and u.ledger_hit(_led, path="y") is None, "an approval beats the proposal it replaces"
assert u.canon('<string name="a">  mpvRx   rocks </string>') == "QuantumMPV rocks"
assert u.toml_versions('[versions]\nmpvlib = "1.1.11.1"\n')["versions:mpvlib"] == "1.1.11.1"
assert u.commit_flags("fix: sanitize path traversal", []) == "security"
assert u.RES.findall("android.R.string.ok R.string.cancel") == [("string", "cancel")]
row = lambda **k: {"status": "conflict", "conflicts": 1, "delta": 10, "flags": "", **k}
assert u.portability(row()) == "adapt-small" and u.portability(row(conflicts=9)) == "architectural"
assert u.portability(row(status="new-file", flags="binary;")) == "binary-review"
assert "decision" in u.PENDING  # unresolved decisions are pending work, not silently closed
assert u.merge_strings(res(("a", "1")), res(), res(("a", "2"), ("app_icon_x", "1")), "^app_icon_")[1] == res(("a", "1")), "skipped keys stay out"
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
RES = "app/src/main/res"
res_xml = lambda *e: "<resources>\n" + "".join(f'  <string name="{k}">{v}</string>\n' for k, v in e) + "</resources>\n"
sh(tmp, "clone", "-q", str(up_bare), str(upw))
write(upw, {f"{UP}/Foo.kt": "package app.gyrolet.mpvrx\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n}\n", f"{UP}/Bar.kt": "package app.gyrolet.mpvrx\n\nclass Bar\n", "README.md": "mpvRx\n",
            RES + "/values/strings.xml": res_xml(("a", "1"), ("b", "1")), RES + "/values-fr/strings.xml": res_xml(("a", "1fr"))})
sh(upw, "add", "-A"), sh(upw, "commit", "-qm", "base")
sh(upw, "branch", "-M", "master"), sh(upw, "tag", "v1.0.0")
base_sha = sh(upw, "rev-parse", "HEAD")
write(upw, {f"{UP}/Foo.kt": "package app.gyrolet.mpvrx\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n  fun three() = 3\n}\n", f"{UP}/Bar.kt": None,
            f"{UP}/New.kt": "package app.gyrolet.mpvrx\n\nimport app.gyrolet.mpvrx.Foo\n\nclass New(val f: Foo)\n",
            RES + "/values/strings.xml": res_xml(("a", "2"), ("b", "1"), ("c", "new"), ("d", "mpvRx text")),
            RES + "/values-fr/strings.xml": res_xml(("a", "2fr"), ("b", "1fr"), ("c", "nouveau")),
            RES + "/values-uk/strings.xml": res_xml(("a", "uk-a"), ("c", "uk-c"), ("z", "uk-z")),
            RES + "/values-de/strings.xml": res_xml(("a", "de-a"), ("c", "de-c"), ("zz_x", "de-skip"))})
sh(upw, "add", "-A"), sh(upw, "commit", "-qm", "feat: three, drop Bar, add New"), sh(upw, "tag", "v1.1.0")
sh(upw, "push", "-q", str(up_bare), "master", "--tags")
# QuantumMPV: the base commit with the package renamed, plus its own commit; origin has the same master
sh(tmp, "clone", "-q", str(origin_bare), str(work))
sh(work, "fetch", "-q", str(up_bare), "master")
sh(work, "checkout", "-q", "-b", "master", base_sha)
write(work, {f"{UP}/Foo.kt": None, f"{UP}/Bar.kt": None, "README.md": None})
write(work, {RES + "/values/strings.xml": res_xml(("a", "Q"), ("b", "1")), RES + "/values-fr/strings.xml": res_xml(("a", "1fr")), RES + "/values-uk/strings.xml": res_xml(("c", "uk-c QuantumMPV"))})
write(work, {f"{QM}/Foo.kt": "package com.quantummpv.app\n\nclass Foo {\n  fun one() = 1\n  fun two() = 2\n}\n", f"{QM}/Bar.kt": "package com.quantummpv.app\n\nclass Bar\n", "README.md": "QuantumMPV\n"})
sh(work, "add", "-A"), sh(work, "commit", "-qm", "quantum: rename package")
sh(work, "remote", "set-url", "origin", str(origin_bare)), sh(work, "push", "-q", "origin", "master")
sh(work, "tag", "qm-1.0")  # a QuantumMPV tag that setup must never touch

cfg = {"upstream": "Riteshp2001/mpvRx", "base": base_sha, "base_tag": "v1.0.0", "target": "v1.1.0", "releases": ["v1.1.0"], "parity_prs": [], "fork": "x/y",
       "rename": [["app.gyrolet.mpvrx", "com.quantummpv.app"], ["app/gyrolet/mpvrx", "com/quantummpv/app"]], "protected": [r"^README"],
       "string_key_skip": "^zz_", "exclusions": [{"id": "docs", "reason": "r", "paths": [r"^README"]}], "groups": [{"id": "WG-01-core", "title": "t", "paths": [r"^app/src/"]}]}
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
    sx = {r["path"].split("res/")[1]: r for r in rows if "/res/" in r["path"]}
    # keyed strings: new keys come in; rewording of a key QuantumMPV has stays out, and so do translations of reworded defaults
    assert "keyed:+2/held1/master-wins1" in sx["values/strings.xml"]["flags"] and "keyed:+2/held0" in sx["values-fr/strings.xml"]["flags"]
    assert sx["values-uk/strings.xml"]["class"] == "clean-patch" and "keyed:+1/" in sx["values-uk/strings.xml"]["flags"], "a locale both sides added is compared by key"
    patch = (u.CACHE / "patches" / f"{sh(work, 'rev-parse', 'master')[:9]}-{tag_before[:9]}" / "WG-01-core.patch").read_text()
    added = lambda path: re.findall(r'^\+\s*<string name="(\w+)"', next(x for x in patch.split("diff --git ") if x.startswith(f"a/{RES}/{path} ")), re.M)
    assert added("values-fr/strings.xml") == ["b", "c"] and added("values/strings.xml") == ["c", "d"] and added("values-uk/strings.xml") == ["z"]
    assert added("values-de/strings.xml") == ["c"], "a locale only upstream has is filtered like the keyed merge: 'a' is reworded on master, 'zz_x' is skipped"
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
    assert u.probe_files("master", ["uk-c"]) == 0, "a resource string alone is not an implementation"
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

# ---------------------------------------------------------------- audit ledger: the gate must reject incomplete and invalid ledgers
c = u.cfg()
exp = c["scopes"]["expected"]
assert len(exp) == 62 and sum(e["n"] for e in exp.values()) == 163, "the plan has 62 scopes and 163 checkpoints"
real_rows, real_errs = u.load_checkpoints(c)
assert real_errs == [] and len(real_rows) == 163 and len({r["scope_id"] for r in real_rows}) == 62, real_errs
trk = u.tracker_ids(c)
V = lambda rows: u.validate_checkpoints(rows, exp, trk)
assert V(real_rows) == []
copy = lambda rows: [dict(r) for r in rows]
has = lambda errs, text: any(text in e for e in errs)
one = V(real_rows[:1])  # the reported defect: a one-row ledger used to pass
assert one and has(one, "162 of 163 expected checkpoints missing") and has(one, "61 of 62 scopes have no checkpoint")
assert V([]) and has(V([]), "empty")
assert has(V(real_rows[:-1]), "1 of 163 expected checkpoints missing")
no_scope = [r for r in real_rows if r["scope_id"] != "S44"]
assert has(V(no_scope), "S44") and has(V(no_scope), "3 of 163")
d = copy(real_rows) + [dict(real_rows[10])]
assert has(V(d), "duplicate checkpoint ids: " + real_rows[10]["checkpoint_id"])
d = copy(real_rows); d[5]["checkpoint_id"] = d[6]["checkpoint_id"]  # a duplicate that also leaves one id missing
assert has(V(d), "duplicate") and has(V(d), "missing")
f = copy(real_rows) + [{"scope_id": "S63", "checkpoint_id": "S63.1", "title": "x", "pr": "PR-15", "tracker": "WG-02-player-core"}]
assert has(V(f), "S63") and has(V(f), "fabricated")
f = copy(real_rows) + [{"scope_id": "S05", "checkpoint_id": "S05.4", "title": "x", "pr": "PR-02", "tracker": "WG-14-security-updates"}]
assert has(V(f), "not in the original plan")  # S05 has three checkpoints
f = copy(real_rows); f[0]["checkpoint_id"] = "S01.9"
assert has(V(f), "S01.9") and has(V(f), "S01.1")  # renumbered: one fabricated, one missing
f = copy(real_rows); f[0]["checkpoint_id"] = "S5.1"
assert has(V(f), "malformed")
f = copy(real_rows); f[0]["scope_id"] = "S02"
assert has(V(f), "does not match its id")
f = copy(real_rows); f[0]["pr"] = "PR-02"
assert has(V(f), "puts S01 in PR-01")
f = copy(real_rows); f[0]["tracker"] = "F999-made-up"
assert has(V(f), "is not a feature, work group or ledger id")
f = copy(real_rows); f[0]["title"] = " "
assert has(V(f), "empty title")
f = copy(real_rows); f[0]["tracker"] = ""
assert has(V(f), "empty tracker")
assert not has(V(real_rows), "fabricated")
# the gate itself, from a CSV on disk (columns, truncated file, extra scope)
with tempfile.TemporaryDirectory() as td:
    old_root = u.ROOT
    u.ROOT = Path(td)
    c3 = {**c, "scopes": {**c["scopes"], "ledger": "l.csv"}}
    write_csv = lambda rows, cols=u.CP_COLS: (Path(td) / "l.csv").write_text(",".join(cols) + "\n" + "".join(",".join('"' + r[k].replace('"', "'") + '"' for k in cols) + "\n" for r in rows))
    try:
        assert u.scope_gate(c3)[0] is False and "missing" in u.scope_gate(c3)[1]  # no file
        write_csv(real_rows[:1])
        ok, msg = u.scope_gate(c3)
        assert not ok and "1/163 checkpoints" in msg and "1/62 scopes" in msg, msg
        write_csv(real_rows[:-3])
        assert not u.scope_gate(c3)[0]
        write_csv(real_rows)
        assert u.scope_gate(c3) == (True, "62/62 scopes, 163/163 checkpoints")
        write_csv(real_rows, ("scope_id", "checkpoint_id", "title", "pr"))
        assert not u.scope_gate(c3)[0] and "columns" in u.scope_gate(c3)[1]
    finally:
        u.ROOT = old_root
# reconciliation output covers exactly the ledger and names a valid tracker and status for each
rec = list(__import__("csv").DictReader((u.OUT / "checkpoints.csv").open()))
assert [r["checkpoint_id"] for r in rec] == [r["checkpoint_id"] for r in real_rows] and all(r["tracker"] in trk and r["status"] for r in rec)
assert set(c["scopes"]["overrides"]) <= {r["checkpoint_id"] for r in real_rows}
assert all(r["status"] != "open" or r["owner_draft"] for r in rec), "an open checkpoint needs an owning draft or the no-draft status"
# WG-14: every pending file has a verdict with a stated basis, and no verdict is unread or dangling
files14 = [r for r in __import__("csv").DictReader((u.OUT / "files.csv").open()) if r["group"] == "WG-14-security-updates" and r["class"] in u.PENDING]
for r in files14:
    assert any(re.search(x["paths"], r["path"]) for x in c["wg14"]), "WG-14 file without a verdict: " + r["path"]
assert all(any(re.search(x["paths"], r["path"]) for r in files14) for x in c["wg14"]), "WG-14 verdict matching no pending file"
assert all("not read" not in x["basis"] and x["verdict"] and x["note"] for x in c["wg14"])

# ---------------------------------------------------------------- the committed plan satisfies its own rules
assert rep.validate_plan(c) == [], rep.validate_plan(c)
assert rep.host_owner_mismatches(c, list(__import__("csv").DictReader((u.OUT / "checkpoints.csv").open()))) == []
ids = {g["id"] for g in c["groups"]}
assert ids == set(c["wg_meta"]) and all(f["wg"] in ids and f["probes"] and f["release"] in c["releases"] for f in c["features"])
assert all(m["accept"]["unit"] and m["accept"]["manual"] for m in c["wg_meta"].values())
assert all(g.get("pr") is None or g["pr"] in c["parity_prs"] for g in c["plan"]["hosts"].values())
assert all(v in c["parity_prs"] for v in c["plan"]["feature_hosts"].values())
assert all(x["pr"] in c["parity_prs"] and x["why"] for x in c["plan"]["extra_prs"])
assert all(x["verdict"] and x["basis"] for x in c["wg14"])
g = u.Groups(c)
assert g.of("app/src/main/java/com/quantummpv/app/ui/player/controls/A.kt") == "WG-03-player-controls-ui" and g.of(".github/readme/hero.svg") == "excluded"
bad_edge = {}  # no cross-group edges: order is R1, the hosts by number, R2 last
shared_prs = {str(n): {"commits_shared_with_other_prs": 5 if n in (265, 271) else 0} for n in c["parity_prs"]}
trains, _ = rep.merge_order(c, shared_prs, bad_edge)
order = [n for t_ in trains for n in t_]
assert order[:3] == ["R1", "R2", "R3"] and "#268" in order and order.index("#265") < order.index("#271") and all(len(t_) == 1 for t_ in trains)
trains, _ = rep.merge_order(c, shared_prs, {("WG-08-database-snapshots-stats", "WG-02-player-core"): 3, ("WG-02-player-core", "WG-08-database-snapshots-stats"): 3})
assert any({"#265", "#271"} <= set(t_) for t_ in trains), "mutual imports must form one train"
print("ok")

#!/usr/bin/env python3
"""Deterministic upstream (Riteshp2001/mpvRx) synchronization audit for QuantumMPV.

Reads git objects only. Never touches application code, branches or pull requests.
Output goes to docs/upstream-sync/data (small CSV/JSON, committed) and .sync-cache (patches, local).

  python3 tools/upstream_sync.py setup            # add `upstream` remote, fetch tags into refs/upstream-tags/*, PR heads
  python3 tools/upstream_sync.py all              # refs + files + commits + signals + prs + report
  python3 tools/upstream_sync.py files --target refs/pr/270   # status of any ref against upstream
  python3 tools/upstream_sync.py accept           # run machine-checkable acceptance tests
Config (groups, protected paths, acceptance tests): tools/upstream_sync_config.json
"""
from __future__ import annotations

import argparse
import collections
import concurrent.futures as cf
import csv
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CFG_PATH = Path(__file__).with_name("upstream_sync_config.json")
OUT = ROOT / "docs" / "upstream-sync" / "data"
CACHE = ROOT / ".sync-cache"
TAGNS = "refs/upstream-tags/"


def cfg() -> dict:
    return json.loads(CFG_PATH.read_text())


# ---------------------------------------------------------------- git plumbing
def git(*args: str, input: bytes | None = None, env: dict | None = None, ok=(0,)) -> bytes:
    r = subprocess.run(["git", "-C", str(ROOT), *args], input=input, capture_output=True, env=env)
    if r.returncode not in ok:
        raise RuntimeError(f"git {' '.join(args)}: {r.stderr.decode(errors='replace')[:300]}")
    return r.stdout


def gits(*args: str, **kw) -> str:
    return git(*args, **kw).decode(errors="replace").strip()


def blob_sha(data: bytes) -> str:
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def is_text(b: bytes) -> bool:
    return b"\0" not in b[:8000]


class Blobs:
    """One persistent `git cat-file --batch` process (not thread-safe, used from the main thread)."""

    def __init__(self) -> None:
        self.p = subprocess.Popen(["git", "-C", str(ROOT), "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)

    def get(self, sha: str) -> bytes:
        self.p.stdin.write(sha.encode() + b"\n")
        self.p.stdin.flush()
        _, kind, size = self.p.stdout.readline().split()
        data = self.p.stdout.read(int(size))
        self.p.stdout.read(1)
        assert kind == b"blob", sha
        return data


class Side:
    """A tree at a ref. upstream=True maps upstream package/paths onto QuantumMPV's."""

    def __init__(self, ref: str, upstream: bool, blobs: Blobs, renames: list) -> None:
        self.ref, self.up, self.blobs = ref, upstream, blobs
        self.ren = [(a.encode(), b.encode()) for a, b in renames]
        self.raw: dict[str, str] = {}
        self.orig: dict[str, str] = {}
        for rec in git("ls-tree", "-r", "-z", ref).split(b"\0"):
            if rec:
                meta, path = rec.split(b"\t", 1)
                if meta.split()[1] != b"blob":
                    continue
                p = path.decode()
                n = self.norm_path(p) if upstream else p
                self.raw[n], self.orig[n] = meta.split()[2].decode(), p
        self.cache: dict[str, bytes] = {}
        self.hashes: dict[str, str] = {}

    def norm_bytes(self, b: bytes) -> bytes:
        for old, new in self.ren:
            b = b.replace(old, new)
        return b

    def norm_path(self, p: str) -> str:
        return self.norm_bytes(p.encode()).decode()

    def read(self, path: str) -> bytes | None:
        if path not in self.raw:
            return None
        if path not in self.cache:
            d = self.blobs.get(self.raw[path])
            self.cache[path] = self.norm_bytes(d) if self.up and is_text(d) else d
        return self.cache[path]

    def hash(self, path: str) -> str | None:
        if path not in self.raw:
            return None
        if not self.up:
            return self.raw[path]
        if path not in self.hashes:
            self.hashes[path] = blob_sha(self.read(path))
        return self.hashes[path]


def classify(base, up, tgt) -> str:
    """Same vocabulary as tools/upstream_sync_compare.py."""
    if up == tgt:
        return "identical" if up else "deleted-in-both"
    if base is None:
        return "added-in-both-differently" if up and tgt else "upstream-only" if up else "quantummpv-only"
    if up is None:
        return "upstream-deleted-quantummpv-" + ("changed" if tgt != base else "unchanged")
    if tgt is None:
        return "quantummpv-deleted-upstream-" + ("changed" if up != base else "unchanged")
    if up == base:
        return "quantummpv-changed-only"
    return "upstream-changed-only" if tgt == base else "changed-in-both"


def merge3(cur: bytes, base: bytes, other: bytes, work: Path) -> tuple[int, bytes]:
    """git merge-file: returns (conflict hunks, merged bytes). Negative count means failure."""
    names = []
    for tag, data in (("cur", cur), ("base", base), ("other", other)):
        f = work / tag
        f.write_bytes(data)
        names.append(str(f))
    r = subprocess.run(["git", "merge-file", "-p", *names], capture_output=True)
    return (r.returncode if r.returncode < 127 else -1), r.stdout


def numstat(a: bytes, b: bytes, work: Path) -> int:
    (work / "a").write_bytes(a)
    (work / "b").write_bytes(b)
    out = subprocess.run(["git", "diff", "--no-index", "--numstat", str(work / "a"), str(work / "b")], capture_output=True).stdout.split()
    return int(out[0]) + int(out[1]) if len(out) >= 2 and out[0] != b"-" else 0


# ---------------------------------------------------------------- groups
class Groups:
    def __init__(self, c: dict) -> None:
        self.rules = [(g["id"], [re.compile(p) for p in g["paths"]]) for g in c["groups"]]
        self.protected = [re.compile(p) for p in c["protected"]]
        self.exclude = [(e["id"], [re.compile(p) for p in e["paths"]]) for e in c.get("exclusions", [])]

    def of(self, path: str) -> str:
        if self.excluded(path):
            return "excluded"
        return next((gid for gid, pats in self.rules if any(p.search(path) for p in pats)), "UNASSIGNED")

    def is_protected(self, path: str) -> bool:
        return any(p.search(path) for p in self.protected)

    def excluded(self, path: str) -> str | None:
        return next((eid for eid, pats in self.exclude if any(p.search(path) for p in pats)), None)


# ---------------------------------------------------------------- releases
def release_tags(c: dict) -> list[str]:
    tags = [t for t in gits("for-each-ref", "--sort=creatordate", "--format=%(refname:strip=2)", TAGNS).split() if re.fullmatch(r"v\d+\.\d+\.\d+", t)]
    return [t for t in tags if t in c["releases"]]


def commit_release_map(c: dict) -> dict[str, str]:
    seen: dict[str, str] = {}
    for t in release_tags(c):
        for h in gits("rev-list", "--no-merges", f"{c['base']}..{TAGNS}{t}").split():
            seen.setdefault(h, t)
    return seen


def file_releases(c: dict, up: Side) -> dict[str, list[str]]:
    rel = commit_release_map(c)
    out: dict[str, set] = collections.defaultdict(set)
    log = git("log", "--no-merges", "--no-renames", "--name-only", "--format=@%H", f"{c['base']}..{TAGNS}{c['target']}").decode(errors="replace")
    cur = None
    for line in log.splitlines():
        if line.startswith("@"):
            cur = rel.get(line[1:])
        elif line and cur:
            out[up.norm_path(line)].add(cur)
    key = {t: i for i, t in enumerate(release_tags(c))}
    return {p: sorted(r, key=key.get) for p, r in out.items()}


# ---------------------------------------------------------------- symbol/resource index (compile-risk proxy)
DECL = re.compile(r"^[ \t]*(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|internal|private|data|sealed|enum|abstract|open|inline|value|annotation|const|suspend|actual|expect)\s+)*(?:class|object|interface|typealias|fun|val|var)\s+(?:<[^>]+>\s*)?(?:[\w.<>?]+\.)?(\w+)", re.M)
PKG = re.compile(r"^package\s+([\w.]+)", re.M)
IMPORT = re.compile(r"^import\s+(com\.quantummpv\.app\.[\w.]+)$", re.M)
RES = re.compile(r"(?<![\w.])R\.(string|plurals|array|drawable|color|dimen|style|raw|xml|mipmap|font|bool|integer)\.(\w+)")
VALUES = {"string": "string", "plurals": "plurals", "array": "array|string-array|integer-array", "color": "color", "dimen": "dimen", "style": "style", "bool": "bool", "integer": "integer"}


def decls(text: str) -> tuple[str, set[str]]:
    m = PKG.search(text)
    return (m.group(1) if m else ""), set(DECL.findall(text))


def resource_names(files: dict[str, bytes]) -> dict[tuple[str, str], str]:
    out = {}
    for path, data in files.items():
        m = re.match(r"app/src/main/res/([a-z\-]+?)(?:-[a-z0-9\-]+)?/([^/]+)$", path)
        if not m:
            continue
        kind, fname = m.groups()
        if kind == "values":
            for tag, name in re.findall(rb'<(string|plurals|string-array|integer-array|array|color|dimen|style|bool|integer)\s+name="(\w+)"', data):
                t = tag.decode()
                out[({"string-array": "array", "integer-array": "array"}.get(t, t), name.decode())] = path
        else:
            out[(kind, fname.rsplit(".", 1)[0])] = path
    return out


# ---------------------------------------------------------------- keyed strings merge
STRINGS_FILE = re.compile(r"^app/src/main/res/values[^/]*/(strings|plurals|arrays)[a-z_]*\.xml$")
ENTRY = re.compile(r'<(string|plurals|string-array|integer-array)\s[^>]*?name="([^"]+)"[^>]*?(?:/>|>.*?</\1>)', re.S)


def entries(b: bytes) -> dict[str, str]:
    return {m.group(2): m.group(0) for m in ENTRY.finditer(b.decode(errors="replace"))}


def merge_strings(cur: bytes, base: bytes, other: bytes) -> tuple[int, bytes, dict]:
    """Key-level 3-way merge of an Android strings file. Never overwrites a value QuantumMPV changed.
    Returns (conflicting keys, merged, stats)."""
    mc, bc, uc = entries(cur), entries(base), entries(other)
    text, add, upd, conf = cur.decode(errors="replace"), [], 0, 0
    for k, u in uc.items():
        m, b = mc.get(k), bc.get(k)
        if m is None:
            if b is None:
                add.append(u)
        elif u != m and u != b:
            if m == b:
                text, upd = text.replace(m, u, 1), upd + 1
            else:
                conf += 1
    if add:
        text = text.replace("</resources>", "".join(f"    {a}\n" for a in add) + "</resources>", 1)
    return conf, text.encode(), {"added": len(add), "updated": upd, "brand": sum("mpvRx" in a for a in add)}


# ---------------------------------------------------------------- files stage
def analyze(c: dict, target_ref: str, only: set[str] | None = None, patches: bool = False) -> tuple[list[dict], dict]:
    blobs = Blobs()
    ren = c["rename"]
    base = Side(c["base"], True, blobs, ren)
    up = Side(TAGNS + c["target"], True, blobs, ren)
    tgt = Side(target_ref, False, blobs, ren)
    groups = Groups(c)
    rels = file_releases(c, up)
    paths = sorted(set(base.raw) | set(up.raw) | set(tgt.raw))
    if only is not None:
        paths = [p for p in paths if p in only]
    rows: list[dict] = []
    merged: dict[str, bytes] = {}
    work = Path(tempfile.mkdtemp(prefix="usync-"))
    for p in paths:
        b, u, t = base.hash(p), up.hash(p), tgt.hash(p)
        cat = classify(b, u, t)
        row = {"path": p, "group": groups.of(p), "category": cat, "status": "", "conflicts": 0, "delta": 0,
               "releases": ",".join(rels.get(p, [])), "flags": ""}
        if groups.excluded(p) and cat not in ("identical", "deleted-in-both"):
            row["status"], row["flags"] = "excluded", f"excluded:{groups.excluded(p)};"
        elif cat in ("identical", "deleted-in-both"):
            row["status"] = "done"
        elif cat in ("quantummpv-only", "quantummpv-changed-only"):
            row["status"] = "qmpv-only"
        if row["status"]:
            rows.append(row)
            continue
        ub, tb = up.read(p), tgt.read(p)
        text = (ub is None or is_text(ub)) and (tb is None or is_text(tb))
        if cat == "upstream-only":
            row["status"] = "new-file"
            if text:
                merged[p], row["delta"] = ub, ub.count(b"\n")
            else:
                row["flags"] += "binary;"  # never auto-ported: native libs and archives need provenance review
        elif cat == "upstream-changed-only":
            bb = base.read(p)
            n, m = merge3(tb, bb, ub, work) if text else (-1, b"")
            row["conflicts"], row["delta"] = max(n, 0), numstat(tb, ub, work) if text else 0
            if n == 0:
                row["status"], merged[p] = "clean", m
            else:
                row["status"] = "binary" if not text else "conflict"
        elif cat == "changed-in-both":
            bb = base.read(p)
            n, m = merge3(tb, bb, ub, work) if text else (-1, b"")
            row["conflicts"], row["delta"] = max(n, 0), numstat(tb, ub, work) if text else 0
            if n != 0 and STRINGS_FILE.match(p) and text:
                kept, m, st = merge_strings(tb, bb, ub)  # QuantumMPV's value wins where both sides changed a key
                row["flags"] += f"keyed:+{st['added']}/~{st['updated']}/master-wins{kept};" + ("brand;" if st["brand"] else "")
                n = 0
            if n == 0 and m == tb:
                row["status"] = "done"  # upstream's change is already present in QuantumMPV
            elif n == 0:
                row["status"], merged[p] = "clean", m
            else:
                row["status"] = "binary" if not text else "conflict"
        elif cat == "added-in-both-differently":
            row["status"], row["delta"] = "conflict", numstat(tb, ub, work) if text else 0
        elif cat.startswith("upstream-deleted"):
            row["status"] = "delete-candidate" if cat.endswith("unchanged") else "keep-review"
        elif cat.startswith("quantummpv-deleted"):
            row["status"] = "qmpv-removed"
        if groups.is_protected(p) and row["status"] in ("clean", "new-file", "conflict", "binary", "delete-candidate"):
            row["flags"] += "protected;"
        rows.append(row)
    flag_dependencies(rows, merged, tgt, up, groups)
    for r in rows:
        r["class"] = portability(r)
    if patches:
        write_patches(rows, merged, tgt)
    return rows, {"merged": len(merged)}


def portability(r: dict) -> str:
    """Single word describing how a pending file can be brought over. Thresholds are heuristics, see docs."""
    st, hunks, delta = r["status"], int(r["conflicts"] or 0), int(r["delta"] or 0)
    if st in ("done", "qmpv-only", "excluded", "qmpv-removed"):
        return st
    if "binary" in r["flags"]:
        return "binary-review"
    if st == "clean":
        return "clean-needs-other-group" if "cross-group-dep" in r["flags"] else "clean-patch"
    if st == "new-file":
        return "new-file-needs-other-group" if "cross-group-dep" in r["flags"] else "new-file-copy"
    if st == "needs-prereq":
        return "architectural" if "unresolved" in r["flags"] else "needs-other-group"
    if st in ("keep-review", "delete-candidate"):
        return "decision"
    if st == "conflict":
        return "adapt-small" if hunks <= 2 and delta <= 60 else "adapt-large" if hunks <= 8 and delta <= 400 else "architectural"
    return st


def flag_dependencies(rows: list[dict], merged: dict[str, bytes], tgt: Side, up: Side, groups: Groups) -> None:
    """Cheap compile-risk proxy: unresolved imports/resources and cross-group prerequisites for portable files."""
    provided: dict[tuple[str, str], str] = {}  # (package, name) -> pending file providing it (not yet in QuantumMPV)
    master_decl: set[tuple[str, str]] = set()
    for path in tgt.raw:
        if path.endswith(".kt"):
            pkg, names = decls(tgt.read(path).decode(errors="replace"))
            master_decl |= {(pkg, n) for n in names}
    for path, data in merged.items():
        if path.endswith(".kt"):
            pkg, names = decls(data.decode(errors="replace"))
            for n in names:
                provided.setdefault((pkg, n), path)
    master_res = resource_names({p: tgt.read(p) for p in tgt.raw if p.startswith("app/src/main/res/")})
    pending_res = resource_names({p: d for p, d in merged.items() if p.startswith("app/src/main/res/")})
    by_path = {r["path"]: r for r in rows}
    for path, data in merged.items():
        row = by_path[path]
        deps, missing = set(), set()
        if path.endswith(".kt"):
            text = data.decode(errors="replace")
            for imp in IMPORT.findall(text):
                if imp in ("com.quantummpv.app.R", "com.quantummpv.app.BuildConfig"):
                    continue  # generated
                parts = imp.split(".")
                for i in range(len(parts) - 1, 1, -1):
                    key = (".".join(parts[:i]), parts[i])
                    if key in master_decl:
                        break
                    if key in provided:
                        if provided[key] != path:
                            deps.add(provided[key])
                        break
                else:
                    missing.add(imp)
            for kind, name in RES.findall(text):
                k = (kind, name)
                if k not in master_res:
                    (deps.add(pending_res[k]) if k in pending_res else missing.add(f"R.{kind}.{name}"))
        row["deps"] = ";".join(sorted({groups.of(d) for d in deps} - {row["group"]}))
        if row["deps"]:
            row["flags"] += "cross-group-dep;"
        if missing:
            row["status"] = "needs-prereq" if row["status"] in ("clean", "new-file") else row["status"]
            row["flags"] += "unresolved:" + ",".join(sorted(missing)[:3]) + ";"


def write_patches(rows: list[dict], merged: dict[str, bytes], tgt: Side) -> None:
    """One `git apply`-able patch per group, built master -> merged content (clean + new files, protected paths excluded)."""
    out = CACHE / "patches"
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("*.patch"):
        old.unlink()
    by_group: dict[str, list[str]] = collections.defaultdict(list)
    for r in rows:
        if r["status"] in ("clean", "new-file") and "protected" not in r["flags"] and r["path"] in merged:
            by_group[r["group"]].append(r["path"])
    with tempfile.TemporaryDirectory() as td:
        def g(*a: str) -> bytes:
            return subprocess.run(["git", "-C", td, "-c", "user.name=x", "-c", "user.email=x@x", *a], capture_output=True, check=True).stdout

        g("init", "-q")
        for ps in by_group.values():
            for p in ps:
                if p in tgt.raw:
                    f = Path(td) / p
                    f.parent.mkdir(parents=True, exist_ok=True)
                    f.write_bytes(tgt.read(p))
        g("add", "-A"), g("commit", "-q", "--allow-empty", "-m", "master")
        for gid, ps in by_group.items():
            for p in ps:
                f = Path(td) / p
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_bytes(merged[p])
            g("add", "-A")
            (out / f"{gid}.patch").write_bytes(g("diff", "--cached", "--binary"))
            g("reset", "-q", "--hard"), g("clean", "-fdq")


def write_csv(path: Path, rows: list[dict], cols: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as f:
        w = csv.DictWriter(f, cols, extrasaction="ignore", lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


FILE_COLS = ["path", "group", "category", "status", "class", "conflicts", "delta", "releases", "deps", "flags"]


def cmd_files(a, c) -> None:
    rows, _ = analyze(c, a.target, patches=True)
    name = "files.csv" if a.target == "master" else f"files-{a.target.replace('/', '_')}.csv"
    write_csv(OUT / name, rows, FILE_COLS)
    summary = collections.Counter(r["status"] for r in rows)
    print(dict(summary))


# ---------------------------------------------------------------- commits stage
PRIOR_ROW = re.compile(r"^\|\s*`([0-9a-f]{8,12})`\s*\|(.*)\|\s*$")
PRIOR_OK = ("Already implemented", "Imported", "Adapted")


def prior_decisions() -> dict[str, tuple[str, str]]:
    """8-char upstream hash -> (done|excluded|deferred, doc) from the earlier hand-written sync docs."""
    out: dict[str, tuple[str, str]] = {}
    inv = ROOT / "docs" / "UPSTREAM_SYNC_INVENTORY_COMMITS.md"
    if inv.exists():
        for line in inv.read_text().splitlines():
            m = PRIOR_ROW.match(line)
            cells = [x.strip() for x in m.group(2).split("|")] if m else []
            if len(cells) >= 4:
                st = cells[3]
                out[m.group(1)[:8]] = ("done" if st in PRIOR_OK else "excluded" if st.startswith(("Intentionally", "Rejected")) else "deferred", "INVENTORY_COMMITS")
    rev = ROOT / "docs" / "UPSTREAM_3_0_SYNC_REVIEW.md"
    if rev.exists():
        part = rev.read_text().split("## Ported in this branch", 1)[-1].split("\n## ", 1)[0]
        for line in part.splitlines():
            m = re.match(r"^\|\s*(`[0-9a-f]{8,12}`[^|]*)\|", line)
            for h in re.findall(r"`([0-9a-f]{8,12})`", m.group(1)) if m else []:
                out.setdefault(h[:8], ("done", "3_0_SYNC_REVIEW"))
    return out


FLAG_RULES = (("security", re.compile(r"secur|vulnerab|\bcve\b|sanitiz|traversal|zip.?slip|exported|credential|certificate|\btls\b|\bssl\b|ssrf|redact|injection|permission|\bauth\b", re.I)),
              ("behavior", re.compile(r"\bdefaults?\b|no longer|\bremov(e|es|ed)\b|\brenam|migrat|disable|instead of|breaking", re.I)))
PATH_FLAGS = (("migration", re.compile(r"^app/schemas/|/database/")), ("deps", re.compile(r"libs\.versions\.toml$|\.gradle(\.kts)?$")),
              ("native", re.compile(r"/cpp/|jniLibs|native-artifacts")))


def commit_flags(subject: str, paths: list[str]) -> str:
    return ";".join([n for n, rx in FLAG_RULES if rx.search(subject)] + [n for n, rx in PATH_FLAGS if any(rx.search(x) for x in paths)])


CC = re.compile(r"^(\w+)(?:\(([^)]*)\))?!?:\s*(.*)")


def cmd_commits(a, c) -> None:
    base, target = c["base"], TAGNS + c["target"]
    rel = commit_release_map(c)
    rows = []
    fmt = "%H%x1f%an%x1f%as%x1f%s"
    raw = gits("log", "--no-merges", "--reverse", f"--format={fmt}", f"{base}..{target}")
    meta = [l.split("\x1f") for l in raw.splitlines()]
    master_subjects = collections.defaultdict(list)
    for h, s in (l.split("\x1f", 1) for l in gits("log", "master", "--format=%H%x1f%s").splitlines()):
        master_subjects[re.sub(r"\s*\(#\d+\)$", "", s).lower()].append(h)
    body = git("log", "master", "--format=%B").decode(errors="replace")
    cited = {x[:9] for x in re.findall(r"\b[0-9a-f]{9,40}\b", body)}
    tree_paths = set(gits("ls-tree", "-r", "--name-only", target).splitlines())
    reverted: set[str] = set()  # a Revert and its target are both obsolete; reverting a Revert makes the original live again
    by_subject = {m[3]: m[0] for m in meta}
    for h, _, _, s in meta:
        m = re.match(r'Revert "(.+)"', s)
        t = by_subject.get(m.group(1)) if m else None
        if t:
            if t in reverted and re.match(r"Revert ", dict((x[0], x[3]) for x in meta)[t]):
                orig = by_subject.get(re.match(r'Revert "(.+)"', dict((x[0], x[3]) for x in meta)[t]).group(1))
                reverted.discard(orig) if orig else None
            reverted |= {t, h}
    files_of = collections.defaultdict(list)
    cur = None
    for line in git("log", "--no-merges", "--no-renames", "--name-only", "--format=@%H", f"{base}..{target}").decode(errors="replace").splitlines():
        if line.startswith("@"):
            cur = line[1:]
        elif line:
            files_of[cur].append(line)
    ren = [(x.encode(), y.encode()) for x, y in c["rename"]]
    groups = Groups(c)
    prior = prior_decisions()
    fstatus = {r["path"]: r["status"] for r in csv.DictReader((OUT / "files.csv").open())} if (OUT / "files.csv").exists() else {}
    idx_dir = Path(tempfile.mkdtemp(prefix="usync-i-"))
    envs = {}
    for name, ref in (("master", "master"), ("target", target)):
        envs[name] = {**os.environ, "GIT_INDEX_FILE": str(idx_dir / name)}
        git("read-tree", ref, env=envs[name])

    def normalize(patch: bytes) -> bytes:
        for old, new in ren:
            patch = patch.replace(old, new)
        return patch

    def check(h: str) -> dict:
        raw = git("diff-tree", "-p", "--binary", "--no-renames", h)
        patch = normalize(raw)
        res = {}
        for key, env_name, extra, data in (("in_master", "master", ["-R"], patch), ("applies_master", "master", [], patch), ("survives", "target", ["-R"], raw)):
            r = subprocess.run(["git", "-C", str(ROOT), "apply", "--cached", "--check", *extra, "-"], input=data, capture_output=True, env=envs[env_name])
            res[key] = r.returncode == 0
        return res

    with cf.ThreadPoolExecutor(8) as ex:
        checks = list(ex.map(lambda m: check(m[0]), meta))
    for (h, author, date, subject), chk in zip(meta, checks):
        m = CC.match(subject)
        fs = files_of.get(h, [])
        npaths = [normalize(f.encode()).decode() for f in fs]
        key = re.sub(r"\s*\(#\d+\)$", "", subject).lower()
        in_master = chk["in_master"] or h[:9] in cited or bool(master_subjects.get(key))
        if h in reverted:
            status = "obsolete-reverted"
        elif fs and all(f not in tree_paths for f in fs):
            status = "obsolete-superseded"  # every touched file is gone in the target
        elif in_master or prior.get(h[:8], ("",))[0] == "done":
            status = "in-master"
        elif prior.get(h[:8], ("",))[0] == "excluded":
            status = "decided-excluded"
        elif npaths and fstatus and all(fstatus.get(x, "done") in ("done", "qmpv-only", "excluded") for x in npaths):
            status = "in-master"  # every file it touches already matches upstream's final state (or is excluded)
        elif not chk["survives"]:
            status = "modified-later"  # covered by the final-state file comparison, not as a commit port
        elif chk["applies_master"]:
            status = "clean-apply"
        else:
            status = "conflict"
        rows.append({"hash": h[:9], "release": rel.get(h, "?"), "date": date, "type": m.group(1) if m else "other", "scope": (m.group(2) or "") if m else "",
                     "status": status, "flags": commit_flags(subject, npaths), "prior": prior.get(h[:8], ("", ""))[0], "survives_v340": int(chk["survives"]), "files": len(fs),
                     "groups": ";".join(sorted({groups.of(p) for p in npaths})[:4]), "subject": subject[:110]})
    write_csv(OUT / "commits.csv", rows, ["hash", "release", "date", "type", "scope", "status", "flags", "prior", "survives_v340", "files", "groups", "subject"])
    print(collections.Counter(r["status"] for r in rows))


# ---------------------------------------------------------------- signals stage
def toml_versions(text: str) -> dict[str, str]:
    out = {}
    for sec in ("versions", "libraries", "plugins"):
        m = re.search(rf"^\[{sec}\]\n(.*?)(?=^\[|\Z)", text, re.M | re.S)
        for k, v in re.findall(r"^([\w.\-]+)\s*=\s*(.+)$", m.group(1) if m else "", re.M):
            vm = re.search(r'version(?:\.ref)?\s*=\s*"([^"]+)"', v) or re.fullmatch(r'"([^"]+)"', v.strip())
            mod = re.search(r'module\s*=\s*"([^"]+)"', v)
            out[f"{sec}:{k}"] = (mod.group(1) + "@" if mod else "") + (vm.group(1) if vm else v.strip()[:60])
    return out


def show(ref: str, path: str) -> str:
    try:
        return git("show", f"{ref}:{path}").decode(errors="replace")
    except RuntimeError:
        return ""


def manifest_components(text: str) -> dict[str, set]:
    out: dict[str, set] = collections.defaultdict(set)
    for kind in ("uses-permission", "uses-permission-sdk-23", "uses-feature", "activity", "service", "receiver", "provider", "activity-alias"):
        for n in re.findall(rf"<{kind}\b[^>]*?android:name=\"([^\"]+)\"", text):
            out[kind].add(n.replace("app.gyrolet.mpvrx", "com.quantummpv.app"))
    for n in re.findall(r'android:foregroundServiceType="([^"]+)"', text):
        out["fgs-type"].add(n)
    return out


def pref_keys(ref: str, upstream: bool) -> set[str]:
    out = set()
    for p in gits("ls-tree", "-r", "--name-only", ref, "app/src/main/java").splitlines():
        if "/preferences/" in p and p.endswith(".kt"):
            out |= set(re.findall(r'\b(?:get|getAndObserve)?(?:Boolean|String|Int|Long|Float|StringSet|Enum|Object)\(\s*"([A-Za-z0-9_.]+)"', show(ref, p)))
    return out


def schema_info(ref: str) -> dict:
    files = [p for p in gits("ls-tree", "-r", "--name-only", ref, "app/schemas").splitlines() if p.endswith(".json")]
    if not files:
        return {}
    latest = max(files, key=lambda p: int(Path(p).stem))
    j = json.loads(show(ref, latest))
    db = j["database"]
    return {"version": db["version"], "versions": sorted(int(Path(p).stem) for p in files), "tables": sorted(e["tableName"] for e in db["entities"])}


def cmd_signals(a, c) -> None:
    base, tgt = c["base"], TAGNS + c["target"]
    sig: dict = {}
    tv = {n: toml_versions(show(r, "gradle/libs.versions.toml")) for n, r in (("base", base), ("upstream", tgt), ("master", "master"))}
    d = []
    for k in sorted(set(tv["base"]) | set(tv["upstream"])):
        b, u, m = tv["base"].get(k), tv["upstream"].get(k), tv["master"].get(k)
        if b != u:
            d.append({"key": k, "base": b, "upstream": u, "master": m, "state": "same-as-upstream" if m == u else "missing" if m is None else "differs"})
    sig["dependencies"] = d
    sig["native"] = {"master": json.loads(show("master", "native-artifacts.json") or "{}").get("release_tag"),
                     "upstream_mpvlib": tv["upstream"].get("versions:mpvlib"), "base_mpvlib": tv["base"].get("versions:mpvlib")}
    sig["room"] = {"base": schema_info(base), "upstream": schema_info(tgt), "master": schema_info("master")}
    mb, mu, mm = (manifest_components(show(r, "app/src/main/AndroidManifest.xml")) for r in (base, tgt, "master"))
    sig["manifest"] = {k: {"added_upstream": sorted(mu[k] - mb[k]), "removed_upstream": sorted(mb[k] - mu[k]), "missing_in_master": sorted((mu[k] - mb[k]) - mm[k])}
                       for k in sorted(set(mu) | set(mb)) if (mu[k] ^ mb[k])}
    pb, pu, pm = pref_keys(base, True), pref_keys(tgt, True), pref_keys("master", False)
    sig["preferences"] = {"added_upstream": len(pu - pb), "missing_in_master": sorted((pu - pb) - pm), "removed_upstream": sorted(pb - pu)}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "signals.json").write_text(json.dumps(sig, indent=1, sort_keys=True) + "\n")
    print(f"deps {len(d)} | native {sig['native']} | room master {sig['room']['master'].get('version')} -> upstream {sig['room']['upstream'].get('version')} | prefs missing {len(sig['preferences']['missing_in_master'])}")


# ---------------------------------------------------------------- refs + prs stages
def cmd_setup(a, c) -> None:
    if "upstream" not in gits("remote").split():
        git("remote", "add", "upstream", f"https://github.com/{c['upstream']}.git")
    git("config", "--replace-all", "remote.upstream.fetch", "+refs/heads/*:refs/remotes/upstream/*")
    git("config", "--add", "remote.upstream.fetch", f"+refs/tags/*:{TAGNS}*")  # tags never touch QuantumMPV's own v* tags
    git("config", "remote.upstream.tagopt", "--no-tags")
    git("fetch", "upstream")
    for n in c["parity_prs"]:
        git("fetch", "-q", "origin", f"pull/{n}/head:refs/pr/{n}")


def cmd_refs(a, c) -> None:
    base, tgt = c["base"], TAGNS + c["target"]
    mb = gits("merge-base", "master", tgt)
    info = {"upstream": c["upstream"], "target": c["target"], "target_sha": gits("rev-parse", tgt)[:9], "master": gits("rev-parse", "master")[:9],
            "merge_base": mb[:9], "merge_base_matches_config": mb == c["base"], "merge_base_date": gits("log", "-1", "--format=%as", mb),
            "merge_base_tag": next(iter(gits("for-each-ref", "--points-at", mb, "--format=%(refname:strip=2)", TAGNS).split()), None),
            "upstream_tags_reachable_from_master": [t for t in release_tags(c) if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", TAGNS + t, "master"]).returncode == 0],
            "master_commits_since_base": int(gits("rev-list", "--count", f"{mb}..master")),
            "upstream_commits_since_base": int(gits("rev-list", "--count", f"{mb}..{tgt}")), "releases": []}
    prev = base
    for t in release_tags(c):
        r = TAGNS + t
        info["releases"].append({"tag": t, "sha": gits("rev-parse", r)[:9], "date": gits("log", "-1", "--format=%as", r),
                                 "non_merge_commits": int(gits("rev-list", "--no-merges", "--count", f"{prev}..{r}")), "ancestor_of_master": t in info["upstream_tags_reachable_from_master"]})
        prev = r
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "refs.json").write_text(json.dumps(info, indent=1) + "\n")
    print(json.dumps({k: v for k, v in info.items() if k != "releases"}))


def room_version(ref: str) -> int | None:
    out = git("grep", "-hE", r"^\s*version = [0-9]+,", ref, "--", "*MpvRxDatabase.kt", ok=(0, 1)).decode()
    m = re.search(r"version = (\d+)", out)
    return int(m.group(1)) if m else None


def cmd_prs(a, c) -> None:
    """Per parity PR: which pending upstream files it touches, and whether each moves QuantumMPV closer to v3.4.0."""
    master_rows = {r["path"]: r for r in csv.DictReader((OUT / "files.csv").open())}
    summary = {}
    for n in c["parity_prs"]:
        ref = f"refs/pr/{n}"
        mbase = gits("merge-base", "master", ref)
        touched = set(gits("diff", "--name-only", mbase, ref).splitlines())
        moved_on = set(gits("diff", "--name-only", mbase, "master").splitlines())  # master changed it after the PR forked
        rows, _ = analyze(c, ref, only=touched)
        out = {"touched": len(touched), "stale-base": 0, "closes": 0, "closer": 0, "farther": 0, "no-upstream-counterpart": 0, "groups": collections.Counter()}
        files = []
        for r in rows:
            m = master_rows.get(r["path"])
            if not m or m["status"] in ("qmpv-only", "excluded"):
                out["no-upstream-counterpart"] += 1
                continue
            now, before = r["status"], m["status"]
            d_now, d_before = int(r["delta"] or 0), int(m["delta"] or 0)
            kind = "stale-base" if r["path"] in moved_on else "closes" if now == "done" and before != "done" else "closer" if d_now < d_before else "farther" if d_now > d_before else "same"
            if kind in out:
                out[kind] += 1
            out["groups"][r["group"]] += 1
            files.append({"path": r["path"], "group": r["group"], "master": before, "pr": now, "delta_master": d_before, "delta_pr": d_now, "kind": kind})
        out["groups"] = dict(out["groups"])
        out["files"] = files
        summary[n] = out
        print(n, {k: v for k, v in out.items() if k not in ("files", "groups")})
    pids: dict[str, set] = {}
    subj: dict[str, str] = {}
    for n in c["parity_prs"]:
        shas = gits("rev-list", "--no-merges", f"master..refs/pr/{n}").split()
        ids = set()
        for h in shas:
            out = subprocess.run(["git", "-C", str(ROOT), "patch-id", "--stable"], input=git("diff-tree", "-p", h), capture_output=True).stdout.split()
            ids.add(out[0].decode() if out else h)
            subj[ids and (out[0].decode() if out else h)] = gits("log", "-1", "--format=%s", h)
        pids[str(n)] = ids
        summary[n]["commits"] = len(shas)
        summary[n]["room_version"] = room_version(f"refs/pr/{n}")
        try:
            meta = json.loads(subprocess.run(["gh", "api", f"repos/{c['fork']}/pulls/{n}"], capture_output=True, check=True).stdout)
            summary[n].update({"title": meta["title"], "draft": meta["draft"], "mergeable_state": meta.get("mergeable_state"), "head": meta["head"]["sha"][:8]})
        except (subprocess.CalledProcessError, FileNotFoundError):
            pass
    for n in c["parity_prs"]:
        others = set().union(*(v for k, v in pids.items() if k != str(n)))
        summary[n]["commits_shared_with_other_prs"] = len(pids[str(n)] & others)
    counts = collections.Counter(i for v in pids.values() for i in v)
    summary["shared_commit_subjects"] = sorted({subj[i] for i, k in counts.items() if k > 1})
    summary["master_room_version"] = room_version("master")
    summary["upstream_room_version"] = room_version(TAGNS + c["target"])
    (OUT / "prs.json").write_text(json.dumps(summary, indent=1) + "\n")


# ---------------------------------------------------------------- features stage (probe evaluation)
PROBE_ROOTS = ("app", "gradle", "native-artifacts.json")


def probe_hit(ref: str, probe: list) -> bool:
    """probe = [content_regex, optional path_regex] or ["path:<regex>"]. Case-insensitive, app/gradle sources only."""
    what, path_re = probe[0], re.compile(probe[1]) if len(probe) > 1 else None
    if what.startswith("path:"):
        rx = re.compile(what[5:], re.I)
        return any(rx.search(p) for p in gits("ls-tree", "-r", "--name-only", ref, *PROBE_ROOTS).splitlines())
    out = git("grep", "-lIiE", "-e", what, ref, "--", *PROBE_ROOTS, ok=(0, 1)).decode(errors="replace").splitlines()
    return any(not path_re or path_re.search(l.split(":", 1)[1]) for l in out)


def refs_to_probe(c: dict) -> dict[str, str]:
    refs = {"upstream": TAGNS + c["target"], "master": "master"}
    refs.update({f"#{n}": f"refs/pr/{n}" for n in c["parity_prs"]})
    return refs


def cmd_features(a, c) -> None:
    refs = refs_to_probe(c)
    jobs = [(f["id"], i, name, ref, pr) for f in c["features"] for i, pr in enumerate(f["probes"]) for name, ref in refs.items()]
    ajobs = [(f["id"], name, ref, pr) for f in c["features"] for pr in f.get("alt", []) for name, ref in refs.items() if name.startswith("#")]
    with cf.ThreadPoolExecutor(8) as ex:
        hits = dict(zip([(j[0], j[1], j[2]) for j in jobs], ex.map(lambda j: probe_hit(j[3], j[4]), jobs)))
        ahits = list(ex.map(lambda j: probe_hit(j[2], j[3]), ajobs))
    alt_ok: dict[str, collections.Counter] = collections.defaultdict(collections.Counter)
    for j, h in zip(ajobs, ahits):
        alt_ok[j[0]][j[1]] += h
    out = []
    for f in c["features"]:
        n = len(f["probes"])
        score = {name: sum(hits[(f["id"], i, name)] for i in range(n)) for name in refs}
        state = "done" if score["master"] == n else "partial" if score["master"] else "missing"
        out.append({**f, "probes_total": n, "score": score, "state": state, "probe_valid": score["upstream"] == n,
                    "pr_cover": [k for k in refs if k.startswith("#") and score[k] > score["master"]],
                    "pr_own": [k for k, v in alt_ok[f["id"]].items() if f.get("alt") and v == len(f["alt"])]})
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "features.json").write_text(json.dumps(out, indent=1) + "\n")
    bad = [f["id"] for f in out if not f["probe_valid"]]
    print(collections.Counter(f["state"] for f in out), "invalid probes:", bad)


# ---------------------------------------------------------------- report + acceptance
def cmd_list(a, c) -> None:
    """Pending files of one group, biggest first: the hand-porting worklist."""
    from upstream_sync_report import PENDING

    rows = [r for r in csv.DictReader((OUT / "files.csv").open()) if r["class"] in PENDING and (not a.group or r["group"] == a.group)]
    for r in sorted(rows, key=lambda r: (r["class"], -int(r["delta"] or 0))):
        print(f"{r['class']:26} hunks={r['conflicts']:>2} lines={r['delta']:>5} {r['releases'].split(',')[0]:7} {r['path']}")


def cmd_report(a, c) -> None:
    from upstream_sync_report import render  # same directory
    render(c, OUT)


def cmd_accept(a, c) -> None:
    from upstream_sync_report import run_acceptance
    sys.exit(run_acceptance(c, a.group))


def cmd_all(a, c) -> None:
    a.target = "master"
    for fn in (cmd_refs, cmd_files, cmd_commits, cmd_signals, cmd_features, cmd_prs, cmd_report):
        print(f"== {fn.__name__[4:]}")
        fn(a, c)


def main() -> None:
    sys.path.insert(0, str(Path(__file__).parent))
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("cmd", choices=["setup", "refs", "files", "commits", "signals", "features", "prs", "report", "accept", "list", "all"])
    ap.add_argument("--target", default="master", help="QuantumMPV ref to evaluate (files)")
    ap.add_argument("--group", help="acceptance: only this group")
    a = ap.parse_args()
    {"setup": cmd_setup, "refs": cmd_refs, "files": cmd_files, "commits": cmd_commits, "signals": cmd_signals, "features": cmd_features, "prs": cmd_prs,
     "report": cmd_report, "list": cmd_list, "accept": cmd_accept, "all": cmd_all}[a.cmd](a, cfg())


if __name__ == "__main__":
    main()

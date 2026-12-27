#!/usr/bin/env python3
"""Deterministic upstream (Riteshp2001/mpvRx) synchronization audit for QuantumMPV.

Reads git objects only. Never touches application code, branches or pull requests.
Output goes to docs/upstream-sync/data (small CSV/JSON, committed) and .sync-cache (patch bundles, local).

  python3 tools/upstream_sync.py setup             # non-destructive: remote identity, namespaced tags, PR heads, stale-master check
  python3 tools/upstream_sync.py all               # refs, files, commits, signals, scopes, features, prs, report
  python3 tools/upstream_sync.py list --group 14   # worklist (pending files and unresolved decisions); ids: WG-14-security-updates, 14, wg14, security
  python3 tools/upstream_sync.py accept --group 14 # auto acceptance checks; exit 1 = not done, 2 = bad group
  python3 tools/upstream_sync.py decide --match REGEX|feature:ID --decision keep|port|exclude|adapt --reason R --source S --status approved --by NAME
  python3 tools/upstream_sync.py files --target refs/pr/270   # score any ref against upstream (scratch output in .sync-cache)
Config: tools/upstream_sync_config.json. Decisions: tools/upstream_sync_decisions.json. Tests: tools/test_upstream_sync.py (offline, in CI).
"""
from __future__ import annotations

import argparse
import collections
import concurrent.futures as cf
import csv
import datetime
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
LEDGER_PATH = Path(__file__).with_name("upstream_sync_decisions.json")
MASTER = "master"  # QuantumMPV ref under audit; override with --master-ref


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


# ---------------------------------------------------------------- decision ledger
DECISIONS = ("keep", "port", "exclude", "adapt")
RESOLVING = ("keep", "exclude")  # an approved keep/exclude closes a file; port/adapt keep it pending


def load_ledger() -> list[dict]:
    """Persistent record of maintainer decisions (tools/upstream_sync_decisions.json). Invalid entries are an error, not ignored."""
    if not LEDGER_PATH.exists():
        return []
    out, seen = [], set()
    for e in json.loads(LEDGER_PATH.read_text())["decisions"]:
        where = e.get("id", "?")
        if e.get("decision") not in DECISIONS or e.get("status") not in ("proposed", "approved") or not e.get("reason") or not e.get("source"):
            raise ValueError(f"ledger entry {where}: needs decision in {DECISIONS}, status proposed|approved, reason and source")
        if e["status"] == "approved" and not (e.get("decided_by") and e.get("date")):
            raise ValueError(f"ledger entry {where}: approved entries need decided_by and date")
        if e.get("state") and (e["status"] != "approved" or e["state"] not in ("implemented", "equivalent", "superseded")):
            raise ValueError(f"ledger entry {where}: `state` is only allowed on approved entries and must be implemented|equivalent|superseded")
        if set(e.get("match", {})) not in ({"path"}, {"feature"}) or where in seen:
            raise ValueError(f"ledger entry {where}: match must be exactly one of path|feature, and ids must be unique")
        seen.add(where)
        out.append({**e, "rx": re.compile(e["match"]["path"]) if "path" in e["match"] else None})
    return out


def ledger_hit(led: list[dict], path: str | None = None, feature: str | None = None) -> dict | None:
    """The entry for a path or feature. When a proposal and its later approval both match, the approval decides."""
    hits = [e for e in led if (path and e["rx"] and e["rx"].search(path)) or (feature and e["match"].get("feature") == feature)]
    return next((e for e in hits if e["status"] == "approved"), hits[0] if hits else None)


def cmd_decide(a, c) -> None:
    """Append one decision. Approving needs --by; the date is today's (UTC)."""
    if a.status == "approved" and not a.by:
        raise SystemExit("error: approved decisions need --by NAME")
    if not (a.match and a.decision and a.reason and a.source):
        raise SystemExit("error: decide needs --match, --decision, --reason and --source")
    doc = json.loads(LEDGER_PATH.read_text()) if LEDGER_PATH.exists() else {"schema": 1, "decisions": []}
    nid = f"D{len(doc['decisions']) + 1:03d}"
    entry = {"id": nid, "match": {"feature": a.match[8:]} if a.match.startswith("feature:") else {"path": a.match}, "decision": a.decision,
             "status": a.status, "reason": a.reason, "source": a.source}
    if a.status == "approved":
        entry |= {"decided_by": a.by, "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")}
    doc["decisions"].append(entry)
    LEDGER_PATH.write_text(json.dumps(doc, indent=1) + "\n")
    load_ledger()  # validate what was written
    print(nid, "recorded")


def resolve_group(token: str, ids: list[str]) -> str:
    """Exact id, `14`, `wg14`, `wg-14`, or a unique prefix of the id or of its slug. Anything else exits 2."""
    t = token.strip().lower()
    low = {i.lower(): i for i in ids}
    if t in low:
        return low[t]
    m = re.fullmatch(r"(?:wg-?)?0*(\d{1,2})", t)
    hit = [i for i in ids if i.lower().startswith(f"wg-{int(m.group(1)):02d}-")] if m else [i for i in ids if t and (i.lower().startswith(t) or i.lower().split("-", 2)[-1].startswith(t))]
    if len(hit) == 1:
        return hit[0]
    print(f"error: {'ambiguous' if hit else 'unknown'} group {token!r}; " + (f"matches {', '.join(hit)}" if hit else f"valid ids: {', '.join(ids)}"), file=sys.stderr)
    raise SystemExit(2)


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


def mask_cdata(text: str) -> str:
    """Same-length copy with CDATA bodies blanked, so markup inside them cannot start or end an entry."""
    out, pos = [], 0
    while (start := text.find("<![CDATA[", pos)) >= 0 and (end := text.find("]]>", start + 9)) >= 0:
        out += [text[pos : start + 9], "_" * (end - start - 9)]
        pos = end
    out.append(text[pos:])
    return "".join(out)


def entry_spans(text: str) -> list[tuple[str, int, int]]:
    """(name, start, end) of every string, plurals and array entry."""
    return [(m.group(2), *m.span()) for m in ENTRY.finditer(mask_cdata(text))]


def entries(b: bytes) -> dict[str, str]:
    text = b.decode(errors="replace")
    return {name: text[start:end] for name, start, end in entry_spans(text)}


def canon(entry: str) -> str:
    """An entry's text with whitespace and the mpvRx brand normalised, to tell reworded strings from identical ones."""
    body = re.search(r">(.*)</", entry, re.S)
    return re.sub(r"(?i)mpv-?rx", "QuantumMPV", re.sub(r"\s+", " ", body.group(1) if body else entry).strip())


def diverged_defaults(tgt: "Side", up: "Side", path: str) -> frozenset:
    """Keys whose default English text differs between QuantumMPV and upstream. A translation written for upstream's text
    would describe something else, so a locale file does not take translations of these keys."""
    m = re.match(r"(app/src/main/res/)values-[^/]+/((?:strings|plurals|arrays)[a-z_]*\.xml)$", path)
    a, b = (tgt.read(m.group(1) + "values/" + m.group(2)), up.read(m.group(1) + "values/" + m.group(2))) if m else (None, None)
    if not a or not b:
        return frozenset()
    ea, eb = entries(a), entries(b)
    return frozenset(k for k in ea if k in eb and canon(ea[k]) != canon(eb[k]))


def drop_entries(data: bytes, skip: str, hold: frozenset) -> bytes:
    """A strings file without the entries `merge_strings` would keep out, for a file QuantumMPV does not have yet."""
    text = data.decode(errors="replace")
    spans = [(start, end) for name, start, end in entry_spans(text) if name in hold or (skip and re.search(skip, name))]
    for start, end in reversed(spans):  # by position, so equal text elsewhere is never touched
        while start > 0 and text[start - 1] in " \t":
            start -= 1
        while end < len(text) and text[end] in " \t":
            end += 1
        end += text[end : end + 1] == "\n"
        text = text[:start] + text[end:]
    return text.encode()


def merge_strings(cur: bytes, base: bytes, other: bytes, skip: str = "", hold: frozenset = frozenset()) -> tuple[int, bytes, dict]:
    """Key-level 3-way merge of an Android strings file that only adds keys QuantumMPV lacks. Reworded upstream text for a key
    QuantumMPV already has is held back (`held`): it describes upstream behavior that may not be on master yet. Keys matching
    `skip`, and keys in `hold`, stay out. Returns (keys both sides changed, merged, stats)."""
    mc, bc, uc = entries(cur), entries(base), entries(other)
    uc = {k: v for k, v in uc.items() if k not in hold and not (skip and re.search(skip, k))}
    text, add, held, conf = cur.decode(errors="replace"), [], 0, 0
    declared = set(re.findall(r"xmlns:([\w.-]+)=", text))
    for k, u in uc.items():
        m, b = mc.get(k), bc.get(k)
        if m is None:
            if b is None:
                if set(re.findall(r"\s([A-Za-z_][\w.-]*):[\w.-]+=", u)) - declared - {"xmlns", "xml"}:
                    held += 1  # uses a namespace prefix the target file does not declare; copying it would break the XML
                    continue
                add.append(u)
        elif u != m and u != b:
            held += 1
            conf += m != b
    if add:
        text = text.replace("</resources>", "".join(f"    {a}\n" for a in add) + "</resources>", 1)
    return conf, text.encode(), {"added": len(add), "held": held, "brand": sum("mpvRx" in a for a in add)}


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
                if STRINGS_FILE.match(p):
                    ub = drop_entries(ub, c.get("string_key_skip", ""), diverged_defaults(tgt, up, p))
                merged[p], row["delta"] = ub, ub.count(b"\n")
            else:
                row["flags"] += "binary;"  # never auto-ported: native libs and archives need provenance review
        elif cat == "upstream-changed-only":
            bb = base.read(p)
            n, m = merge3(tb, bb, ub, work) if text else (-1, b"")
            row["conflicts"], row["delta"] = max(n, 0), numstat(tb, ub, work) if text else 0
            if text and STRINGS_FILE.match(p):
                kept, m, st = merge_strings(tb, bb, ub, c.get("string_key_skip", ""), diverged_defaults(tgt, up, p))
                row["flags"] += f"keyed:+{st['added']}/held{st['held']};"
                n = 0
            if n == 0 and m == tb:
                row["status"] = "done"
            elif n == 0:
                row["status"], merged[p] = "clean", m
            else:
                row["status"] = "binary" if not text else "conflict"
        elif cat == "changed-in-both":
            bb = base.read(p)
            n, m = merge3(tb, bb, ub, work) if text else (-1, b"")
            row["conflicts"], row["delta"] = max(n, 0), numstat(tb, ub, work) if text else 0
            if STRINGS_FILE.match(p) and text:
                kept, m, st = merge_strings(tb, bb, ub, c.get("string_key_skip", ""), diverged_defaults(tgt, up, p))  # QuantumMPV's value wins
                row["flags"] += f"keyed:+{st['added']}/held{st['held']}/master-wins{kept};" + ("brand;" if st["brand"] else "")
                n = 0
            if n == 0 and m == tb:
                row["status"] = "done"  # upstream's change is already present in QuantumMPV
            elif n == 0:
                row["status"], merged[p] = "clean", m
            else:
                row["status"] = "binary" if not text else "conflict"
        elif cat == "added-in-both-differently":
            row["status"], row["delta"] = "conflict", numstat(tb, ub, work) if text else 0
            if STRINGS_FILE.match(p) and text:  # a locale file QuantumMPV added itself (and rebranded): compare by key
                kept, m, st = merge_strings(tb, b"", ub, c.get("string_key_skip", ""), diverged_defaults(tgt, up, p))
                row["flags"] += f"keyed:+{st['added']}/held{st['held']};"
                row["status"], row["conflicts"] = ("done", 0) if m == tb else ("clean", 0)
                if m != tb:
                    merged[p] = m
        elif cat.startswith("upstream-deleted"):
            row["status"] = "delete-candidate" if cat.endswith("unchanged") else "keep-review"
        elif cat.startswith("quantummpv-deleted"):
            row["status"] = "qmpv-removed"
        if groups.is_protected(p) and row["status"] in ("clean", "new-file", "conflict", "binary", "delete-candidate"):
            row["flags"] += "protected;"
        rows.append(row)
    flag_dependencies(rows, merged, tgt, up, groups)
    led = load_ledger()
    for r in rows:
        r["class"] = portability(r)
        d = ledger_hit(led, path=r["path"])
        r["decision"] = f"{d['id']}:{d['decision']}:{d['status']}" if d and r["class"] not in ("done", "qmpv-only") else ""
        if d and d["status"] == "approved" and d["decision"] in RESOLVING and r["class"] in PENDING:
            r["class"] = "decided-" + d["decision"]
    open_decisions = [r for r in rows if r["class"] == "decision"]
    with cf.ThreadPoolExecutor(8) as ex:
        for r, n in zip(open_decisions, ex.map(lambda r: reference_count(tgt.ref, r["path"]), open_decisions)):
            r["flags"] += f"refs:{n};"
            r["proposal"] = ("keep" if n or r["status"] == "keep-review" else "port")
    manifest = write_patches(rows, merged, tgt, up.ref) if patches else {}
    return rows, manifest


PENDING = ("clean-patch", "clean-needs-other-group", "new-file-copy", "new-file-needs-other-group", "adapt-small", "adapt-large", "architectural",
           "needs-other-group", "binary-review", "decision")


def reference_count(ref: str, path: str) -> int:
    """Files at ref (other than the file itself) that mention its base name: evidence for keep-vs-delete proposals."""
    stem = Path(path).stem
    out = git("grep", "-lwF", "-e", stem, ref, "--", "app", "gradle", ok=(0, 1)).decode(errors="replace").splitlines()
    return len([x for x in out if not x.split(":", 1)[1].endswith(path.rsplit("/", 1)[-1])])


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


def write_patches(rows: list[dict], merged: dict[str, bytes], tgt: Side, up_ref: str) -> dict:
    """One `git apply`-able patch per group (clean + new text files, protected paths excluded), kept under
    .sync-cache/patches/<target>-<upstream>/ so bundles for different commits never mix. Each bundle is checked
    with `git apply --cached --check` against the target tree and recorded in manifest.json."""
    tsha, usha = gits("rev-parse", tgt.ref)[:9], gits("rev-parse", up_ref)[:9]
    out = CACHE / "patches" / f"{tsha}-{usha}"
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("*"):
        old.unlink()
    by_group: dict[str, list[dict]] = collections.defaultdict(list)
    for r in rows:
        if r["status"] in ("clean", "new-file") and "protected" not in r["flags"] and r["path"] in merged and r["class"] in PENDING:
            by_group[r["group"]].append(r)
    manifest = {"target": tsha, "upstream": usha, "bundles": {}}
    idx = tempfile.mkdtemp(prefix="usync-b-") + "/index"
    env = {**os.environ, "GIT_INDEX_FILE": idx}
    git("read-tree", tgt.ref, env=env)
    with tempfile.TemporaryDirectory() as td:
        def g(*a: str) -> bytes:
            return subprocess.run(["git", "-C", td, "-c", "user.name=x", "-c", "user.email=x@x", *a], capture_output=True, check=True).stdout

        g("init", "-q")
        for rs in by_group.values():
            for r in rs:
                if r["path"] in tgt.raw:
                    f = Path(td) / r["path"]
                    f.parent.mkdir(parents=True, exist_ok=True)
                    f.write_bytes(tgt.read(r["path"]))
        g("add", "-A"), g("commit", "-q", "--allow-empty", "-m", "base")
        for gid, rs in sorted(by_group.items()):
            for r in rs:
                f = Path(td) / r["path"]
                f.parent.mkdir(parents=True, exist_ok=True)
                f.write_bytes(merged[r["path"]])
            g("add", "-A")
            patch = g("diff", "--cached", "--binary")
            g("reset", "-q", "--hard"), g("clean", "-fdq")
            (out / f"{gid}.patch").write_bytes(patch)
            chk = subprocess.run(["git", "-C", str(ROOT), "apply", "--cached", "--check", "-"], input=patch, capture_output=True, env=env)
            deps = sorted({d for r in rs for d in r.get("deps", "").split(";") if d})
            manifest["bundles"][gid] = {"files": len(rs), "bytes": len(patch), "sha256": hashlib.sha256(patch).hexdigest(),
                                        "textual_apply": "pass" if chk.returncode == 0 else "FAIL: " + chk.stderr.decode(errors="replace")[:200],
                                        "build_compatibility": "not-verified",
                                        "build_risk": "needs groups: " + ", ".join(deps) if deps else "no cross-group imports found (still unbuilt)"}
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1, sort_keys=True) + "\n")
    return manifest


def write_csv(path: Path, rows: list[dict], cols: list[str]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="") as f:
        w = csv.DictWriter(f, cols, extrasaction="ignore", lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


FILE_COLS = ["path", "group", "category", "status", "class", "conflicts", "delta", "releases", "deps", "decision", "proposal", "flags"]


def cmd_files(a, c) -> int:
    rows, manifest = analyze(c, a.target, patches=True)
    if a.target != MASTER:  # other refs are scratch results, never mixed into the committed data
        write_csv(CACHE / f"files-{a.target.replace('/', '_')}.csv", rows, FILE_COLS)
    else:
        write_csv(OUT / "files.csv", rows, FILE_COLS)
        write_csv(OUT / "decision_proposals.csv", [r for r in rows if r["class"] == "decision"], ["path", "group", "status", "proposal", "flags"])
        (OUT / "meta.json").write_text(json.dumps({"target_ref": a.target, "target_sha": gits("rev-parse", a.target), "upstream_sha": gits("rev-parse", TAGNS + c["target"]),
                                                "bundles": manifest.get("bundles", {})}, indent=1, sort_keys=True) + "\n")
    print(dict(collections.Counter(r["class"] for r in rows)))
    bad = {g: b["textual_apply"] for g, b in manifest.get("bundles", {}).items() if b["textual_apply"] != "pass"}
    print(f"bundles: {len(manifest.get('bundles', {}))} written to .sync-cache/patches/{manifest.get('target')}-{manifest.get('upstream')}; textual apply failures: {bad or 'none'}; build compatibility: not verified")
    return 1 if bad else 0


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
    for h, s in (l.split("\x1f", 1) for l in gits("log", MASTER, "--format=%H%x1f%s").splitlines()):
        master_subjects[re.sub(r"\s*\(#\d+\)$", "", s).lower()].append(h)
    body = git("log", MASTER, "--format=%B").decode(errors="replace")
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
    for name, ref in (("master", MASTER), ("target", target)):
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
    tv = {n: toml_versions(show(r, "gradle/libs.versions.toml")) for n, r in (("base", base), ("upstream", tgt), ("master", MASTER))}
    d = []
    for k in sorted(set(tv["base"]) | set(tv["upstream"])):
        b, u, m = tv["base"].get(k), tv["upstream"].get(k), tv["master"].get(k)
        if b != u:
            d.append({"key": k, "base": b, "upstream": u, "master": m, "state": "same-as-upstream" if m == u else "missing" if m is None else "differs"})
    sig["dependencies"] = d
    sig["native"] = {"master": json.loads(show(MASTER, "native-artifacts.json") or "{}").get("release_tag"),
                     "upstream_mpvlib": tv["upstream"].get("versions:mpvlib"), "base_mpvlib": tv["base"].get("versions:mpvlib")}
    sig["room"] = {"base": schema_info(base), "upstream": schema_info(tgt), "master": schema_info(MASTER)}
    mb, mu, mm = (manifest_components(show(r, "app/src/main/AndroidManifest.xml")) for r in (base, tgt, MASTER))
    sig["manifest"] = {k: {"added_upstream": sorted(mu[k] - mb[k]), "removed_upstream": sorted(mb[k] - mu[k]), "missing_in_master": sorted((mu[k] - mb[k]) - mm[k])}
                       for k in sorted(set(mu) | set(mb)) if (mu[k] ^ mb[k])}
    pb, pu, pm = pref_keys(base, True), pref_keys(tgt, True), pref_keys(MASTER, False)
    sig["preferences"] = {"added_upstream": len(pu - pb), "missing_in_master": sorted((pu - pb) - pm), "removed_upstream": sorted(pb - pu)}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "signals.json").write_text(json.dumps(sig, indent=1, sort_keys=True) + "\n")
    print(f"deps {len(d)} | native {sig['native']} | room master {sig['room']['master'].get('version')} -> upstream {sig['room']['upstream'].get('version')} | prefs missing {len(sig['preferences']['missing_in_master'])}")


# ---------------------------------------------------------------- refs + prs stages
def origin_head(ref: str) -> str | None:
    out = subprocess.run(["git", "-C", str(ROOT), "ls-remote", "origin", ref], capture_output=True, text=True)
    return out.stdout.split()[0] if out.returncode == 0 and out.stdout.split() else None


def cmd_setup(a, c) -> int:
    """Non-destructive: never rewrites remote config, never writes refs/tags/*, never moves a local branch."""
    remote = a.remote
    url_rx = re.compile(rf"[/:]{re.escape(c['upstream'])}(\.git)?/?$", re.I)
    if remote in gits("remote").split():
        url = gits("remote", "get-url", remote)
        if not url_rx.search(url):
            print(f"error: remote {remote!r} points at {url}, not {c['upstream']}. Nothing changed; use --remote NAME.", file=sys.stderr)
            return 2
    else:
        git("remote", "add", remote, f"https://github.com/{c['upstream']}.git")
    tags_before = gits("for-each-ref", "refs/tags")
    # a tag that already exists locally must still point where the remote says; a moved tag is reported before anything is fetched
    ls = subprocess.run(["git", "-C", str(ROOT), "ls-remote", "--tags", remote], capture_output=True, text=True)
    if ls.returncode:
        print("error: cannot list remote tags:\n" + ls.stderr[-300:], file=sys.stderr)
        return 2
    remote_tags = {l.split()[1][len("refs/tags/"):]: l.split()[0] for l in ls.stdout.splitlines() if not l.split()[1].endswith("^{}")}
    local_tags = {l.split()[2][len(TAGNS):]: l.split()[0] for l in gits("for-each-ref", TAGNS).splitlines()}
    moved_tags = sorted(t for t, sha in local_tags.items() if t in remote_tags and remote_tags[t] != sha)
    if moved_tags:
        print(f"error: upstream tag moved: {', '.join(moved_tags)}. Nothing fetched. Review, then delete {TAGNS}<tag> to accept the new target.", file=sys.stderr)
        return 2
    # explicit refspecs: branches may move (own namespace, forced); tags are not forced, so a re-pointed upstream tag is an error
    r = subprocess.run(["git", "-C", str(ROOT), "fetch", "--no-tags", remote, f"+refs/heads/master:refs/remotes/{remote}/master", f"refs/tags/*:{TAGNS}*"], capture_output=True, text=True)
    if r.returncode:
        print("error: fetch failed or an upstream tag moved:\n" + r.stderr[-600:], file=sys.stderr)
        return 2
    if gits("for-each-ref", "refs/tags") != tags_before:
        print("error: refs/tags changed during setup (should be impossible); aborting", file=sys.stderr)
        return 2
    # identity: the pinned base must be the tagged commit, in the target's history, and shared with master
    base_tag, tgt = c["base_tag"], TAGNS + c["target"]
    ok = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "-q", "--verify", f"{TAGNS}{base_tag}^{{commit}}"], capture_output=True, text=True)
    problems = []
    if ok.returncode or ok.stdout.strip() != c["base"]:
        problems.append(f"upstream tag {base_tag} is {ok.stdout.strip()[:9] or 'missing'}, config pins {c['base'][:9]}")
    if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", c["base"], tgt]).returncode:
        problems.append(f"{c['base'][:9]} is not an ancestor of {c['target']}")
    if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", c["base"], MASTER]).returncode:
        problems.append(f"{c['base'][:9]} is not an ancestor of {MASTER}: wrong repository or rewritten history")
    if problems:
        print("error: upstream identity check failed: " + "; ".join(problems), file=sys.stderr)
        return 2
    moved = []
    for n in c["parity_prs"]:
        old = subprocess.run(["git", "-C", str(ROOT), "rev-parse", "-q", "--verify", f"refs/pr/{n}"], capture_output=True, text=True).stdout.strip()
        git("fetch", "-q", "origin", f"+refs/pull/{n}/head:refs/pr/{n}")
        new = gits("rev-parse", f"refs/pr/{n}")
        if old and old != new:
            moved.append(f"#{n} {old[:8]}->{new[:8]}")
    print("upstream identity ok;", f"PR heads moved: {', '.join(moved)}" if moved else "PR heads unchanged")
    return check_stale(a, c)


def check_stale(a, c) -> int:
    """The audited master must be what origin has now. Reports, never fixes."""
    local, remote = gits("rev-parse", MASTER), origin_head("refs/heads/master")
    if remote is None:
        print("warning: could not reach origin to check for a stale master snapshot")
        return 0
    if local != remote:
        print(f"STALE: {MASTER} is {local[:9]} but origin/master is {remote[:9]}. Fetch it (`git fetch origin master`), fast-forward {MASTER} yourself, then rerun.", file=sys.stderr)
        return 3
    print(f"master snapshot current ({local[:9]})")
    return 0


def cmd_refs(a, c) -> None:
    base, tgt = c["base"], TAGNS + c["target"]
    mb = gits("merge-base", MASTER, tgt)
    info = {"upstream": c["upstream"], "target": c["target"], "target_sha": gits("rev-parse", tgt)[:9], "master": gits("rev-parse", MASTER)[:9], "master_ref": gits("rev-parse", "--abbrev-ref", MASTER), "master_full": gits("rev-parse", MASTER), "origin_master": origin_head("refs/heads/master"),
            "pr_heads": {str(n): gits("rev-parse", f"refs/pr/{n}") for n in c["parity_prs"]},
            "merge_base": mb[:9], "merge_base_matches_config": mb == c["base"], "merge_base_date": gits("log", "-1", "--format=%as", mb),
            "merge_base_tag": next(iter(gits("for-each-ref", "--points-at", mb, "--format=%(refname:strip=2)", TAGNS).split()), None),
            "upstream_tags_reachable_from_master": [t for t in release_tags(c) if subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", TAGNS + t, "master"]).returncode == 0],
            "master_commits_since_base": int(gits("rev-list", "--count", f"{mb}..{MASTER}")),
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
        mbase = gits("merge-base", MASTER, ref)
        touched = set(gits("diff", "--name-only", mbase, ref).splitlines())
        moved_on = set(gits("diff", "--name-only", mbase, MASTER).splitlines())  # master changed it after the PR forked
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
        out["touched_files"] = sorted(touched)
        out["db_files"] = sorted(x for x in touched if re.search(r"^app/schemas/|/database/|DatabaseModule\.kt$", x))
        mig = git("diff", "-U0", mbase, ref, "--", "*DatabaseModule.kt", "*MpvRxDatabase.kt").decode(errors="replace")
        out["migrations"] = sorted(set(f"{a}->{b}" for a, b in re.findall(r"^\+.*\bMIGRATION_(\d+)_(\d+)\b", mig, re.M)))
        out["files"] = files
        summary[n] = out
        print(n, {k: v for k, v in out.items() if k not in ("files", "groups", "touched_files", "db_files")})
    pids: dict[str, set] = {}
    subj: dict[str, str] = {}
    for n in c["parity_prs"]:
        shas = gits("rev-list", "--no-merges", f"{MASTER}..refs/pr/{n}").split()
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
    for n in c["parity_prs"]:
        summary[n]["unique_commits"] = sum(1 for i in pids[str(n)] if counts[i] == 1)
        summary[n]["file_subset_of"] = [m for m in c["parity_prs"] if m != n and set(summary[n]["touched_files"]) <= set(summary[m]["touched_files"])] if summary[n]["touched_files"] else []
    try:
        listing = json.loads(subprocess.run(["gh", "api", f"repos/{c['fork']}/pulls?state=open&per_page=100"], capture_output=True, check=True).stdout)
        summary["other_open"] = [{"number": x["number"], "title": x["title"], "head": x["head"]["ref"]} for x in listing if x["number"] not in c["parity_prs"]]
    except (subprocess.CalledProcessError, FileNotFoundError):
        summary["other_open"] = []
    summary["shared_commit_subjects"] = sorted({subj[i] for i, k in counts.items() if k > 1})
    summary["master_room_version"] = room_version(MASTER)
    summary["upstream_room_version"] = room_version(TAGNS + c["target"])
    (OUT / "prs.json").write_text(json.dumps(summary, indent=1) + "\n")


# ---------------------------------------------------------------- features stage (evidence-based states)
PROBE_ROOTS = ("app", "gradle", "native-artifacts.json", ":(exclude)app/src/test", ":(exclude)app/src/androidTest")
TEST_ROOTS = ("app/src/test", "app/src/androidTest")
STATES = ("implemented", "partial", "missing", "equivalent", "superseded", "needs-review")
RANK = {"missing": 0, "needs-review": 1, "partial": 2, "equivalent": 3, "implemented": 4, "superseded": 4}


def probe_files(ref: str, probe: list, tests: bool = False) -> int:
    """Files at ref matching probe = [content_regex, optional path_regex, optional min_files] or ["path:<regex>"].
    min_files > 1 requires a caller besides the definition. Case-insensitive; source roots exclude tests unless tests=True.
    Android resources never match: a string added by a resource sync does not mean the feature it describes works."""
    what, path_re = probe[0], re.compile(probe[1]) if len(probe) > 1 and probe[1] else None
    if what.startswith("path:"):
        rx = re.compile(what[5:], re.I)
        return sum(bool(rx.search(p)) for p in gits("ls-tree", "-r", "--name-only", ref, *PROBE_ROOTS[:3]).splitlines())
    roots = TEST_ROOTS if tests else PROBE_ROOTS
    out = git("grep", "-lIiE", "-e", what, ref, "--", *roots, ok=(0, 1)).decode(errors="replace").splitlines()
    paths = [l.split(":", 1)[1] for l in out]
    return sum(1 for f in paths if "/src/main/res/" not in f and (not path_re or path_re.search(f)))


def probe_hit(ref: str, probe: list, tests: bool = False) -> bool:
    return probe_files(ref, probe, tests) >= (probe[2] if len(probe) > 2 else 1)


def refs_to_probe(c: dict) -> dict[str, str]:
    refs = {"upstream": TAGNS + c["target"], "master": MASTER}
    refs.update({f"#{n}": f"refs/pr/{n}" for n in c["parity_prs"]})
    return refs


def feature_state(f: dict, ev: dict, corroborated: bool) -> str:
    """Identifier hits alone never prove absence: `missing` needs corroboration from upstream commits or pending files."""
    n = len(f["probes"])
    if ev["hits"] == n:
        return "implemented"
    if ev["hits"]:
        return "partial"
    if ev["alt"]:
        return "equivalent" if ev["tests"] else "needs-review"
    return "missing" if corroborated else "needs-review"


def evidence_commits(f: dict, commits: list[dict]) -> list[dict]:
    hashes = {h[:7] for h in f.get("evidence", [])}
    rx = re.compile(f["subjects"], re.I) if f.get("subjects") else None
    return [x for x in commits if x["hash"][:7] in hashes or (rx and rx.search(x["subject"]))]


def corroborated(f: dict, commits: list[dict], files: list[dict]) -> bool:
    ec = evidence_commits(f, commits)
    if ec and all(x["status"] in ("in-master", "decided-excluded", "obsolete-reverted", "obsolete-superseded") for x in ec):
        return False  # upstream's own changes for this feature are all accounted for: absence of an identifier proves nothing
    if any(x["status"] in ("conflict", "modified-later", "clean-apply") for x in ec):
        return True
    rx = [re.compile(p) for p in f.get("paths", [])]
    return bool(rx) and any(r["class"] in PENDING and r["class"] != "decision" and any(x.search(r["path"]) for x in rx) for r in files)


def cmd_features(a, c) -> int:
    refs = refs_to_probe(c)
    commits, files = list(csv.DictReader((OUT / "commits.csv").open())), list(csv.DictReader((OUT / "files.csv").open()))
    led = load_ledger()
    jobs = []
    for f in c["features"]:
        for name, ref in refs.items():
            jobs += [(f["id"], name, "probes", i, ref, pr, False) for i, pr in enumerate(f["probes"])]
            jobs += [(f["id"], name, "alt", i, ref, pr, False) for i, pr in enumerate(f.get("alt", []))]
            jobs += [(f["id"], name, "tests", i, ref, pr, True) for i, pr in enumerate(f.get("tests", []))]
    with cf.ThreadPoolExecutor(8) as ex:
        res = dict(zip([(j[0], j[1], j[2], j[3]) for j in jobs], ex.map(lambda j: probe_hit(j[4], j[5], j[6]), jobs)))
    out = []
    for f in c["features"]:
        corr = corroborated(f, commits, files)
        states, evs = {}, {}
        for name in refs:
            ev = {"hits": sum(res[(f["id"], name, "probes", i)] for i in range(len(f["probes"]))),
                  "alt": bool(f.get("alt")) and all(res[(f["id"], name, "alt", i)] for i in range(len(f["alt"]))),
                  "tests": bool(f.get("tests")) and all(res[(f["id"], name, "tests", i)] for i in range(len(f["tests"])))}
            evs[name], states[name] = ev, feature_state(f, ev, corr)
        d = ledger_hit(led, feature=f["id"])
        state = states["master"]
        if d and d["status"] == "approved" and d.get("state"):
            state = d["state"]
        pr_cover = [k for k, v in states.items() if k.startswith("#") and RANK[v] > RANK[states["master"]] and v in ("implemented", "equivalent", "partial")]
        out.append({**f, "probes_total": len(f["probes"]), "valid": evs["upstream"]["hits"] == len(f["probes"]), "state": state, "states": states, "evidence_detail": evs["master"],
                    "corroborated": corr, "evidence_commits": [x["hash"][:7] for x in evidence_commits(f, commits)][:8],
                    "disposition": f"{d['id']} {d['decision']} ({d['status']})" if d else "", "pr_cover": pr_cover,
                    "pr_own": [k for k in pr_cover if evs[k]["alt"] and not evs[k]["hits"]]})
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "features.json").write_text(json.dumps(out, indent=1) + "\n")
    bad = [f["id"] for f in out if not f["valid"]]
    print(dict(collections.Counter(f["state"] for f in out)), "probes invalid at upstream:", bad or "none")
    return 1 if bad else 0


# ---------------------------------------------------------------- scopes stage (original audit ledger reconciliation)
SCOPE_REF = re.compile(r"\((S\d{2}(?:\.\d+)?(?:\s*[,\u2013-]\s*S?\d{2}(?:\.\d+)?)*)\)")


def expand_scopes(text: str) -> list[str]:
    ids: list[str] = []
    for m in SCOPE_REF.finditer(text):
        parts = re.split(r"\s*([,\u2013-])\s*", m.group(1))
        toks = [t for t in parts[::2]]
        seps = parts[1::2]
        for i, t in enumerate(toks):
            t = t if t.startswith("S") else "S" + t
            ids.append(t)
            if i < len(seps) and seps[i] in "\u2013-":  # S01\u2013S03 is a range
                lo, hi = int(t[1:3]), int(re.sub(r"\D", "", toks[i + 1].lstrip("S")[:2]))
                ids += [f"S{k:02d}" for k in range(lo + 1, hi)]
    return ids


def cmd_scopes(a, c) -> int:
    """Reconcile the original audit pack (scopes S01.., checkpoints) with what the repository can prove.
    The pack's own ledger is not in the repository: a CSV placed at config scopes.ledger is used if present."""
    sc = c["scopes"]
    groups = Groups(c)
    refs = {"master": MASTER, **{f"#{n}": f"refs/pr/{n}" for n in c["parity_prs"]}}
    found: dict[str, dict] = {}
    checkpoints: dict[str, int] = {}
    for name, ref in refs.items():
        rng = ref if name == "master" else f"{MASTER}..{ref}"
        for line in gits("log", "--no-merges", "--format=%H%x1f%s", rng).splitlines():
            h, subj = line.split("\x1f", 1)
            if name != "master" and re.match(r"PR-\d+:", subj):
                checkpoints[name] = checkpoints.get(name, 0) + 1
            for sid in sorted(set(expand_scopes(subj))):
                e = found.setdefault(sid, {"commits": [], "where": set(), "groups": set()})
                e["commits"].append(h[:9])
                e["where"].add(name)
                e["groups"] |= {groups.of(p) for p in gits("diff-tree", "--no-commit-id", "--name-only", "-r", h).splitlines()} - {"excluded", "UNASSIGNED"}
    for n in [263, *c["parity_prs"]]:  # PR bodies name scopes that no commit subject does (S04, S12, S61)
        try:
            body = json.loads(subprocess.run(["gh", "api", f"repos/{c['fork']}/pulls/{n}"], capture_output=True, check=True).stdout)["body"] or ""
        except (subprocess.CalledProcessError, FileNotFoundError):
            continue
        for m in sorted(set(re.findall(r"\bS\d{2}(?:\.\d+)?\b", body))):
            e = found.setdefault(m.split(".")[0], {"commits": [], "where": set(), "groups": set()})
            e["where"].add(f"#{n} body")
    rows, errs = load_checkpoints(c)
    out = {"expected_scopes": len(sc["expected"]), "expected_checkpoints": sum(e["n"] for e in sc["expected"].values()), "ledger_path": sc["ledger"], "ledger_rows": len(rows),
           "valid": not errs, "errors": errs[:25], "error_count": len(errs),
           "referenced": {k: {"commits": sorted(set(v["commits"]))[:6], "where": sorted(v["where"]), "groups": sorted(v["groups"])} for k, v in sorted(found.items())},
           "pr_checkpoint_commits": checkpoints}
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "scopes.json").write_text(json.dumps(out, indent=1, sort_keys=True) + "\n")
    print(f"audit ledger: {len(rows)} of {out['expected_checkpoints']} checkpoints, {len({r.get('scope_id') for r in rows})} of {out['expected_scopes']} scopes, "
          f"{'valid' if not errs else str(len(errs)) + ' errors, first: ' + errs[0]}; scopes named in history/bodies: {len(found)}; PR checkpoint commits: {sum(checkpoints.values())}")
    return 1 if errs else 0


CP_ID = re.compile(r"^(S\d{2})\.([1-9]\d*)$")
CP_COLS = ("scope_id", "checkpoint_id", "title", "pr", "tracker")


def validate_checkpoints(rows: list[dict], expected: dict, trackers: set[str]) -> list[str]:
    """Strict check of an audit ledger against the original plan's structure (scope -> PR and checkpoint count).
    Reports missing, duplicate and fabricated ids, wrong PR, wrong scope prefix, empty fields and unknown trackers."""
    errs: list[str] = []
    exp_ids = {f"{sc}.{i}" for sc, e in expected.items() for i in range(1, e["n"] + 1)}
    if not rows:
        return [f"ledger is empty: expected {len(exp_ids)} checkpoints in {len(expected)} scopes"]
    for r in rows:
        miss = [k for k in CP_COLS if not (r.get(k) or "").strip()]
        if miss:
            errs.append(f"{r.get('checkpoint_id') or '?'}: empty {', '.join(miss)}")
    ids = [(r.get("checkpoint_id") or "").strip() for r in rows]
    dup = sorted(i for i, n in collections.Counter(ids).items() if n > 1)
    if dup:
        errs.append(f"duplicate checkpoint ids: {', '.join(dup[:8])}{' ...' if len(dup) > 8 else ''}")
    for r in rows:
        cid, sc, pr, tr = ((r.get(k) or "").strip() for k in ("checkpoint_id", "scope_id", "pr", "tracker"))
        m = CP_ID.match(cid)
        if not m:
            errs.append(f"{cid or '?'}: malformed checkpoint id")
        elif m.group(1) != sc:
            errs.append(f"{cid}: scope_id {sc} does not match its id")
        if sc not in expected:
            errs.append(f"{cid or '?'}: scope {sc or '?'} is not in the original plan (fabricated)")
        elif pr != expected[sc]["pr"]:
            errs.append(f"{cid}: pr {pr} but the original plan puts {sc} in {expected[sc]['pr']}")
        if tr and tr not in trackers:
            errs.append(f"{cid}: tracker {tr!r} is not a feature, work group or ledger id")
    have = set(ids)
    missing, fabricated = sorted(exp_ids - have), sorted(have - exp_ids)
    if missing:
        errs.append(f"{len(missing)} of {len(exp_ids)} expected checkpoints missing: {', '.join(missing[:8])}{' ...' if len(missing) > 8 else ''}")
    if fabricated:
        errs.append(f"{len(fabricated)} checkpoint ids not in the original plan: {', '.join(fabricated[:8])}{' ...' if len(fabricated) > 8 else ''}")
    uncovered = sorted(set(expected) - {(r.get("scope_id") or "").strip() for r in rows})
    if uncovered:
        errs.append(f"{len(uncovered)} of {len(expected)} scopes have no checkpoint: {', '.join(uncovered[:8])}")
    return errs


def tracker_ids(c: dict) -> set[str]:
    return {f["id"] for f in c["features"]} | {g["id"] for g in c["groups"]} | {e["id"] for e in load_ledger()}


def load_checkpoints(c: dict) -> tuple[list[dict], list[str]]:
    path = ROOT / c["scopes"]["ledger"]
    if not path.exists():
        return [], [f"{c['scopes']['ledger']} is missing"]
    with path.open() as f:
        reader = csv.DictReader(f)
        if tuple(reader.fieldnames or ()) != CP_COLS:
            return [], [f"columns must be exactly {','.join(CP_COLS)}"]
        rows = list(reader)
    return rows, validate_checkpoints(rows, c["scopes"]["expected"], tracker_ids(c))


def scope_gate(c: dict) -> tuple[bool, str]:
    rows, errs = load_checkpoints(c)
    n = sum(e["n"] for e in c["scopes"]["expected"].values())
    ok = not errs
    return ok, f"{len({r['scope_id'] for r in rows})}/{len(c['scopes']['expected'])} scopes, {len({r['checkpoint_id'] for r in rows})}/{n} checkpoints" + ("" if ok else f"; {len(errs)} errors, first: {errs[0]}")


def cmd_checkpoints(a, c) -> int:
    """Reconcile every audit checkpoint against master, its owning draft PR and upstream v3.4.0 via its tracker entry."""
    rows, errs = load_checkpoints(c)
    if errs:
        print("error: invalid audit ledger: " + errs[0], file=sys.stderr)
        return 1
    feats = {f["id"]: f for f in json.loads((OUT / "features.json").read_text())}
    prs = json.loads((OUT / "prs.json").read_text())
    scopes = json.loads((OUT / "scopes.json").read_text())["referenced"]
    files = list(csv.DictReader((OUT / "files.csv").open()))
    pending = collections.Counter(r["group"] for r in files if r["class"] in PENDING)
    sc, led = c["scopes"], load_ledger()
    over = sc.get("overrides", {})
    bad = sorted(set(over) - {r["checkpoint_id"] for r in rows})
    if bad:
        print(f"error: overrides name unknown checkpoints: {bad}", file=sys.stderr)
        return 1
    out = []
    for r in rows:
        owner = sc["draft_of"][r["pr"]]
        tr, ref = r["tracker"], scopes.get(r["scope_id"], {})
        named = [w for w in ref.get("where", []) if owner and w in (f"#{owner}", f"#{owner} body")] + (["master"] if owner == 263 and "master" in ref.get("where", []) else [])
        f = feats.get(tr)
        if f:
            kind, master = "feature", f["state"]
            drafts = f["states"].get(f"#{owner}") if owner and f"#{owner}" in f["states"] else None
            v340 = f"{f['release']} {'probe-valid' if f['valid'] else 'PROBE-INVALID'}"
            decided = bool(f["disposition"]) and "approved" in f["disposition"] and any(k in f["disposition"] for k in ("keep", "exclude"))
            gated = bool(f.get("gate")) and "approved" not in f["disposition"]
            better = bool(drafts) and RANK[drafts] > RANK[f["states"]["master"]] and drafts in ("implemented", "equivalent", "partial")
            ev = f"feature {tr}: master={master}" + (f", {owner}={drafts}" if drafts else "") + (f", {f['disposition']}" if f["disposition"] else "")
        else:
            kind = "work-group" if tr.startswith("WG-") else "ledger"
            master = f"pending={pending[tr]}" if kind == "work-group" else "ledger-entry"
            drafts, decided, gated, better = None, kind == "ledger", False, False
            touch = prs[str(owner)]["groups"].get(tr, 0) if owner and str(owner) in prs else 0
            v340 = f"{pending[tr]} pending files" if kind == "work-group" else "-"
            ev = f"group {tr}: {pending[tr]} pending files at v3.4.0" + (f"; #{owner} touches {touch}" if owner else "")
        touches = kind == "work-group" and owner and prs.get(str(owner), {}).get("groups", {}).get(tr, 0) > 0
        if r["checkpoint_id"] in over:
            status, ev = over[r["checkpoint_id"]]["status"], over[r["checkpoint_id"]]["reason"] + "; " + ev
        elif decided:
            status = "decided"
        elif owner is None:
            status = "no-draft"
        elif gated:
            status = "gated"
        elif r["pr"] == "PR-01":
            status = "merged-recheck" if named else "merged-unnamed"
        elif kind == "feature" and master in ("implemented", "equivalent", "superseded"):
            status = "feature-on-master"
        elif better:
            status = "feature-in-draft"
        elif named:
            status = "draft-named"
        elif touches:
            status = "draft-touches"
        else:
            status = "open"
        out.append({"checkpoint_id": r["checkpoint_id"], "scope_id": r["scope_id"], "pr": r["pr"], "owner_draft": owner or "", "tracker": tr, "tracker_kind": kind, "master": master,
                    "owner_draft_state": drafts or "", "v340": v340, "status": status, "named_in": ";".join(named), "evidence": ev})
    write_csv(OUT / "checkpoints.csv", out, ["checkpoint_id", "scope_id", "pr", "owner_draft", "tracker", "tracker_kind", "master", "owner_draft_state", "v340", "status", "named_in", "evidence"])
    print(f"reconciled {len(out)} checkpoints:", dict(collections.Counter(x["status"] for x in out)))
    return 0


# ---------------------------------------------------------------- report + acceptance
def cmd_list(a, c) -> int:
    """Pending files (including unresolved decisions) of one group, or of all groups, biggest first."""
    if not (OUT / "files.csv").exists():
        print("error: no data; run `all` first", file=sys.stderr)
        return 2
    rows = [r for r in csv.DictReader((OUT / "files.csv").open()) if r["class"] in PENDING and (not a.group or r["group"] == a.group)]
    for r in sorted(rows, key=lambda r: (r["group"], r["class"], -int(r["delta"] or 0))):
        extra = f" proposal={r['proposal']}" if r.get("proposal") else ""
        print(f"{r['group'][:5]} {r['class']:26} hunks={r['conflicts']:>2} lines={r['delta']:>5} {r['releases'].split(',')[0]:7} {r['path']}{extra}")
    print(f"{len(rows)} pending files" + (f" in {a.group}" if a.group else ""), file=sys.stderr)
    return 0


def data_fresh(c) -> str | None:
    """None when data/ was produced from the current master and upstream target; otherwise the reason it is stale."""
    try:
        meta, refs = json.loads((OUT / "meta.json").read_text()), json.loads((OUT / "refs.json").read_text())
    except FileNotFoundError:
        return "data/ is missing; run `all`"
    if meta["target_sha"] != gits("rev-parse", MASTER) or refs["master_full"] != gits("rev-parse", MASTER):
        return f"data was built from master {meta['target_sha'][:9]}, current is {gits('rev-parse', MASTER)[:9]}"
    if meta["upstream_sha"] != gits("rev-parse", TAGNS + c["target"]):
        return "upstream target changed since data was built"
    return None


def cmd_report(a, c) -> int:
    from upstream_sync_report import render  # same directory

    why = data_fresh(c)
    if why:
        print(f"error: stale data: {why}. Rerun `python3 tools/upstream_sync.py all`.", file=sys.stderr)
        return 3
    render(c, OUT)
    return 0


def cmd_accept(a, c) -> int:
    from upstream_sync_report import run_acceptance

    return run_acceptance(c, a.group)


def cmd_all(a, c) -> int:
    a.target = a.target or MASTER
    rc = check_stale(a, c)
    if rc:
        return rc
    for fn in (cmd_refs, cmd_files, cmd_commits, cmd_signals, cmd_scopes, cmd_features, cmd_prs, cmd_checkpoints, cmd_report):
        print(f"== {fn.__name__[4:]}")
        rc = fn(a, c)
        if rc:
            return rc
    return 0


def main() -> None:
    global MASTER
    sys.path.insert(0, str(Path(__file__).parent))
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("cmd", choices=sorted(COMMANDS))
    ap.add_argument("--target", default=None, help="QuantumMPV ref to evaluate (files); default: the master ref")
    ap.add_argument("--group", help="list/accept: group id, number (14), wg14 or a unique prefix")
    ap.add_argument("--master-ref", default="master", help="QuantumMPV ref under audit (default: %(default)s)")
    ap.add_argument("--remote", default="upstream", help="setup: name of the upstream remote")
    for opt in ("match", "decision", "reason", "source", "by"):
        ap.add_argument(f"--{opt}")
    ap.add_argument("--status", default="proposed", choices=["proposed", "approved"])
    a = ap.parse_args()
    MASTER = a.master_ref
    c = cfg()
    if a.group:
        a.group = resolve_group(a.group, [g["id"] for g in c["groups"]])
    a.target = a.target or MASTER
    sys.exit(COMMANDS[a.cmd](a, c) or 0)


COMMANDS = {"setup": cmd_setup, "refs": cmd_refs, "files": cmd_files, "commits": cmd_commits, "signals": cmd_signals, "features": cmd_features, "prs": cmd_prs,
            "scopes": cmd_scopes, "checkpoints": cmd_checkpoints, "report": cmd_report, "accept": cmd_accept, "list": cmd_list, "decide": cmd_decide, "all": cmd_all}


if __name__ == "__main__":
    main()

"""Renders the generated documents under docs/upstream-sync and runs acceptance checks.

Used by tools/upstream_sync.py (`report`, `accept`). No network and no LLM: every document is a pure function of
data/, the config, the decision ledger and git objects, so equal inputs give byte-identical output.
"""
from __future__ import annotations

import collections
import csv
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs" / "upstream-sync"
CLASS_HELP = {
    "clean-patch": "3-way merge is clean; patch bundle available",
    "clean-needs-other-group": "clean merge, but imports or resources from another group",
    "new-file-copy": "file does not exist in QuantumMPV; package-normalized copy",
    "new-file-needs-other-group": "new file that depends on another group's files",
    "adapt-small": "conflict with at most 2 hunks and at most 60 changed lines",
    "adapt-large": "conflict with at most 8 hunks and at most 400 changed lines",
    "architectural": "unresolved symbols or a large conflict; QuantumMPV's design differs",
    "needs-other-group": "needs files from another group first",
    "binary-review": "binary (native library, archive); needs provenance review",
    "decision": "upstream deleted it or QuantumMPV removed it; no approved ledger decision yet",
    "decided-keep": "approved ledger decision: keep QuantumMPV's version",
    "decided-exclude": "approved ledger decision: do not port",
}


def load(name: str):
    p = DOCS / "data" / name
    return list(csv.DictReader(p.open())) if name.endswith(".csv") else json.loads(p.read_text())


def table(head: list[str], rows: list[list]) -> str:
    out = ["| " + " | ".join(head) + " |", "|" + "|".join("---" for _ in head) + "|"]
    out += ["| " + " | ".join(str(x) for x in r) + " |" for r in rows]
    return "\n".join(out) + "\n"


def short(wg: str) -> str:
    return "-".join(wg.split("-", 2)[:2]) if wg.startswith("WG-") else wg


def pend():
    import upstream_sync as u

    return u.PENDING


def destination(c: dict, wg: str) -> str:
    """Where a work group's remaining work goes: a host draft, a new PR, a gated slot, or distributed."""
    pl = c["plan"]
    new = next((n["id"] for n in pl["new"] if wg in n["groups"]), None)
    gated = next((n["id"] for n in pl["gated"] if wg in n["groups"]), None)
    host = pl["hosts"].get(wg, {}).get("pr")
    parts = ([f"#{host}"] if host else []) + ([new] if new else []) + ([f"{gated} (gated)"] if gated else [])
    return " + ".join(parts) or "distributed"


def pr_nodes(c: dict, wg: str) -> list[str]:
    pl = c["plan"]
    host = pl["hosts"].get(wg, {}).get("pr")
    return ([f"#{host}"] if host else []) + [n["id"] for n in pl["new"] if wg in n["groups"]]


def validate_plan(c: dict) -> list[str]:
    """Rules the consolidated plan must satisfy; returns violations (the unit tests assert none)."""
    pl, bad = c["plan"], []
    hosted = collections.defaultdict(set)
    for wg, h in pl["hosts"].items():
        if h["pr"]:
            hosted[f"#{h['pr']}"].add(pl["risk"].get(wg))
    for n in pl["new"]:
        hosted[n["id"]] |= {pl["risk"].get(g) for g in n["groups"]}
    for pr, risks in hosted.items():
        risks.discard(None)
        if len(risks) > 1:
            bad.append(f"{pr} combines high-risk categories {sorted(risks)}")
    ids = {g["id"] for g in c["groups"]}
    placed = set(pl["hosts"]) | {g for n in pl["new"] + pl["gated"] for g in n["groups"]}
    bad += [f"group {g} has no destination" for g in sorted(ids - placed)]
    bad += [f"host {h['pr']} of {wg} is not a parity PR" for wg, h in pl["hosts"].items() if h["pr"] and h["pr"] not in c["parity_prs"]]
    return bad


HARD_EDGE = 3


def merge_order(c: dict, prs: dict, edges: dict[tuple[str, str], int]) -> tuple[list[list[str]], list[str]]:
    """Merge trains over destination PRs. Hard constraints: R1 first, then the other new PRs in id order, the owner of shared
    commits before the PRs that repeat them, and every cross-group import edge. PRs that import each other form one
    strongly connected train: they cannot land in any single-PR order and must share an integration branch."""
    pl = c["plan"]
    nodes = sorted({f"#{h['pr']}" for h in pl["hosts"].values() if h["pr"]} | {f"#{n}" for n in pl["feature_hosts"].values()} | {f"#{x['pr']}" for x in pl.get("extra_prs", [])} | {n["id"] for n in pl["new"]}, key=lambda x: (x[0] == "#", int(re.sub(r"\D", "", x))))
    new_ids = [n["id"] for n in pl["new"]]
    before: dict[str, set] = {n: set() for n in nodes}
    for i, n in enumerate(new_ids):
        before[n] |= set(new_ids[:i])
    for n in nodes:
        if n not in new_ids:
            before[n] |= set(new_ids)
    shared = [str(n) for n in c["parity_prs"] if prs[str(n)]["commits_shared_with_other_prs"]]
    if shared:
        owner = f"#{min(shared, key=int)}"
        for n in shared:
            if f"#{n}" != owner and f"#{n}" in before:
                before[f"#{n}"].add(owner)
    why = []
    draft_pr = {f"#{d}": k for k, d in c["scopes"]["draft_of"].items() if d}
    for node, pr_name in draft_pr.items():  # the audit's own "requires merged groups" table
        for req in c["scopes"].get("requires", {}).get(pr_name, []):
            dep = c["scopes"]["draft_of"].get(req)
            if node in before and dep and f"#{dep}" in before and f"#{dep}" != node:
                before[node].add(f"#{dep}")
    for (a, b), cnt in sorted(edges.items(), key=lambda kv: -kv[1]):
        x, y = (pr_nodes_of(c, a) or [None])[0], (pr_nodes_of(c, b) or [None])[0]
        if cnt >= HARD_EDGE and x and y and x != y and x in before and y in before and y not in before[x]:  # 1-2 file edges are soft: move the symbol instead
            before[x].add(y)
            why.append(f"{x} needs {y} ({short(a)} imports {short(b)}, {cnt} files)")
    # strongly connected components (Kosaraju) so mutual imports become one train instead of an unsolvable order
    fwd = {n: sorted(before[n]) for n in nodes}
    seen, stack = set(), []

    def dfs1(n):
        seen.add(n)
        for m in fwd[n]:
            if m not in seen:
                dfs1(m)
        stack.append(n)

    for n in nodes:
        if n not in seen:
            dfs1(n)
    rev: dict[str, list] = {n: [] for n in nodes}
    for n in nodes:
        for m in fwd[n]:
            rev[m].append(n)
    comp: dict[str, int] = {}
    for n in reversed(stack):
        if n not in comp:
            todo = [n]
            comp[n] = n_c = len(set(comp.values()))
            while todo:
                for m in rev[todo.pop()]:
                    if m not in comp:
                        comp[m] = n_c
                        todo.append(m)
    trains = collections.defaultdict(list)
    for n in nodes:
        trains[comp[n]].append(n)
    deps = {k: {comp[m] for n in v for m in before[n]} - {k} for k, v in trains.items()}
    order, done = [], set()
    while len(done) < len(trains):
        ready = sorted((k for k in trains if k not in done and deps[k] <= done), key=lambda k: nodes.index(trains[k][0]))
        order.append(sorted(trains[ready[0]], key=nodes.index))
        done.add(ready[0])
    return order, why


def pr_nodes_of(c: dict, wg: str) -> list[str]:
    n = pr_nodes(c, wg)
    return n[:1]


def host_owner_mismatches(c: dict, cps: list[dict]) -> list[str]:
    """A group's host draft should own at least one of the audit checkpoints tracked by that group."""
    wg_of = {f["id"]: f["wg"] for f in c["features"]}
    owners = collections.defaultdict(collections.Counter)
    for x in cps:
        owners[wg_of.get(x["tracker"], x["tracker"])][x["owner_draft"]] += 1
    out = []
    for wg, h in c["plan"]["hosts"].items():
        if h["pr"] and owners.get(wg) and str(h["pr"]) not in owners[wg]:
            out.append(f"{wg}: host #{h['pr']} owns none of its checkpoints (owners: {dict(owners[wg])})")
    return out


def render(c: dict, out_dir: Path) -> None:
    import upstream_sync as u

    PENDING = u.PENDING
    files, commits = load("files.csv"), load("commits.csv")
    feats, prs, refs, sig, scopes = load("features.json"), load("prs.json"), load("refs.json"), load("signals.json"), load("scopes.json")
    led = u.load_ledger()
    wgs = [g["id"] for g in c["groups"]]
    meta, pl = c["wg_meta"], c["plan"]
    pr_nums = [str(n) for n in c["parity_prs"]]
    by_wg = collections.defaultdict(collections.Counter)
    delta = collections.Counter()
    for r in files:
        by_wg[r["group"]][r["class"]] += 1
        if r["class"] in PENDING and "binary" not in r["flags"]:
            delta[r["group"]] += int(r["delta"] or 0)
    pend_n = lambda g: sum(by_wg[g][x] for x in PENDING)
    problems = validate_plan(c)
    docs = DOCS

    # ---------------------------------------------------------------- tracker
    t = [f"# Parity tracker: QuantumMPV vs mpvRx {c['target']}\n\n",
         "Generated by `python3 tools/upstream_sync.py report`. Do not edit by hand; change `tools/upstream_sync_config.json` or the decision ledger and rerun.\n\n",
         table(["Ref", "Value"], [["Upstream", f"{c['upstream']} `{c['target']}` ({refs['target_sha']})"], ["QuantumMPV master" if refs.get("master_ref") == "master" else "QuantumMPV audited branch", f"`{refs['master']}`" if refs.get("master_ref") == "master" else f"`{refs.get('master_ref')}` at `{refs['master']}` (the commit before the docs commit; origin/master was `{(refs['origin_master'] or 'unknown')[:9]}`)"],
                                  ["Real common ancestor", f"`{refs['merge_base']}` ({refs['merge_base_date']}, upstream tag `{refs['merge_base_tag']}`)"],
                                  ["Commits since ancestor", f"QuantumMPV {refs['master_commits_since_base']}, upstream {refs['upstream_commits_since_base']}"],
                                  ["Upstream tags that are ancestors of master", ", ".join(refs["upstream_tags_reachable_from_master"]) or "none"],
                                  ["Room schema version", f"master {prs['master_room_version']}, upstream {prs['upstream_room_version']}"],
                                  ["mpvlib", f"master `{sig['native']['master']}`, upstream `{sig['native']['upstream_mpvlib']}`"],
                                  ["Decision ledger", f"{sum(e['status'] == 'approved' for e in led)} approved, {sum(e['status'] == 'proposed' for e in led)} proposed"]])]
    st = collections.defaultdict(collections.Counter)
    for x in commits:
        st[x["release"]][x["status"]] += 1
    rel_feats = collections.defaultdict(collections.Counter)
    for f in feats:
        rel_feats[f["release"]][f["state"]] += 1
    first = collections.Counter(r["releases"].split(",")[0] for r in files if r["class"] in PENDING)
    rows = []
    for rel in c["releases"]:
        s_, ff = st[rel], rel_feats[rel]
        rows.append([rel, sum(s_.values()), s_["in-master"], s_["decided-excluded"], s_["obsolete-reverted"] + s_["obsolete-superseded"],
                     s_["conflict"] + s_["modified-later"] + s_["clean-apply"], first[rel], ", ".join(f"{k} {v}" for k, v in sorted(ff.items())) or "-"])
    t += ["\n## Release coverage (non-merge upstream commits)\n\n",
          "`in-master` = reverse patch applies, hash or subject cited, prior review says ported, or every touched file already matches v3.4.0. "
          "`Unmatched commits` are not provably in master; many are rewritten later inside upstream, and QuantumMPV's earlier hand ports edit the same lines differently, so that column overstates the work. "
          "`Pending files first touched here` is the work measure: files still pending (decisions included) whose oldest upstream change since the ancestor landed in that release.\n\n",
          table(["Release", "Commits", "In master", "Decided excluded", "Obsolete", "Unmatched commits", "Pending files first touched here", "Features (state)"], rows)]
    rows = []
    for wg in wgs:
        k = by_wg[wg]
        fs = [f for f in feats if f["wg"] == wg]
        rows.append([wg, destination(c, wg), pend_n(wg), k["clean-patch"] + k["clean-needs-other-group"], k["new-file-copy"] + k["new-file-needs-other-group"], k["adapt-small"], k["adapt-large"],
                     k["architectural"] + k["needs-other-group"], k["decision"], k["decided-keep"] + k["decided-exclude"] + k["done"] + k["excluded"], delta[wg],
                     f"{sum(f['state'] in ('implemented', 'equivalent', 'superseded') for f in fs)}/{len(fs)}"])
    t += ["\n## Work groups (files, final-state comparison against upstream)\n\n",
          "Classes: " + "; ".join(f"`{k}` {v}" for k, v in CLASS_HELP.items()) + ". `Pending` includes unresolved `decision` files. `Lines` is added plus removed lines against package-normalized upstream (new files count their length).\n\n",
          table(["Group", "Destination", "Pending", "Clean", "New", "Adapt-S", "Adapt-L", "Arch.", "Decide", "Closed", "Lines", "Features closed"], rows)]
    rows = []
    for f in sorted(feats, key=lambda f: (f["release"], f["id"]), reverse=True):
        prst = ", ".join(f"{k} {v}" + (" (own design)" if k in f["pr_own"] else "") for k, v in f["states"].items() if k.startswith("#") and k in f["pr_cover"]) or "-"
        gate = f.get("gate") and not f["disposition"]
        rows.append([f"`{f['id']}`", f["release"], short(f["wg"]), f["title"], f["state"] + (" (not corroborated)" if f["state"] == "needs-review" and not f["corroborated"] else ""), prst,
                     (f["disposition"] or "-") + (" **gate: decision needed**" if gate else ""), " ".join(f"`{e}`" for e in f["evidence_commits"][:3]) or "-"])
    t += ["\n## Feature tracker\n\n",
          "States: `implemented` (every probe found), `partial` (some found), `equivalent` (probes absent, alternative implementation and its tests found), `superseded` (approved ledger state), "
          "`needs-review` (identifiers absent but nothing corroborates absence, or an alternative exists without tests), `missing` (absent and corroborated by unmatched upstream commits or pending files). "
          "An identifier miss alone never produces `missing`. Alternate probes run on master and on every draft PR head; a PR is listed when its state is better than master's.\n\n",
          table(["Feature", "Release", "Group", "Title", "Master", "Draft PRs", "Decision", "Upstream commits"], rows)]
    (docs / "PARITY_TRACKER.md").write_text("".join(t))

    # ---------------------------------------------------------------- plan
    pend_decisions = [r for r in files if r["class"] == "decision"]
    edges: dict[tuple[str, str], int] = collections.Counter()
    for r in files:
        if r["class"] in PENDING and r["deps"]:
            for d in r["deps"].split(";"):
                if d and d != r["group"] and d in wgs:
                    edges[(r["group"], d)] += 1
    order, order_why = merge_order(c, prs, edges)
    breakers = []  # single hard edges whose removal shrinks the largest mutual-import train
    big = max(len(t) for t in order)
    if big > 1:
        for e in sorted(e for e, n in edges.items() if n >= HARD_EDGE):
            t2, _ = merge_order(c, prs, {k: v for k, v in edges.items() if k != e})
            if max(len(t) for t in t2) < big:
                breakers.append(f"{short(e[0])} importing {short(e[1])} ({edges[e]} files) leaves a longest train of {max(len(t) for t in t2)}")
    totals = collections.Counter(r["class"] for r in files)
    p = [f"# Remaining implementation plan to mpvRx {c['target']}\n\n",
         "Generated from `data/` by `tools/upstream_sync.py report`. Plan only: nothing here changes a draft PR, and adding work to a draft happens only after you approve it.\n\n",
         "## Reading the numbers\n\n",
         f"- Git's merge base `{refs['merge_base']}` is the right ancestor: no upstream release after `{refs['merge_base_tag']}` is an ancestor of master, because every later sync was a selective port (docs/UPSTREAM_SYNC.md). "
         "A merge would still conflict almost everywhere, so the tool compares final states: upstream paths and the `app.gyrolet.mpvrx` package map onto `com.quantummpv.app`, then each file is 3-way merged (base v2.2.2, ours master, theirs v3.4.0) with `git merge-file`.\n",
         "- Reverted pairs and commits whose files no longer exist in v3.4.0 are obsolete and never planned. A commit rewritten later in upstream is `modified-later`; the plan ports the final file, not the commit.\n",
         "- Nothing is compiled. `clean` means no textual conflict and no unresolved import or `R.*` reference. Bundle manifests record textual applicability (`git apply --check`) separately from build compatibility, which is always `not-verified` here.\n\n",
         "## Totals\n\n", table(["Class", "Files"], [[f"{k} ({CLASS_HELP.get(k, '')})" if k in CLASS_HELP else k, totals[k]] for k in list(CLASS_HELP) + ["done", "excluded", "qmpv-only", "qmpv-removed"] if totals[k]])]
    new_ids = [n["id"] for n in pl["new"]]
    p += ["\n## Consolidated sequence\n\n",
          f"The first plan proposed 10 new PRs. This one puts work into the {len({h['pr'] for h in pl['hosts'].values() if h['pr']})} existing drafts that already own the same subject, "
          f"adds {len(new_ids)} new PRs ({', '.join(new_ids)}) and holds {len(pl['gated'])} behind decisions. "
          f"Plan validation: {'passes (no PR combines two high-risk categories; every group has a destination; every host is a parity PR)' if not problems else 'FAILS: ' + '; '.join(problems)}.\n\n"]
    rows = []
    for wg in wgs:
        h = pl["hosts"].get(wg, {})
        ov = prs[str(h["pr"])]["groups"].get(wg, 0) if h.get("pr") else 0
        rows.append([wg, destination(c, wg), pl["risk"].get(wg, "-"), pend_n(wg), delta[wg], ov if h.get("pr") else "-", h.get("why", "-")])
    p.append(table(["Group", "Destination", "High-risk category", "Pending files", "Lines", "Host files touched", "Why"], rows))
    wg_of = {f["id"]: f["wg"] for f in c["features"]}
    own = collections.defaultdict(collections.Counter)
    for x in load("checkpoints.csv"):
        own[wg_of.get(x["tracker"], x["tracker"])]["#" + x["owner_draft"] if x["owner_draft"] else "PR-11"] += 1
    p.append("\n" + table(["Group", "Audit checkpoint owners", "Host"], [[g, ", ".join(f"{k} {v}" for k, v in own[g].most_common()), destination(c, g)] for g in wgs if own.get(g)])
             + "\nHost cross-check against the audit ledger: " + ("every host owns at least one checkpoint of its group." if not host_owner_mismatches(c, load("checkpoints.csv")) else "; ".join(host_owner_mismatches(c, load("checkpoints.csv")))) + "\n")
    p.append("\n`Host files touched` is how many pending files of the group the host draft already changes; 0 means the host is chosen by subject (its commits are QuantumMPV-original policy code), not by file overlap. Feature-level overrides: "
             + ", ".join(f"`{k}` to #{v}" for k, v in sorted(pl["feature_hosts"].items())) + ".\n")
    p.append("\n### New PRs\n\n" + "".join(f"- **{n['id']}** ({', '.join(short(g) for g in n['groups'])}, {sum(pend_n(g) for g in n['groups'])} pending files): {n['why']}\n" for n in pl["new"]))
    if pl.get("extra_prs"):
        p.append("\n### Drafts outside the group plan\n\n" + "".join(f"- **#{x['pr']}**: {x['why']}\n" for x in pl["extra_prs"]))
    p.append("\n### Gated (no PR until decided)\n\n" + "".join(f"- **{n['id']}** ({', '.join(short(g) for g in n['groups'])}): needs {n['needs']}. Features: " + ", ".join(f"`{f['id']}`" for f in feats if f["wg"] in n["groups"] and f.get("gate")) + "\n" for n in pl["gated"]))
    p.append("\n### Merge order\n\n" + "".join(f"{i}. " + (", ".join(t) if len(t) == 1 else "**one integration train**: " + ", ".join(t) + " (they import each other, so no single-PR order compiles; land them on one integration branch or first move the shared symbols into the earliest PR)") + "\n" for i, t in enumerate(order, 1))
             + "\nConstraints: new PRs first, in id order (every draft carries a v1.1.9 repin that conflicts with R1; strings and shared utilities are imported by most features); the owner of the shared commits before the PRs that repeat them; plus the audit's own prerequisite table and "
             f"{len(order_why)} hard import edges (3+ files; 1-2 file edges are soft and are fixed by moving the symbol), for example: " + "; ".join(order_why[:6]) + ".\n" + ("\nCycle breakers (move the imported symbols, then the train shrinks): " + "; ".join(breakers) + ".\n" if breakers else ""))
    # existing PRs
    p += ["\n## Existing draft PRs\n\n",
          table(["PR", "State", "Commits", "Unique", "Shared", "Files", "Room v", "Migrations", "Subset of", "Closer", "Farther", "Own-design files"],
                [[f"#{n}", prs[n].get("mergeable_state", "-"), prs[n]["commits"], prs[n]["unique_commits"], prs[n]["commits_shared_with_other_prs"], prs[n]["touched"], prs[n]["room_version"],
                  ", ".join(prs[n]["migrations"]) or "-", ", ".join("#" + str(x) for x in prs[n]["file_subset_of"]) or "-", prs[n]["closer"], prs[n]["farther"], prs[n]["no-upstream-counterpart"]] for n in pr_nums]),
          "\nThese drafts are QuantumMPV-original designs, not ports; `closes` is 0 for every PR. `Farther` is expected when a PR adds QuantumMPV-only logic to a file upstream also changed. "
          "Files master changed after a PR forked are `stale-base` and not compared.\n\n### Redundancy and duplicates\n\n"]
    # A PR used as --master-ref has neither commits nor changed files past it; neither is redundancy.
    red = [n for n in pr_nums if prs[n]["unique_commits"] == 0 and (prs[n]["commits"] or prs[n]["touched_files"])]
    sub = [(n, prs[n]["file_subset_of"]) for n in pr_nums if prs[n]["touched_files"] and prs[n]["file_subset_of"]]
    shared = [n for n in pr_nums if prs[n]["commits_shared_with_other_prs"]]
    p.append(f"- PRs with no commit of their own: {', '.join('#' + n for n in red) or 'none'}. PRs whose files are all inside another PR's files: " + ("; ".join(f"#{n} in " + ", ".join("#" + str(x) for x in v) for n, v in sub) or "none") + ".\n")
    if shared:
        p.append(f"- {len(prs['shared_commit_subjects'])} commits are identical (same patch-id) in {', '.join('#' + n for n in shared)}: " + "; ".join(f"\"{x[:58]}\"" for x in prs["shared_commit_subjects"])
                 + f". Merging the owner (#{min(shared, key=int)}) first lets the others drop them on rebase; never cherry-pick them twice. None of the PRs is redundant, but #{', #'.join(n for n in shared if n != min(shared, key=int))} each carry {len(prs['shared_commit_subjects'])} commits that exist only to stack on #{min(shared, key=int)}.\n")
    other = [x for x in prs.get("other_open", []) if x["head"].startswith("dependabot/gradle")]
    if other:
        p.append("- Open Dependabot Gradle PRs own routine bumps, so R1 must not duplicate them: " + "; ".join(f"#{x['number']} {x['title'][:60]}" for x in other) + ".\n")
    p.append("\n### Migration ordering\n\n")
    clash = [n for n in pr_nums if prs[n]["migrations"]]
    base = prs["master_room_version"]
    p.append(f"Master is at Room schema {base} (`MIGRATION_27_28`, `28.json`, from #263). " + (
        "".join(f"#{n} declares {', '.join(prs[n]['migrations'])} and schema {prs[n]['room_version']}"
                + (f", which collides with master: renumber to {base + 1 + i}.\n" if prs[n]["room_version"] <= base else f"; no collision.\n") for i, n in enumerate(clash)) or "No draft declares a migration.\n")
              + f" All snapshot and watch-statistics tables go into #271's migration, so one PR owns every schema change until schema {base + len(clash)}. Upstream's number ({prs['upstream_room_version']}) is not a target. "
              "Restore and backup PRs (#275) must read schema numbers from the Room version at runtime, not hard-code one.\n")
    p.append("\n### Cross-group dependencies\n\n")
    p.append(table(["Group needs", "Group providing", "Files"], [[short(a), short(b), n] for (a, b), n in sorted(edges.items(), key=lambda kv: -kv[1])[:14]]))
    # decisions
    byg = collections.Counter(r["group"] for r in pend_decisions)
    p += ["\n## Decisions\n\n",
          f"{len(pend_decisions)} files have no approved ledger decision and count as pending. `data/decision_proposals.csv` lists a proposal for each (`keep` when the file is still referenced in master or QuantumMPV edited it; `port` = accept the upstream deletion when nothing references it). "
          "Proposals are evidence, not approvals; record yours with `python3 tools/upstream_sync.py decide --match <regex> --decision keep|port|exclude|adapt --status approved --by NAME --reason ... --source ...`.\n\n",
          table(["Group", "Unresolved decision files"], [[g, n] for g, n in sorted(byg.items())]),
          "\nLedger:\n\n", table(["Id", "Match", "Decision", "Status", "Source"], [[e["id"], "`" + (e["match"].get("path") or "feature:" + e["match"]["feature"]) + "`", e["decision"], e["status"], e["source"]] for e in led])]
    deps = sig["dependencies"]
    cnt = collections.Counter(d["state"] for d in deps)
    absent = sorted(d["key"].split(":", 1)[1] for d in deps if d["state"] == "missing" and d["upstream"])
    p += ["\n## Dependencies, native libraries, migrations\n\n",
          f"- Version-catalog entries that changed upstream since the ancestor: {len(deps)} ({cnt['missing']} absent from master, {cnt['differs']} different, {cnt['same-as-upstream']} already equal). Details: `data/signals.json`.\n",
          f"- Absent from master ({len(absent)}): " + ", ".join(f"`{x}`" for x in absent[:40]) + (" ..." if len(absent) > 40 else "") + ". Take only what a ported feature imports.\n",
          f"- Native: master `{sig['native']['master']}`, upstream `{sig['native']['upstream_mpvlib']}`. Update `native-artifacts.json` (sha256, source, mpv/ffmpeg revisions) and run `tools/verify_native_artifacts.py --download`; QuantumMPV does not resolve mpvlib through Gradle.\n",
          f"- Room tables upstream has and master lacks: {', '.join(sorted(set(sig['room']['upstream'].get('tables', [])) - set(sig['room']['master'].get('tables', [])))) or 'none'}.\n"]
    mf = {k: v["missing_in_master"] for k, v in sig["manifest"].items() if v["missing_in_master"]}
    p.append("- Manifest items added upstream and absent in master: " + ("; ".join(f"{k}: {', '.join(v[:6])}" for k, v in mf.items()) or "none") + ". Each is security-reviewed before it is copied.\n")
    open_ = [x for x in commits if x["status"] in ("conflict", "modified-later", "clean-apply")]
    p += ["\n## Cross-cutting upstream changes with no match in master\n\n", "Flags are heuristics from subjects and paths (`commits.csv`); they only prioritise review.\n"]
    for flag, label in (("security", "Security-relevant"), ("migration", "Database or schema"), ("native", "Native library or cpp")):
        sel = [x for x in open_ if flag in x["flags"].split(";")]
        p.append(f"\n**{label}** ({len(sel)} commits)\n\n" + table(["Commit", "Release", "Subject"], [[f"`{x['hash']}`", x["release"], x["subject"][:96]] for x in sel[:12]]))
        if len(sel) > 12:
            p.append(f"\n...and {len(sel) - 12} more in `data/commits.csv`.\n")
    p += ["\n## Preserved on purpose\n\n",
          "- Branding, application id, launcher icon and `QuantumMPV-` APK naming (exclusions `launcher-identity`, `upstream-ci-release`). `protected` paths (manifest, `app/build.gradle.kts`, updater, Jellyfin client, network security config, workflows, README, CHANGELOG, `native-artifacts.*`) are never put in a patch bundle.\n",
          "- Security work: #263 (merged), #264 and the S01-S16 findings. A port touching `UpdateManager`, `JellyfinClient`, `MediaServerPreferences` or the network security config needs a human diff review.\n",
          "- QuantumMPV-only features are `qmpv-only` and never overwritten; the merge keeps master's side wherever both changed the same lines.\n"]
    (docs / "REMAINING_PLAN.md").write_text("".join(p))

    # ---------------------------------------------------------------- WG-14 assessment
    wg14 = "WG-14-security-updates"
    fs14 = {r["path"]: r for r in files if r["group"] == wg14}
    kinds264 = {x["path"]: x["kind"] for x in prs["264"]["files"]}
    a = [f"# WG-14 assessment: Secure Folder, update flow and crash reporting\n\n",
         f"Compares master, draft #264 (PR-02, head `{prs['264'].get('head', '?')}`) and mpvRx {c['target']}. Generated; verdict text comes from `wg14` in the config and states its basis. "
         "`read` means a source read or function-level comparison; `identifier probe` means a regex over both trees; `file list` means only file names were compared.\n\n",
         "## Features\n\n"]
    f14 = [f for f in feats if f["wg"] == wg14]
    a.append(table(["Feature", "Upstream", "Master", "#264", "Own design in #264", "Disposition"],
                   [[f"`{f['id']}`", f"`{f['release']}`", f["state"] + (" (ledger)" if f["state"] != f["states"]["master"] else ""), f["states"].get("#264", "-"), "yes" if "#264" in f["pr_own"] else "-", f["disposition"] or "none"] for f in f14]))
    a.append("\n## Files\n\n")
    rows = []
    for path in sorted(fs14):
        r = fs14[path]
        if r["class"] in ("done", "qmpv-only", "excluded"):
            continue
        v = next((x for x in c["wg14"] if re.search(x["paths"], path)), None)
        rows.append([f"`{path.split('/com/quantummpv/app/')[-1]}`", r["class"], r["conflicts"], r["delta"], r["releases"].split(",")[0], kinds264.get(path, "-"), v["verdict"] if v else "UNASSESSED", v["basis"] if v else "-"])
    a.append(table(["File", "Class", "Hunks", "Lines", "First release", "#264 change", "Verdict", "Basis"], rows))
    a.append("\n## Verdict notes\n\n" + "".join(f"- `{x['paths']}`: {x['note']}\n" for x in c["wg14"]))
    unass = [x for x in rows if x[6] == "UNASSESSED"]
    a.append(f"\nUnassessed files: {len(unass)}.\n")
    cm = [x for x in commits if "WG-14" in x["groups"]]
    a.append("\n## Upstream commits touching this group\n\n" + table(["Status", "Commits"], [[k, v] for k, v in sorted(collections.Counter(x["status"] for x in cm).items())])
             + "\nOf the unmatched ones, the ones that matter are named in the verdict notes; the rest are UI churn (FAB placement, thumbnails, Liquid Glass) already decided or rewritten.\n")
    (docs / "WG14_ASSESSMENT.md").write_text("".join(a))

    # ---------------------------------------------------------------- scopes
    cps = load("checkpoints.csv")
    st_c = collections.Counter(x["status"] for x in cps)
    by_pr = collections.defaultdict(collections.Counter)
    by_sc = collections.defaultdict(list)
    for x in cps:
        by_pr[x["pr"]][x["status"]] += 1
        by_sc[x["scope_id"]].append(x)
    STATUS_HELP = {"merged-recheck": "owning PR (#263) merged and the scope is named on master; recheck against its acceptance gate and the two confirmed defects",
                   "merged-unnamed": "owning PR merged but no commit names the scope", "feature-on-master": "the tracker feature exists on master (probes, or alternative plus tests); checkpoint-level behavior is not verified",
                   "feature-in-draft": "the tracker feature is in a better state on the owning draft head than on master; checkpoint-level behavior is not verified", "draft-named": "a commit or PR body of the owning draft names the scope; unverified",
                   "draft-touches": "the owning draft changes files of the tracker's work group; nothing names the checkpoint", "open": "no evidence on master or the owning draft",
                   "no-draft": "the plan's owning PR does not exist yet (PR-11)", "gated": "needs an approved ledger decision or security review first",
                   "decided": "approved ledger keep/exclude", "decided-conditional": "approved decision with a condition (see evidence)", "superseded-target": "the v3.4.0 target replaces what the plan specifies"}
    ok_gate, gate_msg = u.scope_gate(c)
    drafts = c["scopes"]["draft_of"]
    sc = [f"# Original audit scopes and checkpoints\n\nSource: {c['scopes']['source']}. Ledger `{c['scopes']['ledger']}` is extracted from it. Gate: **{'PASS' if ok_gate else 'FAIL'}**, {gate_msg}. "
          "The gate compares the ledger with the plan's own structure (each scope with its PR and checkpoint count, 62 scopes and 163 checkpoints in total) and rejects missing, duplicate and fabricated ids, wrong PR, wrong scope prefix, unknown trackers and empty fields. "
          "Every checkpoint maps to a feature, work group or ledger id in the tracker.\n\n",
          "Statuses are evidence classes, not completion. The tool marks no checkpoint done; the acceptance gates in ACCEPTANCE.md and the device checks decide that.\n\n",
          table(["Status", "Checkpoints", "Meaning"], [[k, v, STATUS_HELP.get(k, "")] for k, v in sorted(st_c.items(), key=lambda kv: -kv[1])]),
          "\n## By owning PR\n\n", table(["Plan PR", "Draft", "Checkpoints", "Statuses"], [[k, f"#{drafts[k]}" if drafts[k] else "none", sum(v.values()), ", ".join(f"{a} {b}" for a, b in sorted(v.items()))] for k, v in sorted(by_pr.items())]),
          "\n## By scope\n\n", table(["Scope", "PR", "Checkpoints", "Trackers", "Statuses"], [[k, v[0]["pr"], len(v), ", ".join(sorted({x["tracker"] for x in v}))[:100], ", ".join(f"{a} {b}" for a, b in sorted(collections.Counter(x["status"] for x in v).items()))] for k, v in sorted(by_sc.items())]),
          "\nPer-checkpoint evidence: `data/checkpoints.csv`. Scope ids named in commit subjects or PR bodies: " + ", ".join(sorted(scopes["referenced"])) + ". "
          f"Draft PRs carry {sum(scopes['pr_checkpoint_commits'].values())} commits titled `PR-NN:`.\n"]
    (docs / "SCOPES.md").write_text("".join(sc))

    # ---------------------------------------------------------------- acceptance
    ac = ["# Acceptance tests per work group\n\n",
          "Generated. `python3 tools/upstream_sync.py accept [--group WG-xx|14]` runs the auto checks and prints the rest; unknown groups exit 2. "
          "A group is done when every auto check passes and the manual checks are signed off in the PR description. The gates fail while any file is pending, so they are expected to fail today.\n"]
    for wg in wgs:
        m = meta[wg]
        fs = [f for f in feats if f["wg"] == wg]
        ac.append(f"\n## {wg} ({destination(c, wg)})\n\nAuto:\n\n")
        ac.append(f"1. Parity gate: no file of this group is in a pending class ({', '.join(PENDING)}) when `files --target HEAD` runs.\n")
        ac.append("2. Decision gate: every `decision` file has an approved keep/exclude ledger entry; every gated feature has an approved ledger entry.\n")
        for i, f in enumerate(fs, 3):
            probe = " AND ".join(f"`{pr[0]}`" + (f" in `{pr[1]}`" if len(pr) > 1 and pr[1] else "") for pr in f["probes"])
            alt = (" OR alternative " + " AND ".join(f"`{pr[0]}`" for pr in f["alt"]) + (" with test " + " AND ".join(f"`{pr[0]}`" for pr in f["tests"]) if f.get("tests") else "")) if f.get("alt") else ""
            ac.append(f"{i}. Feature `{f['id']}`: {probe}{alt}; or an approved ledger decision.\n")
        if wg == wg14:
            ac.append(f"{len(fs) + 3}. Scope gate: CHECKPOINTS.csv holds exactly the plan's 62 scopes and 163 checkpoints, each with the right PR, no duplicate or fabricated ids and a valid tracker.\n")
        ac.append("\nCommands (CI):\n\n" + "".join(f"- `{u_}`\n" for u_ in m["accept"]["unit"]))
        ac.append("\nManual (device):\n\n" + "".join(f"- [ ] {x}\n" for x in m["accept"]["manual"]))
    (docs / "ACCEPTANCE.md").write_text("".join(ac))
    print("wrote PARITY_TRACKER.md, REMAINING_PLAN.md, WG14_ASSESSMENT.md, SCOPES.md, ACCEPTANCE.md")


def run_acceptance(c: dict, only: str | None) -> int:
    import upstream_sync as u

    ids = [g["id"] for g in c["groups"]]
    if only and only not in ids:
        print(f"error: unknown group {only!r}", file=sys.stderr)
        return 2
    PENDING = u.PENDING
    rows, _ = u.analyze(c, "HEAD")
    commits, files = load("commits.csv"), load("files.csv")
    led = u.load_ledger()
    failed = checked = 0
    for wg in ids:
        if only and wg != only:
            continue
        m = c["wg_meta"][wg]
        pend = [r for r in rows if r["group"] == wg and r["class"] in PENDING]
        decs = [r for r in pend if r["class"] == "decision"]
        print(f"[{'PASS' if not pend else 'FAIL'}] {wg} parity gate: {len(pend) - len(decs)} pending files, {len(decs)} unresolved decisions")
        checked += 1
        failed += bool(pend)
        for f in (f for f in c["features"] if f["wg"] == wg):
            d = u.ledger_hit(led, feature=f["id"])
            approved = bool(d and d["status"] == "approved")
            ev = {"hits": sum(u.probe_hit("HEAD", p) for p in f["probes"]), "alt": bool(f.get("alt")) and all(u.probe_hit("HEAD", p) for p in f["alt"]),
                  "tests": bool(f.get("tests")) and all(u.probe_hit("HEAD", p, True) for p in f["tests"])}
            state = u.feature_state(f, ev, u.corroborated(f, commits, files))
            ok = state in ("implemented", "equivalent") or (approved and (d["decision"] in u.RESOLVING or d.get("state")))
            gate_fail = bool(f.get("gate")) and not approved
            print(f"[{'PASS' if ok and not gate_fail else 'FAIL'}] {wg} feature {f['id']}: {state}" + (" (decision required)" if gate_fail else ""))
            failed += not (ok and not gate_fail)
        if wg == "WG-14-security-updates":
            ok, msg = u.scope_gate(c)
            print(f"[{'PASS' if ok else 'FAIL'}] {wg} scope gate: {msg}")
            failed += not ok
        for cmd in m["accept"]["unit"]:
            if cmd.startswith("python3 tools/") and "upstream_sync" not in cmd and "--download" not in cmd:  # network checks run in CI
                r = subprocess.run(cmd.split(), cwd=ROOT, capture_output=True)
                print(f"[{'PASS' if r.returncode == 0 else 'FAIL'}] {wg} {cmd}")
                failed += r.returncode != 0
            else:
                print(f"[CI  ] {wg} {cmd}")
        for x in m["accept"]["manual"]:
            print(f"[DEVICE] {wg} {x}")
    if not checked:
        print("error: no group was checked", file=sys.stderr)
        return 2
    return 1 if failed else 0

# Upstream sync tooling (mpvRx v3.4.0)

Deterministic audit of QuantumMPV against [Riteshp2001/mpvRx](https://github.com/Riteshp2001/mpvRx). It reads git objects and writes reports. It never edits application code, branches or pull requests. Policy stays in [../UPSTREAM_SYNC.md](../UPSTREAM_SYNC.md); this folder is the measurement.

| File | What it is |
|---|---|
| [PARITY_TRACKER.md](PARITY_TRACKER.md) | Release coverage, per-group file counts, feature-level tracker |
| [REMAINING_PLAN.md](REMAINING_PLAN.md) | Consolidated PR sequence, reuse of existing drafts, signals (deps, native, Room, manifest) |
| [ACCEPTANCE.md](ACCEPTANCE.md) | Auto, CI and device checks for every work group |
| `data/` | `files.csv`, `commits.csv`, `features.json`, `prs.json`, `signals.json`, `refs.json` (inputs to the three documents) |

The three documents are generated. Edit `tools/upstream_sync_config.json` (groups, exclusions, protected paths, features, acceptance) and rerun.

## Run it

```sh
python3 tools/upstream_sync.py setup      # once: `upstream` remote, tags into refs/upstream-tags/*, PR heads into refs/pr/*
python3 tools/upstream_sync.py all        # about 2 minutes; same inputs give byte-identical output
python3 tools/upstream_sync.py list --group WG-06-library-thumbnails   # hand-porting worklist for one group
python3 tools/upstream_sync.py files --target refs/pr/270              # score any ref against upstream
python3 tools/upstream_sync.py accept --group WG-01-native-mpvlib      # auto checks; exits 1 until the group is done
python3 tools/test_upstream_sync.py       # offline checks of the tool itself
```

Upstream tags are fetched into `refs/upstream-tags/` on purpose. Both repositories have `v1.0.0` and `v2.0.0`, and a plain `git fetch --tags` would mix the two histories in QuantumMPV's tag namespace.

Patch bundles (`.sync-cache/patches/<group>.patch`, ignored by git) hold only `clean` and `new-file` results outside protected paths. Each applies to master with `git apply --check`.

## What each stage does

| Stage | Method | Output |
|---|---|---|
| `refs` | `git merge-base`, tag ancestry, per-release commit counts | `refs.json` |
| `files` | Maps `app.gyrolet.mpvrx` to `com.quantummpv.app` in paths and content, classifies each file with the 3-way vocabulary of `upstream_sync_compare.py`, runs `git merge-file` (base v2.2.2, ours master, theirs v3.4.0). Strings files use a key-level merge. Clean results are checked for imports and `R.*` references that exist neither in master nor in the ported set | `files.csv` |
| `commits` | `git apply --check` of each upstream commit forward and in reverse against master and against v3.4.0 (index only, no checkout). Revert pairs, hash and subject citations, and the earlier hand-written inventories feed the status | `commits.csv` |
| `signals` | Version catalog, `native-artifacts.json`, Room schema JSON, manifest components, preference keys | `signals.json` |
| `features` | Regex probes at master, v3.4.0 and every parity PR head. A probe that fails at v3.4.0 is a tool error | `features.json` |
| `prs` | Per PR: files touched, distance to upstream before and after, patch-ids shared with other PRs, Room version | `prs.json` |

## Token budget

The model never reads a repository or a raw diff. Reports are a few hundred lines; the model opens `list --group <id>` output or one file's merge only for `adapt-*` and `architectural` files it must port. The expensive steps (about 1,350 commits and 3,000 files) run as scripts.

## Limits

- `clean` means no textual conflict and no unresolved symbol. Nothing is compiled; CI is the gate.
- Probes find upstream identifiers. A QuantumMPV-original implementation of the same feature scores `missing` unless the feature lists an `alt` probe (`own design` in the tracker).
- PR heads forked at `08fbbe36`, before #263. Files master changed after that are counted `stale-base`.
- Commit status `modified-later` means the commit's lines were rewritten upstream before v3.4.0. It does not mean the work was done; the file classes are the work measure.
- Classification thresholds (`adapt-small` at most 2 hunks and 60 lines, `adapt-large` at most 8 hunks and 400 lines) are heuristics in `portability()`.
- CI does not run `tools/test_upstream_sync.py` yet. Add it to `ci.yml` next to the other tool tests; workflow files were not touched here.

## Next upstream release

Change `target` and append the tag to `releases` in the config, add its features and probes, run `setup` and `all`.

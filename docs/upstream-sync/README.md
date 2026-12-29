# Upstream sync tooling (mpvRx v3.4.0)

> master is now based on mpvRx v3.4.0 (ported by copying its tree). The tracker and data below describe the tree before that port and have not been regenerated.

Deterministic audit of QuantumMPV against [Riteshp2001/mpvRx](https://github.com/Riteshp2001/mpvRx). It reads git objects and writes reports. It never edits application code, branches or pull requests. Policy stays in [../UPSTREAM_SYNC.md](../UPSTREAM_SYNC.md); this folder is the measurement.

| File | What it is |
|---|---|
| [PARITY_TRACKER.md](PARITY_TRACKER.md) | Release coverage, per-group file counts, feature tracker with six evidence-based states |
| [REMAINING_PLAN.md](REMAINING_PLAN.md) | Consolidated sequence (host drafts, new PRs, gated groups), merge trains, redundancy, migration order, signals |
| [ACCEPTANCE.md](ACCEPTANCE.md) | Auto, CI and device checks for every work group |
| [WG14_ASSESSMENT.md](WG14_ASSESSMENT.md) | Secure Folder, update flow and crash reporting against #264 and v3.4.0 |
| [SCOPES.md](SCOPES.md) | The original plan's 62 scopes and 163 checkpoints, each mapped to a tracker entry and reconciled with master, its draft PR and v3.4.0 |
| [scopes/CHECKPOINTS.csv](scopes/CHECKPOINTS.csv) | The extracted ledger: `scope_id,checkpoint_id,title,pr,tracker` |
| `data/` | `files.csv`, `commits.csv`, `features.json`, `prs.json`, `signals.json`, `scopes.json`, `checkpoints.csv`, `refs.json`, `meta.json`, `decision_proposals.csv` |

The documents are generated. Edit `tools/upstream_sync_config.json` or the ledger and rerun.

## Run it

```sh
python3 tools/upstream_sync.py setup      # once, then whenever PR heads or upstream change
python3 tools/upstream_sync.py all        # about 2 minutes; same inputs give byte-identical output
python3 tools/upstream_sync.py list --group 14
python3 tools/upstream_sync.py accept --group WG-01-native-mpvlib
python3 tools/test_upstream_sync.py       # offline tests; run in CI
```

Group ids accept the full id, a number (`14`), `wg14`, or a unique prefix of the id or slug. Unknown or ambiguous ids exit 2 and run nothing.

### `setup` never destroys anything

It keeps the existing `upstream` remote and its fetch configuration, refuses a remote whose URL is not `Riteshp2001/mpvRx`, writes upstream tags only to `refs/upstream-tags/*` (both repositories have `v1.0.0` and `v2.0.0`), and refuses to fetch when an upstream tag moved. It then checks that the pinned base is the tagged commit and an ancestor of both v3.4.0 and master, and refreshes the draft PR heads in `refs/pr/*`. It never moves a local branch. If origin's master differs from the audited master it exits 3 (`STALE`); `report` and `all` refuse to run on data built from another master.

### Patch bundles

`.sync-cache/patches/<master>-<upstream>/<group>.patch` with a `manifest.json`. Only `clean` and new text files outside protected paths are bundled. Each bundle is checked with `git apply --cached --check`; the manifest records `textual_apply` (pass or the error) and `build_compatibility: not-verified`. Applying cleanly says nothing about compiling; `build_risk` lists the groups whose files a bundle imports.

### Audit ledger gate

`accept --group 14` (and `scopes`) fail unless `CHECKPOINTS.csv` has exactly the plan's 62 scopes and 163 checkpoints: no missing, duplicate or extra ids, ids that match their scope, the PR the plan assigns to the scope, no empty field, and a tracker that is a feature, work group or ledger id. A one-row file fails with `1/163`.

### Decision ledger

`tools/upstream_sync_decisions.json` records keep, port, exclude or adapt decisions with reason, source, and (when approved) who and when. Only an approved `keep` or `exclude` closes a file. `port` and `adapt` leave it pending, and proposed entries never close anything. Files upstream deleted, or that QuantumMPV changed after upstream deleted them, are class `decision` and count as pending until a ledger entry exists. `data/decision_proposals.csv` has a proposal per file with the evidence (references in master); it is advice, not approval.

### Feature states

Probes are regexes over `app/` and `gradle/` (tests excluded), evaluated on upstream v3.4.0 (a probe that fails there is a tool error), master and every draft PR head. A probe may require callers (`min_files`). `alt` probes find a different implementation of the same behavior and `tests` probes find its tests. States:

- `implemented`: every probe found.
- `partial`: some found.
- `equivalent`: none found, but the alternative and its tests are.
- `superseded`: an approved ledger entry says so.
- `needs-review`: an alternative exists without tests, or nothing corroborates absence.
- `missing`: absent, and unmatched upstream commits or pending files corroborate it. An identifier miss alone never gives `missing`.

## Stages

| Stage | Method |
|---|---|
| `refs` | merge base, tag ancestry, per-release counts, master and PR head shas |
| `files` | package-normalized 3-way `git merge-file` (base v2.2.2); keyed strings merge; import and resource checks; ledger; bundles |
| `commits` | forward and reverse `git apply --check` against master and v3.4.0 using index-only trees; reverts, citations, prior reviews |
| `signals` | version catalog, native pin, Room schema, manifest, preference keys |
| `scopes` | strict validation of `CHECKPOINTS.csv` against the plan's structure (`scopes.expected` in the config: each scope's PR and checkpoint count), scope ids named in commits and PR bodies |
| `checkpoints` | reconciles each checkpoint with its tracker feature or group on master, the owning draft and v3.4.0 |
| `features` | probe states per ref |
| `prs` | distance to upstream, shared patch-ids, unique commits, Room version and migrations, other open PRs |

## Limits

- Nothing is compiled. CI is the gate for every bundle.
- Import edges between groups come from a regex over Kotlin declarations; 1-2 file edges are treated as soft.
- PR heads forked at `08fbbe36`, before #263. Files master changed after that are `stale-base`.
- Commit status `modified-later` does not mean the work was done; the file classes are the work measure.
- Checkpoint statuses are evidence classes. `feature-on-master` and `feature-in-draft` mean the tracker feature is there, not that the checkpoint's behavior was verified.
- Thresholds in `portability()` and `HARD_EDGE` are heuristics.

## Next upstream release

Change `target` and append the tag in the config, add features and probes, run `setup` and `all`.

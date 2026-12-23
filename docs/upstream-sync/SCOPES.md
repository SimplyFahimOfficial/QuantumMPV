# Original audit scopes and checkpoints

The audit pack behind #263-#276 has 62 scopes and 163 checkpoints (`CHECKPOINTS.csv`, named in each PR body). **The pack is not in the repository, in any PR body or in any comment.** Ledger rows found at `docs/upstream-sync/scopes/CHECKPOINTS.csv`: 0. Without it, only the scopes that commit subjects and PR bodies name can be accounted for: 20 of 62. At least 42 scopes are unaccounted for and cannot be named.

To close this gap, add the pack's CSV with the columns `scope_id,checkpoint_id,title,pr,tracker` (`tracker` = a feature id, work group or ledger id) and rerun `all`. Every row without a `tracker` value and without a referenced scope id is reported as unaccounted, and the scope gate in `accept` fails until none remain.

## Scopes named in commit subjects and PR bodies

| Scope | Where | Work groups touched | Commits |
|---|---|---|---|
| S01 | #263 body, master | WG-02, WG-07, WG-08, WG-11, WG-15, WG-16, WG-17 | `ab40e3600` |
| S02 | #263 body, master | WG-02, WG-07, WG-08, WG-11, WG-15, WG-16, WG-17 | `ab40e3600` |
| S03 | #263 body, master | WG-02, WG-07, WG-08, WG-11, WG-15, WG-16, WG-17 | `ab40e3600` |
| S04 | #264 body | - |  |
| S05 | #264, #264 body | WG-14, WG-17 | `3ff18e831` `4c406f5cb` |
| S06 | #264 | WG-14, WG-17 | `4c406f5cb` `8d21633db` |
| S07 | #267 | WG-02, WG-06 | `e0942ff90` |
| S09 | #265, #265 body | WG-02, WG-03, WG-06 | `dd9237640` |
| S10 | #268 | WG-03 | `b0c12e8d5` |
| S12 | #265 body | - |  |
| S13 | #269 | WG-07, WG-15 | `0456bae7f` |
| S15 | #263 body, master | WG-02, WG-07, WG-08, WG-11, WG-15, WG-16, WG-17 | `ab40e3600` |
| S16 | #266 | WG-02 | `179b09705` |
| S23 | #271 | WG-03, WG-15 | `31ba094f8` |
| S28 | #270 | WG-04 | `627802262` |
| S37 | #269 | WG-07, WG-15 | `0456bae7f` |
| S42 | #272 | WG-03, WG-15 | `797a5bfac` |
| S48 | #273 | WG-11 | `8acdda8a4` |
| S55 | #275 | WG-09 | `32cb0c912` |
| S61 | #265 body | - |  |

## Checkpoint commits per draft PR

| PR | Commits titled `PR-NN:` |
|---|---|
| #264 | 2 |
| #265 | 6 |
| #266 | 8 |
| #267 | 7 |
| #268 | 4 |
| #269 | 10 |
| #270 | 5 |
| #271 | 14 |
| #272 | 12 |
| #273 | 8 |
| #274 | 7 |
| #275 | 10 |
| #276 | 9 |

PR bodies state checkpoint counts per PR (for example `PR-02` has two). Those are PR-level counts and do not enumerate the 163.

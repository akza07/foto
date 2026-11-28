# Foto similarity grouping

Status: **implemented**, shipped in 2026.11.21-r3.
Audience: maintainers, and anyone who wants to understand what the feature does
before reading the code.

This is the feature documentation. The on-disk file formats are a separate,
external contract: see [`grouping-spec.md`](grouping-spec.md).

---

## 1. What the feature does

Foto finds photos that look like each other and offers to clean up or file the
duplicates. Detection runs entirely on the device, using perceptual hashes of
downscaled greyscale images; no image leaves the phone.

The user sees two kinds of cards:

| Card | Meaning | Actions |
|---|---|---|
| **Cleanup card** | A group of similar photos that is not filed yet. | **Group** (move into a new folder), **Not similar**, **Keep best** |
| **Merged card** | New photos that match the members of one or more existing group folders. | **Add to `<folder>`** once per target group, **Not similar** |

A group is not a database record: it is a directory marked with
`.foto_grouping.jsonc`. Existence of that file is the truth; the app's SQLite
database is a cache that makes the hot paths fast. See
[`grouping-spec.md`](grouping-spec.md) for the exact format.

The important consequence is that grouping survives:

- moving or renaming the folder wholesale,
- clearing app data,
- uninstalling and reinstalling Foto,

because the marker travels with the photos. The rejection ledger
`.foto_rejections.jsonc` gives the same persistence to **Not similar** and
**Keep best** verdicts.

---

## 2. User-facing behavior

### 2.1 Detection and the Similar photos screen

The similarity index stores four perceptual hashes for every indexed photo:
pHash, dHash, aHash and wHash. The algorithm selected in Settings decides which
hash is compared; the sensitivity setting decides the maximum Hamming distance
that still counts as similar.

Grouping is transitive: if A matches B and B matches C, all three land in one
group. Cards are ordered by capture date, newest first, so acting on a card does
not reshuffle the other cards.

Every card shows a match percentage for the closest pair and a **Best** pill on
the copy Foto ranks highest. Quality ranking is resolution first, then
sharpness, then byte size.

### 2.2 Cleanup card actions

- **Group** — moves every photo in the card into a new folder and writes the
  group marker. The user first picks a destination in the in-app folder browser,
  then confirms the folder name. The name field is prefilled with the next free
  `<prefix>-N` at that destination and fully selected; the prefix comes from
  Settings. If the chosen name is taken by the time the folder is created, the
  numbered name advances (`Group-1` → `Group-2`) instead of creating a
  `Group-1 (1)` twin. The destination is remembered for the next group.
- **Not similar** — records a verdict for every photo in the card. Nothing is
  moved or deleted. The verdict goes to the database immediately and to the
  tree-root rejection ledger so it survives reinstall.
- **Keep best** — the ranked best copy survives; every other photo in the card
  goes to the trash. The survivor is also recorded as `kept`, so undo does not
  make a cleaned-up group reappear as a candidate. This action always confirms
  because it deletes files.

### 2.3 Merged card (rule 3)

A merged card appears when newly indexed photos are similar to members of an
existing marked group. It reads top to bottom as the consequence it is offering:

1. the new photos, on the plain card;
2. a labeled seam — arrow plus text such as
   “would join Group-3 · 4 photos”;
3. the existing group's members, on the raised surface, with the **Best** pill.

Both sections open the viewer. **Keep best** is deliberately absent: deleting
curated group members would contradict what the folder means.

If the new photos match more than one group, the same card contains one seam and
one **Add to `<folder>`** action per target. The user picks which group absorbs
the new photos, or marks them **Not similar**.

**Add to group** moves the new photos into the existing group directory and
rewrites that group's snapshot; the group grows in place.

### 2.4 Settings → Similar photos

| Setting | Effect |
|---|---|
| Similar photos toggle | Turns indexing and candidate cards on or off. |
| Algorithm | pHash, dHash, aHash or wHash. Changing it re-groups from the stored hashes. |
| Sensitivity | Maximum Hamming distance that still counts as similar. |
| Group folder name | The prefix used for the default new folder name. It is naming only; the grouping mechanism is the marker file. |
| Sync group files | Walks every granted tree and reconciles the cache and snapshots against the filesystem. |
| Rebuild similarity index | Drops the derived index and builds it again from the photos. |
| Photos left out | Shows how many verdicts are recorded; clearing them also clears the ledger entries on every granted tree, so cleared verdicts cannot come back. |

A sync pass reports what it did: adopted groups, reconciled groups, stale rows
removed, snapshots rewritten, empty group folders found, and failures. It never
deletes a photo and never deletes a marker on its own.

---

## 3. File-backed state

Two files carry state with the photos:

- `.foto_grouping.jsonc` inside a group directory. Existence means “this
  directory is a group”; membership is the media files under it, recursively.
  The content is a versioned snapshot: algorithm, threshold, best copy, and
  per-file relative name, score and added timestamp.
- `.foto_rejections.jsonc` at the root of a granted storage tree. It records
  `not_similar` and `kept` verdicts keyed by relative path, with perceptual hash
  plus byte size as a move/rename-surviving fallback.

Both are written through SAF when the tree has a persisted grant:

- render to a temporary file in the same directory,
- delete the old file,
- rename the temporary file into place,
- fall back to delete-and-recreate when the provider lacks `renameDocument`.

The non-atomic fallback is acceptable because both files are regenerable from
the filesystem and the app's index.

Paths are resolved by the **nearest marker**: a file belongs to its own marked
directory if there is one, otherwise the closest marked ancestor. A nested
marker owns its subtree and hides markers further up.

`grouped` needs no ledger entry: the marker already survives reinstall.
Rejections and ledger entries are scoped to the tree that contains the file.

### 3.1 Index-only fallback

If the user never grants a storage tree, Foto can still index and group, but it
cannot write the marker or the ledger under scoped storage. Those groups are
index-only: they work while the app's data survives, are flagged internally as
non-portable, and their rejections do not survive an uninstall. This is an
accepted residual, not a bug.

---

## 4. Why grouped photos stay in the index

Earlier versions excluded grouped photos from the similarity index at input
time. That made rule 3 impossible: a new photo from the same burst could never
be compared against the group it should join.

The indexer now indexes **everything**. Grouped photos stay in
`similarity.db`, and filtering happens at snapshot time through the marker
cache. This is also why changing the algorithm or sensitivity can regroup
everything from stored hashes without touching the photos.

---

## 5. Pipeline

### 5.1 Indexer

`SimilarityIndexer.kt` reads image metadata and hashes changed files (its
`lastModified:size` stamp decides what changed). It writes signatures for every
image, grouped or not. A stamp change is also the cheap marker-cache signal: a
file arriving in a known group directory dirties that group, and its member rows
are re-derived from the current library.

Markers appearing or disappearing, deleted files in untouched groups, and files
moved out of a group need a directory listing, so those are left to sync.

### 5.2 Snapshot builder

`SimilarityIndex.kt` reads the marked-directory set from the `marker_cache`
table — two cache reads, never a live SAF stat in the candidate path. It
resolves each file's owner with nearest-marker semantics and applies the three
candidate rules:

1. similar photos in unmarked directories → cleanup candidates;
2. similar photos under a marker → not candidates (the marker is newer truth);
3. new photos that match a marked group's members → merged card with one
   grouped section per target group.

### 5.3 Rejection restore

On the first similarity pass, and whenever the granted-tree set changes, the
pipeline reads every tree's ledger before presenting candidates. Each entry is
matched to a current library item by relative path first, then by
`(pHash, bytes)`. Matches become exclusion rows, so a reinstall does not
resurrect rejected clusters. Entries that match nothing are skipped; they may
match after a later library scan.

### 5.4 Marker cache

`marker_cache` stores `has_marker` and `checked_at` per directory. It is
refreshed by:

- the indexer, for known group directories touched by a changed file;
- group operations (a marker was just written);
- a manual sync, which is the full walk.

Nested markers are resolved against this cache, so a changed file only dirties
the directory that owns it.

---

## 6. Sync engine

`GroupSync.kt` is the manual and hook-triggered reconciler. For each granted
tree it:

1. walks directories with `DocumentsContract` children cursors, four readers
   wide, capped at depth 12;
2. adopts every directory containing `.foto_grouping.jsonc`, even if the file
   is missing content or uses a newer format;
3. rebuilds group and member rows from the **filesystem listing**;
4. re-renders snapshots whose content drifted, preserving `created`/`updated`
   when nothing changed; a higher `format` is adopted but never rewritten;
5. removes stale registry rows for vanished marker directories;
6. normalizes ledger files and deletes an empty ledger;
7. refreshes `marker_cache` for every directory seen.

An incomplete subtree (provider error or depth cap) is treated as unknown, not
empty: rows and snapshot entries are added, never pruned. An empty group is
reported so the user can remove the folder, but sync itself never deletes a
marker or a photo.

Entry adoption into the exclusion table happens on the pipeline's restore hook;
ledger normalization is sync's job. The clear action removes both the database
rows and the ledger files.

---

## 7. Data model

`SimilarityStore.kt` (plain `SQLiteOpenHelper`, WAL, `synchronous=NORMAL`):

| Table | Purpose |
|---|---|
| `similarity_signature` | Per-photo hashes, dimensions, sharpness, bytes, stamp. |
| `similarity_excluded` | Verdict rows (`not_similar`, `kept`; the legacy `grouped` value is unused). Now also carries `phash` and `bytes` for restore matching. |
| `similarity_group` | Group registry: directory path, creation time, whether the marker was written, format version. |
| `similarity_group_member` | Dual-keyed members (`uri`, `path`) with group id, relative path, score and added time. |
| `marker_cache` | Hot-path marker lookup: directory path, `has_marker`, `checked_at`. |

Schema changes drop and rebuild: every table is derived from files that can be
read again, so a migration is unnecessary. A rebuild just costs a re-index.

---

## 8. Edge cases and policies

| Case | Policy |
|---|---|
| Nested markers | Nearest wins; the inner marker owns its subtree. |
| Folder renamed or moved wholesale | The marker travels; sync re-keys `dir_path`. |
| External file move | Filesystem wins at sync; membership is rebuilt from the listing. |
| Higher/unknown `format` | Adopt the group by existence; ignore unknown fields; do not rewrite. |
| Provider without `renameDocument` | Delete-and-recreate the marker/ledger. |
| No storage grant | Index-only groups; no marker or ledger persistence. |
| Companion app adds a marker | Adopted at sync (existence = group). |
| Companion app adds ledger entries | Adopted by the pipeline's restore hook. |
| Empty group dir | Sync reports it; the user deletes the empty folder to remove its marker. |
| Pre-marker `Group-N` folders | No migration. They carry no marker and resurface once; regrouping writes one. |

---

## 9. Limitations and accepted tradeoffs

- SAF directory walks cost milliseconds per cursor hop. Sync is scoped to
  granted trees and bounded, but a very large tree still takes time.
- Without a storage grant, rejections are not reinstall-persistent.
- Ledger matching by `(pHash, bytes)` can suppress a future identical image; the
  **Photos left out** clear action is the escape hatch and clears the ledger
  too.
- Old `Group-N` folders are deliberately not migrated: one-time resurfacing is
  cheaper and safer than guessing which folders were groups.
- A newer marker format is adopted but not rewritten until Foto understands it,
  so companion-owned fields are not dropped.

---

## 10. Code map

| Area | File |
|---|---|
| JSONC renderer and lenient parser | `data/similarity/GroupJsonc.kt` |
| SAF file I/O, temp/rename swap | `data/similarity/GroupFileIO.kt` |
| Nearest-marker resolution | `data/similarity/MarkerResolver.kt` |
| Database, schemas, exclusions, marker cache | `data/similarity/SimilarityStore.kt` |
| Indexing and marker-driven member refresh | `data/similarity/SimilarityIndexer.kt` |
| Snapshot builder, candidate rules, rejection restore | `data/similarity/SimilarityIndex.kt` |
| Cluster split into new members + grouped sections | `data/similarity/SimilarityGrouping.kt` |
| Folder naming, validation, collision candidates | `data/similarity/GroupFolders.kt` |
| Reconciliation walk, adoption, snapshot/ledger rewrite | `data/similarity/GroupSync.kt` |
| Marker/ledger writes, moves, group registration | `data/MediaRepository.kt` |
| Cards, merged card, confirmations | `ui/SimilarityScreen.kt` |
| Action wiring, Keep best, verdict writes | `ui/GalleryScreen.kt` |
| Settings section and sync report | `ui/settings/SimilaritySection.kt` |
| On-disk format contract | `docs/grouping-spec.md` |
| Product design notes | `DESIGN.md` §“Similar photos” |

---

## 11. Tests

JVM unit tests live under `app/src/test/java/fool/akza/foto/data/similarity/`:

- `GroupJsoncTest` — dialect, round trips, unknown fields, higher formats,
  timestamps, spec examples.
- `MarkerResolverTest` — nearest-marker semantics, nested markers, path
  normalization, relative and absolute spellings.
- `SimilarityGroupingTest` — transitive grouping, thresholds, quality ranking,
  stable card order, cluster split with grouped sections.
- `GroupFoldersTest` — prefix naming, validation, numbering, collisions.
- `PerceptualHashTest` and `SimilarityIndexerTest` — hash behavior and the
  indexing path.

Instrumented checks are manual: group into a new folder, reject and verify the
ledger, simulate reinstall and re-grant, merge new photos into an existing group,
and sync after external file moves.

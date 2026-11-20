# Foto similarity grouping — file format specification

Status: **version 1 formats**, stable.
Audience: developers of companion apps, sync tools, and any external program that
reads or writes Foto's grouping metadata.

This document is the external contract for the two files Foto uses to keep its
similarity-grouping state **with the photos themselves** instead of in app-private
storage:

| File | Location | Purpose |
|---|---|---|
| `.foto_grouping.jsonc` | inside a group directory | Marks the directory as a similarity group and carries a snapshot of its members, algorithm and scores. |
| `.foto_rejections.jsonc` | root of a granted storage tree | Ledger of "not similar" / "keep best" verdicts for that tree, so verdicts survive reinstall. |

Foto is referred to below as **the reference implementation**. Everything here is
format and behavior; no knowledge of Foto's internals (classes, tables, database
schema) is required or implied.

---

## 1. The core contract

> **Existence of `.foto_grouping.jsonc` in a directory means: this directory is a
> similarity group.**

The file's *content* is an informational, versioned snapshot. Membership is
defined by the **filesystem** — the files under the marked directory,
recursively. The snapshot is a human-readable and machine-parseable
mirror of that membership plus provenance (algorithm, threshold, best copy,
per-file scores).

Consequences:

- **A file's group is the nearest ancestor directory containing the marker.**
  The file's own directory is checked first, then each parent upward. A nested
  marker takes over its own subtree; markers further up are irrelevant beneath
  it.
- A directory without a marker is not a group, regardless of its name. There is
  no naming convention: `Group-3` is a group only because it contains a marker,
  and any other directory is one only for the same reason.
- Moving files in or out of a marked directory changes membership immediately
  from the filesystem's point of view. The snapshot is refreshed on the next
  sync.
- Deleting the marker un-groups the directory. The photos are untouched.

Verdicts are separate from membership. `.foto_rejections.jsonc` lives at the
root of a granted tree and records which files the user said were *not* similar
or which copy they chose to *keep*, keyed by a stable identity (relative path,
with perceptual hash + byte size as a move/rename-surviving fallback), so a
reinstall does not resurrect rejected clusters.

Nothing in these files is a photo index, a cache of thumbnails, or a
synchronization protocol. See §12.

---

## 2. JSONC dialect (pinned)

Both files use the same JSONC dialect, and it is exactly this:

1. **`//` line comments only.** No `/* … */` block comments, no `#` comments.
2. **Trailing commas are allowed** in objects and arrays.
3. **Standard JSON otherwise**: UTF-8, double-quoted strings and keys, no
   unquoted keys, no single quotes, no hex/octal literals, no `NaN`/`Infinity`.

Example of the accepted dialect:

```jsonc
{
  // a line comment
  "format": 1,          // trailing comment on a value
  "files": [
    { "name": "a.jpg", "score": 100 },   // trailing comma is fine
  ],
}
```

Rules for implementers:

- **Writers** must emit only this dialect. Line comments and trailing commas are
  permitted, not required — emitting plain JSON is also valid output.
- **Readers** should accept it, and should not reject a file for formatting
  whitespace, comment placement, or a trailing comma.
- Never emit block comments. A writer that cannot guarantee valid JSONC should
  emit plain JSON.

Conforming readers should also tolerate unknown fields and unknown enum values
where this document says they are forward-compatible (§6, §7).

---

## 3. `.foto_grouping.jsonc` — group snapshot

### 3.1 Example

```jsonc
{
  // Foto similarity-group snapshot — spec: docs/grouping-spec.md
  // Membership = files under this directory, recursively.
  // Nearest marker wins: a nested .foto_grouping.jsonc owns its subtree.
  "format": 1,
  "created": "2026-11-02T14:33:05+07:00",
  "updated": "2026-11-04T09:12:44+07:00",
  "algorithm": "phash",          // phash | dhash | ahash | whash
  "threshold": 10,               // max hamming distance used at creation
  "best": "IMG_4821.jpg",
  "files": [
    // name = path relative to this folder; score = similarity vs the best
    // copy, at the time the file was added.
    { "name": "IMG_4821.jpg", "score": 100, "added": "2026-11-02T14:33:05+07:00" },
    { "name": "IMG_4823.jpg", "score": 96,  "added": "2026-11-02T14:33:05+07:00" },
    { "name": "sub/IMG_4824.jpg", "score": 94, "added": "2026-11-04T09:12:44+07:00" }
  ]
}
```

The marker sits inside the group directory, next to the photos. With the example
above the group is the containing folder plus everything beneath it, including
the `sub/` subdirectory:

```
DCIM/Camera/Trip/Group-3/
├── .foto_grouping.jsonc      ← the marker (not a member)
├── IMG_4821.jpg              ← best
├── IMG_4823.jpg
└── sub/
    └── IMG_4824.jpg
```

### 3.2 Fields

| Field | Type | Required | Meaning |
|---|---|---|---|
| `format` | integer | yes | Format version. Currently `1`. See §6. |
| `created` | string | yes | When the group was created (ISO-8601 with offset, §5). |
| `updated` | string | yes | When the snapshot was last written. |
| `algorithm` | string | yes | Perceptual-hash algorithm used to score the group: `phash`, `dhash`, `ahash` or `whash`. |
| `threshold` | integer | yes | Maximum Hamming distance that was accepted at group creation. Quality/sensitivity setting provenance. |
| `best` | string | yes | The quality-ranked first member — the copy the group is centred on. Matches one `files[].name`. |
| `files` | array | yes | The members, as a snapshot. Single array; there is no separate name list. |
| `files[].name` | string | yes | Path of the member **relative to the directory containing the marker**. `/` separators, e.g. `sub/IMG_4824.jpg`. |
| `files[].score` | integer | yes | Similarity to the best copy **at the time the file was added**. `100` is the best copy itself. Scores are historical; they are not re-evaluated on every sync. |
| `files[].added` | string | yes | When this member joined the group (ISO-8601 with offset). |

Notes:

- **There is no directory-name field.** Identity is the folder itself, so
  renaming or moving the whole folder never orphans the snapshot.
- `best` is chosen by a quality ranking (resolution, then sharpness, then byte
  size) — it is the member the group would keep if the user asked for one copy.
- The marker file itself and `.foto_rejections.jsonc` are never members.
- `files` is a *snapshot*, not an authority: a file present on disk but absent
  from the array is still a member (it will be picked up at sync). A file listed
  but missing on disk is not a member.
- `files` may be empty (`[]`) for a marked directory with no photos yet; the
  directory is still a group while the marker exists.

---

## 4. `.foto_rejections.jsonc` — rejection ledger

### 4.1 Example

```jsonc
{
  // Foto rejection ledger — spec: docs/grouping-spec.md
  // Paths are relative to this tree's root. phash + bytes are the stable
  // fallback identity when a file has been moved or renamed.
  "format": 1,
  "rejections": [
    {
      "path": "Camera/IMG_4901.jpg",
      "phash": "9e1ac73b55f0e2d1",
      "bytes": 4021180,
      "reason": "not_similar",   // not_similar | kept
      "rejected": "2026-11-04T09:12:44+07:00"
    }
  ]
}
```

There is **one ledger per granted storage tree**, at that tree's root — not one
per directory. Every `path` in it is relative to the tree root, so a companion
app can resolve an entry without knowing which folder in the tree is involved.

### 4.2 Fields

| Field | Type | Required | Meaning |
|---|---|---|---|
| `format` | integer | yes | Format version. Currently `1`. See §6. |
| `rejections` | array | yes | The verdict entries. May be empty. |
| `rejections[].path` | string | yes | File path **relative to the tree root**, `/` separators. |
| `rejections[].phash` | string | yes | Perceptual hash of the file, lowercase hexadecimal. |
| `rejections[].bytes` | integer | yes | File size in bytes at verdict time. |
| `rejections[].reason` | string | yes | `not_similar` (the user rejected the cluster) or `kept` (the user chose to keep this copy). |
| `rejections[].rejected` | string | yes | When the verdict was recorded (ISO-8601 with offset). |

### 4.3 Identity and matching

`path` is the primary key; `phash` + `bytes` together are the fallback identity.
A reader resolving an entry against a file should:

1. Try the relative `path` first.
2. If no file matches, look for a file under the same tree whose perceptual hash
   (computed with the entry's implied algorithm) and byte size both match.

This is why a verdict survives the user moving or renaming the file outside the
app: the path goes stale, the hash and size do not. `bytes` alone is not an
identity — the pair is.

### 4.4 Scope

Only two verdicts are recorded: `not_similar` and `kept`.

- `not_similar` — the user said these photos are not similar; do not offer the
  cluster again.
- `kept` — the user chose which copy to keep; the chosen copy is recorded so the
  decision survives reinstall.
- Grouping (`grouped`) needs no ledger entry: the group's marker already
  survives reinstall.

An entry is removed **physically from the file** when the user clears the
corresponding rejection. A ledger row is not tombstoned or append-logged; the
absence of the entry is the signal.

---

## 5. Timestamps

Every timestamp in both files is **full ISO-8601 with an explicit UTC offset**:

```
2026-11-02T14:33:05+07:00
2026-11-02T07:33:05Z
```

- Never epoch seconds/milliseconds.
- Never an offset-less local time (`2026-11-02T14:33:05` is invalid).
- `Z` is acceptable for UTC; `+07:00` / `-05:00` style offsets are the norm.
- Timestamps are informational for the reference implementation (`created`,
  `updated`, `added`, `rejected` are not used for ordering or conflict
  resolution). Readers should compare them as instants, not strings.

---

## 6. Versioning policy

`"format": 1` is the current version of both files.

| Case | Behavior |
|---|---|
| `format` equals a version the reader knows | Parse the file fully. |
| `format` is **higher** than the reader knows | Treat the directory as a group (or the ledger as present) by **existence alone**; ignore fields and values you do not understand; never refuse the group and never delete the file. |
| `format` is lower than the reader knows | Best effort: parse known fields; missing fields take defaults. |
| `format` missing or unparseable | Same as "higher": adopt by existence, do not destroy the marker. |

Forward compatibility guarantee: **known fields are never removed in later
formats.** New formats only add optional fields (and, for a major bump, may
change semantics explicitly documented at that time). A version-1 reader must
therefore be able to read a future file's known fields, and a future reader must
be able to accept version-1 files.

Companion apps that rewrite a file should **preserve fields they do not
understand** (round-trip them verbatim) so that a newer Foto's data is not
silently destroyed by an older tool.

Unknown enum values follow the same rule: an unrecognized `algorithm` or
`reason` is not an error and must not invalidate the file.

---

## 7. File naming

The names are exact:

```
.foto_grouping.jsonc
.foto_rejections.jsonc
```

- **Lowercase, dot-prefixed, exact.** `.FOTO_GROUPING.JSONC` is not a marker.
- The dot prefix keeps the files hidden from media scanners, so **no
  `.nomedia` file is needed** and the photos in the group stay visible to other
  galleries and to the system media library.
- On case-insensitive filesystems (exFAT, FAT32), the name is still compared by
  the exact bytes the reference implementation writes. A reader on a
  case-insensitive volume should compare the filename case-insensitively to be
  practical, but a writer must always create the lowercase spelling.
- Both files are metadata, not media: do not add them to a media index, and do
  not treat them as group members.

---

## 8. Write discipline

Both files are **rewritten in full** on every mutation. There is no append log,
no journal, and no partial-update protocol.

The recommended write sequence, used by the reference implementation for the
group marker:

1. Render the complete document in memory.
2. Write it to a temporary file in the **same directory**, named
   `.foto_grouping.jsonc.tmp` (i.e. `<name>.tmp`).
3. Swap it into place with a rename (`renameDocument` on Android's Storage
   Access Framework).

If the storage provider does not support renaming, the fallback is to delete the
target and create it again from the rendered content. The ledger uses the same
full-rewrite discipline where the provider supports it.

Properties of this scheme:

- A reader that finds a stale `.tmp` file should ignore it — only the exact
  marker name is significant. A leftover temp file is not a group and must not
  be deleted by a reader that does not own the directory.
- The **fallback is not atomic**, and that is acceptable: the snapshot is
  regenerable from filesystem truth. A torn or truncated write is repaired by the
  next sync, which re-enumerates the directory and re-renders the file.
- Writers must not interleave partial writes. Last complete write wins; there is
  no merge of concurrent edits at the byte level (semantic adoption is described
  in §9).

---

## 9. Adoption rules for companion apps

A companion app can create, edit and remove these files directly. At the next
sync the reference implementation reconciles against them.

| Companion action | Host behavior at sync |
|---|---|
| Creates `.foto_grouping.jsonc` in a directory it owns | The directory is adopted as a group. Existence is sufficient; the content is optional for adoption and only used for fidelity (algorithm, scores). |
| Adds, removes or renames member files inside a marked directory | Filesystem wins. Membership is rebuilt from the directory listing and the snapshot is re-rendered. |
| Renames or moves the whole marked directory | The marker travels with it; the group keeps its identity and is re-keyed to the new path. |
| Adds entries to `.foto_rejections.jsonc` | Adopted as verdicts, with the same identity rules as §4.3. |
| Removes entries from `.foto_rejections.jsonc` | A removed entry is not a verdict, but the ledger mirrors the host's state: if the host still holds that rejection, a later sync may rewrite the file and re-add it. Clearing a verdict is done through the host's clear action, which physically removes the entry (§4.4). |
| Writes a marker for a directory with no photos | The directory is a group with no members; sync may offer to remove the marker (and delete the folder only if it is empty and the user confirms). |
| Edits `created` / `updated` / `added` / `rejected` | Informational only; no behavior depends on them. |

Guidance:

- Emit `"format": 1` unless you also implement a newer version.
- Rewrite files wholesale (§8); do not append.
- Preserve unknown fields when rewriting (§6).
- Do not delete a marker you did not create unless the user asked you to; an
  unexpected marker is a group, not corruption.
- Use the same relative-path convention as the host: `/`-separated, relative to
  the marker's directory (snapshot) or the tree root (ledger).

---

## 10. Edge cases and policies

| Case | Policy |
|---|---|
| Nested markers | Nearest marker wins. A `.foto_grouping.jsonc` inside a group's subtree re-owns that subtree; files under it belong to the inner group, not the outer one. |
| Entire folder renamed/moved | The marker travels with the folder. Group identity survives; the host re-keys the group's path at sync. No orphaned snapshot. |
| Member files moved/renamed externally | Filesystem wins at sync. Membership is rebuilt from the listing; the snapshot is re-rendered. A ledger entry survives the move via `phash` + `bytes`. |
| Mixed providers (file copied from MediaStore into a granted tree) | Membership is correct immediately (listing), but re-rendering the snapshot needs write consent for that tree. A missing write grant can delay the snapshot update; the group itself is unaffected. |
| Unknown or higher `format` | Adopt by existence; ignore unknown fields; never refuse the group, never delete the file. |
| Storage provider without rename support | Delete-and-recreate fallback for snapshot swaps (§8). Slower, never destructive. |
| Group created in a tree the user has not granted to the host app | Index-only fallback: the host tracks the group internally, but writes **no marker and no ledger** for that location. Such a group is not portable and its rejections are not reinstall-persistent. |
| Companion app creates a marker | Adopted as a group at sync (existence = group). |
| Companion app adds ledger entries | Adopted as verdicts at sync. |
| User never grants any storage tree | All groups are index-only; rejections live only in app data and are lost on reinstall. Documented, accepted residual (§11). |
| Marker name case | Exact lowercase `.foto_grouping.jsonc` / `.foto_rejections.jsonc`. Case-insensitive volumes do not change the written name. |
| Marked directory with no member files | Still a group while the marker exists. Sync offers marker removal; folder deletion only if empty and confirmed. |

---

## 11. Privacy, uninstall and persistence

These files are ordinary files in the user's own storage. That is the point.

- The **marker travels with the photos**. If the user copies the group folder to
  another device, the group is intact there (subject to the host having access to
  that location).
- The **ledger travels with the granted tree**. It is at that tree's root, so it
  does not follow an individual folder copy elsewhere.
- Rejections survive app uninstall **only when a storage-tree grant exists**: the
  ledger is on disk, outside app data, but the host can only read and write it
  where the user has granted that tree — and Android drops persisted tree grants
  on uninstall, so the user must re-grant the tree after reinstalling. When the
  tree is re-granted, the ledger is read before candidates are presented and
  rejected clusters stay suppressed.
- Users who never grant a storage tree keep groups and rejections in app-private
  state only. Uninstalling loses those verdicts. This is a documented,
  accepted residual, not a bug.
- The host app's private data is **never backed up** (its manifest sets
  `allowBackup="false"`). The files on disk are the persistence mechanism; app
  data is a rebuildable cache. A companion tool cannot rely on app-data backup to
  restore anything.

The marker contains only structural fields, file names, scores, timestamps, the
algorithm name and a threshold — no GPS, EXIF, thumbnails or image content. The
ledger contains a relative path, a perceptual hash, a byte size and a reason. Do
not smuggle other metadata into these files; use a separate file if you need it.

---

## 12. What these files are NOT

- **Not a synchronization protocol.** There is no ordering, no revision counter,
  no delta, no conflict merge. Each write is a complete document and the last
  complete write wins; meaning is re-derived from the filesystem at sync.
- **Not append-only.** No log replay, no tombstones. Clearing a rejection removes
  its entry; re-rendering a snapshot replaces the whole file.
- **Not authoritative over the filesystem.** Membership is defined by directory
  contents. If the snapshot and the directory disagree, the directory is right
  and the snapshot is stale — until sync rewrites it.
- **Not a media index or cache.** `files` is a mirror plus provenance, not a
  queryable database. Do not depend on it for enumeration; list the directory.
- **Not a `.nomedia` substitute.** It hides metadata files from scanners, not the
  photos; the photos remain visible to every gallery on the device.
- **Not an access-control or lock file.** Presence means "group", not "in use" or
  "do not touch".
- **Not a backup.** It records grouping decisions, not photo content.

---

## 13. Minimal conformance checklist

A reader is conformant if it:

1. Recognizes the two exact filenames, dot-prefixed and lowercase.
2. Parses the JSONC dialect of §2 (line comments, trailing commas) and tolerates
   unknown fields and unknown enum values.
3. Treats marker existence as group membership, and resolves a file's group by
   the nearest ancestor marker (own directory first).
4. Interprets snapshot `files[].name` relative to the marker's directory and
   ledger `path` relative to the tree root, both `/`-separated.
5. Resolves ledger entries by `path`, then falls back to `phash` + `bytes`.
6. Adopts higher `format` versions by existence, without refusing or deleting.
7. Ignores `.tmp` siblings and never treats them as markers.

A writer is conformant if it additionally:

1. Emits only the §2 dialect and `"format": 1`.
2. Rewrites files in full (temp file + rename, or delete + recreate).
3. Emits full ISO-8601 timestamps with an explicit offset.
4. Preserves unknown fields when it rewrites a file it did not author.

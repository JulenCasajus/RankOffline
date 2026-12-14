# Pack generation and validation

RankOffline builds deterministic **schema-2 `.pack` archives** using `scripts/build_packs.py` and the shared `scripts/packlib/` library. The Android app uses the same pack format for official and community catalogs.

The `scripts/` toolchain is kept locally and is not included in the public repository. The commands below require that local toolchain; a public clone alone cannot rebuild or validate the official packs.

## Official packs

| Pack | ID | Source |
|---|---:|---|
| Animes | 1 | Anime catalog snapshot |
| Mangas | 2 | MangaDex snapshot |
| Movies | 3 | TMDB snapshot |
| Series | 4 | TMDB snapshot |
| Books | 5 | Open Library snapshot |

- **Definitions:** `scripts/packs/official-packs.json`.
- **Identity registry:** `scripts/packs/pack-registry.json` reserves IDs, slugs and published revisions. Update it **only after an approved publication**; never allocate a new public ID during a local build.
- **Inputs:** legacy snapshots by default (`RANKOFFLINE_LEGACY_ROOT` or `--legacy-root`), or a custom definition with `--config`. Source conversion belongs in adapters; ZIP creation and validation are shared.
- **Existing-pack inspection:** local export instructions are kept in `docs/docs_priv/PACK_REVIEW_EXPORT.md`.

## Build and check

```bash
# Build all five packs
./scripts/build_5_packs.sh

# Build one pack
python3 scripts/build_packs.py --pack 5 --output build/pack-output

# Build from a custom configuration
python3 scripts/build_packs.py --config /path/to/config.json --output /tmp/custom-packs

# Validate an archive and run the test suites
python3 scripts/validate_pack.py build/pack-output/pack-5.pack
python3 -m unittest discover -s scripts/tests -v
./scripts/validate_packs_with_kotlin.sh
```

A full build produces `pack-1.pack` through `pack-5.pack`, `pack-index.json` and `validation-report.json`. The index contains package identity, sizes and SHA-256 hashes; `archiveUrl` stays `null` until release URLs are assigned. A partial build validates the other indexed packs before updating the index.

Python validation covers the manifest, ZIP entries, hashes, records, relationships, covers and attribution. Kotlin validation uses the app's actual parsers. **Passing validation does not establish licensing or trademark permission.**

## Current v0.2.4 development packs

| Pack | Published v0.2.3 | Local v0.2.4 candidate |
|---|---|---|
| Animes | `animes-v8` | `animes-v9` (approved editorial changes) |
| Mangas | `mangas-v4` | Unchanged |
| Movies | `movies-v4` | Unchanged |
| Series | `series-v4` | Unchanged |
| Books | `books-v4` | `books-v5` (approved editorial and genre changes) |

Anime and Books are rebuilt from **SHA-256-pinned published v0.2.3 archives**. Do not edit the source archives. Books expects its source at `build/release/v0.2.3/pack-5.pack`. Retrieve the exact asset on a new checkout:

```bash
gh release download v0.2.3 --pattern pack-5.pack \
  --dir build/release/v0.2.3 --repo JulenCasajus/RankOffline
```

Rebuild the changed candidates in the v0.2.4 staging directory:

```bash
python3 scripts/build_packs.py --pack 1 --output build/pack-output/v0.2.4
python3 scripts/build_packs.py --pack 5 --output build/pack-output/v0.2.4
```

Packs 2–4 reuse their exact published archives. `build/pack-output/v0.2.4/` contains the staged five-pack index. **These are local candidates, not published releases.**

## Editorial rules and assets

**Group names and aliases.** The builder derives conservative candidates from existing members, but rejects ambiguous or colliding names. Explicit reviews and `groupSplitReviewed` protect group identity and membership; builds fail if reviewed source evidence no longer matches. Local reports are written under `build/group-alias-audit/`. Group aliases require a minimum app version of `0.2.3`.

**Books.** Approved editorial overlays are applied to temporary files. Its `catalogPolicy` uses original `SUBJECT` terms to classify applicable unclassified books as `Psychology`, then removes `SUBJECT` entries from title aliases. Genre corrections include:

- 104 reviewed lists: `scripts/packs/editorial-overlays/pack-5-genre-overrides.json`.
- 12,236 per-item assignments: `scripts/packs/editorial-overlays/pack-5-genre-assignments.json`, produced with `scripts/review_book_genres.py`.
- Seven additional genres on 1,175 books via `genreExpansionFile` and `scripts/review_book_genre_expansion.py`.

The builder checks original identity and genre values before applying overrides. Global genre labels also normalize `Christianity` → `Religion`, `Patterns` → `Crafts`, and `Investments` → `Investment`. Local review notes and preserved subject evidence are kept in `docs/docs_priv/BOOKS_UNCLASSIFIED_REVIEW.md`.

**Optional Share backgrounds:** `scripts/pack-assets/pack-<id>/share-top-seven.webp` (1080 × 1920) and `share-top-ten.webp` (1920 × 1080). They must be appropriately licensed. Missing assets use app defaults.

## Prepare a release (without publishing)

```bash
python3 scripts/prepare_pack_release.py \
  --source build/pack-output \
  --output build/release/candidate \
  --base-url https://example.org/releases/candidate \
  --apk app/build/outputs/apk/release/app-release.apk \
  --apk-name RankOffline.apk
```

The script revalidates and copies the archives, then prepares an index using the supplied HTTPS URLs. **It does not upload or publish anything.** Upload the archives before publishing an index that references them, and verify filenames, hashes and sizes.

For v0.2.4, local staging directories are `build/release/v0.2.4-debug.1/` and `build/release/v0.2.4/`. Regenerate the matching index and `SHA256SUMS.txt` whenever the APK or any pack changes.

A local build **does not consume a version number**. Release checks reject skipped revisions or reused published revisions with changed content. Update the shared identity registry only on approved publication.

Before releasing, install packs through the normal app installer and verify READY, search, filters, Merge, ratings, covers, sharing and restart recovery. Do not bypass installation by copying files into private app storage.

For format details, see [Pack format](PACK_FORMAT.md) and [Manifest specification](PACK_MANIFEST_SPEC.md).

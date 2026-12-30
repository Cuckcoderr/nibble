# Offline English Dictionary Build Tools (`tools/dictionary`)

Reproducible, strictly offline-runtime build pipeline for Read on Mob's read-only SQLite dictionary editions.

## Design Principles

- **Zero runtime network access**: All downloading and conversion happen strictly outside the Android app and normal Gradle builds via explicit developer commands.
- **Zero third-party Python dependencies**: Uses only the Python 3 standard library (`sqlite3`, `gzip`, `json`, `xml.etree.ElementTree`, `hashlib`, `unicodedata`, `unittest`).
- **Streaming & bounded input**: Reads Kaikki JSONL(.gz) one bounded line at a time (`--max-line-bytes`, default 2 MiB) and Open English Wordnet XML(.gz) via streaming `ET.iterparse`.
- **Safe redirect resolution**: Resolves Wiktionary page redirects, `form_of`, and `alt_of` chains at build time with a strict depth cap (`MAX_REDIRECT_DEPTH = 4`) and explicit cycle detection. Only redirects terminating at sense-bearing entries are emitted.
- **Content & license hygiene**: Filters strictly to `lang_code == "en"`, strips wiki/HTML markup, rejects markup-only glosses, excludes third-party quotations (`type != "example"` or bibliographic fields), and bundles offline `CREDITS.md` and `LICENSE.txt`.
- **Deterministic builds**: Canonical sorting, fixed gzip headers (`mtime=0`), and chunked packaging (default <= 18 MiB per chunk) produce byte-identical rebuilds verified by SHA-256.

## Commands

Run from the repository root with `PYTHONPATH=tools/dictionary`:

### 1. Run unit and determinism tests

```powershell
python -m unittest discover -s tools/dictionary/tests -v
```

### 2. Build from a pinned Kaikki English Wiktionary JSONL(.gz) snapshot

```powershell
$env:PYTHONPATH='tools/dictionary'
python -m dictbuild.cli build-kaikki `
  --input tools/dictionary/work/downloads/kaikki.org-dictionary-English.jsonl.gz `
  --output tools/dictionary/work/out/kaikki-compact `
  --profile compact `
  --license-file tools/dictionary/work/downloads/CC-BY-SA-4.0.txt
```

Profiles:
- `--profile compact` (default): mobile-bundled reading edition (~172k entries, ~42.5 MiB gzipped in <= 18 MiB chunks).
- `--profile core`: broad reading edition (~650k entries).
- `--profile full`: unfiltered full English Wiktionary edition (~811k entries, ~405 MiB uncompressed, suitable for external user-imported packs via Android storage picker).

### 3. Build from a pinned Open English Wordnet WN-LMF XML(.gz) snapshot

```powershell
$env:PYTHONPATH='tools/dictionary'
python -m dictbuild.cli build-oewn `
  --input tools/dictionary/work/downloads/english-wordnet-2026.xml.gz `
  --output tools/dictionary/work/out/oewn-2026 `
  --license-file tools/dictionary/work/downloads/OEWN-FULL-LICENSE.txt
```

### 4. Verify integrity, unpack chunked archives, and benchmark coverage

```powershell
$env:PYTHONPATH='tools/dictionary'
python -m dictbuild.cli verify --db <path/to/edition.sqlite> --manifest <path/to/manifest.json>
python -m dictbuild.cli unpack --package-dir <path/to/edition_dir> --output-sqlite <tmp/unpacked.sqlite>
python -m dictbuild.cli benchmark --db <path/to/edition.sqlite> --corpora-dir tools/dictionary/corpora
```

## SQLite Schema Contract (`schemaVersion = 1`, `PRAGMA user_version = 1`)

All editions (Kaikki Wiktionary Full, Kaikki Wiktionary Core, and Open English Wordnet) share the exact same read-only SQLite schema defined in `dictbuild/schema.py`. See `docs/specs/evidence/dictionary.md` for full table DDL, normalization rules, and Android Kotlin query examples.

# Offline Dictionary Credits & Attribution

- **Edition:** English (Wiktionary Compact) (`en-wiktionary-compact-2026-10-01`)
- **Language:** English (`en`)
- **Source:** Kaikki English-language Wiktionary Extract
- **Source URL:** https://kaikki.org/dictionary/English/kaikki.org-dictionary-English.jsonl.gz
- **Source dump date:** 2026-10-01
- **Extraction / release date:** 2026-10-30
- **Extractor:** wiktextract (wiktextract@19f9a30 / wikitextprocessor@6f96ddf)
- **Source SHA-256:** `4d03b6cba283744756c57ff661c2c6cbfe34fcf8ff513a966576cf7d97e91a99`
- **License:** Creative Commons Attribution-ShareAlike 4.0 International (`CC-BY-SA-4.0`) — https://creativecommons.org/licenses/by-sa/4.0/

## Required Attribution

Adapted from English Wiktionary (CC BY-SA 4.0) via Kaikki.org / Wiktextract. Original entries by Wiktionary contributors; adapted edition distributed under CC BY-SA 4.0.

- **Contributors:** English Wiktionary contributors (https://en.wiktionary.org/wiki/Wiktionary:Copyrights)
- **Extractor / Tooling:** Kaikki.org / Wiktextract by Tatu Ylonen (https://github.com/tatuylonen/wiktextract)
- **Citation:** Tatu Ylonen (2022). Wiktextract: Wiktionary as Machine-Readable Structured Data. LREC 2022, pp. 1317-1325. https://kaikki.org/dictionary/

## Documented Changes Made for Nibble

- Filter to lang_code == 'en' (English entries only).
- Profile 'compact': mobile-bundled reading edition retaining all closed-class words and contractions, high-signal single-word open-class lemmas (IPA pronunciation, >=2 senses, or editor examples), concise 2-3 word idioms/phrases, and major proper nouns, plus resolved inflection/redirect links.
- Enforce bounded streaming line limit (2097152 bytes per JSONL line).
- Resolve page redirects and form-of/alt-of chains with max depth 4 and explicit cycle detection; preserve contraction glosses intact; emit redirects only when terminating at a sense-bearing entry.
- Strip wiki templates, links, and HTML tags; reject markup-only or empty glosses.
- Exclude third-party quotations and untyped examples (require type=='example' with no bibliographic ref/author/title/isbn/url fields); keep only concise editor-written usage examples.
- Cap senses at 8 per entry and normalize lookup keys (NFC, lowercase, straight apostrophes/hyphens, diacritic folding).

## Counts

- Entries: 172,049
- Senses: 366,671
- Indexed lookup keys: 546,116
- Excluded third-party quotation examples: 568,427
- Rejected input records: 1,077,541

See `LICENSE.txt` in this same directory for the offline license terms.

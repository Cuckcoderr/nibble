"""Deterministic SQLite edition writer, manifest/credits generator, and chunked packager."""

from __future__ import annotations

import gzip
import hashlib
import json
import sqlite3
from pathlib import Path
from typing import Any

from . import MANIFEST_FORMAT_VERSION, SCHEMA_VERSION, TOOL_VERSION
from .kaikki import canonical_entry_sort_key, resolve_redirects
from .model import BuildStats, ParsedEntry, PendingRedirect, SourceProvenance
from .normalize import DEFAULT_MAX_LINE_BYTES, DEFAULT_MAX_REDIRECT_DEPTH, fold_lookup_key, pos_rank
from .schema import create_database, finalize_database, write_edition_meta

DEFAULT_CHUNK_SIZE_BYTES = 18 * 1024 * 1024  # 18 MiB ceiling, safely under Git's 50 MB file cap
MAX_UNPACKED_BYTES = 2 * 1024 * 1024 * 1024

CC_BY_SA_4_0_SUMMARY = """Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)
Canonical license URL: https://creativecommons.org/licenses/by-sa/4.0/legalcode

Summary of obligations for this adapted offline dictionary edition:
1. Attribution (BY): You must give appropriate credit to Wiktionary contributors and the
   Wiktextract/Kaikki extractor, provide a link to the license, and indicate that changes
   were made (filtering, normalization, markup stripping, quotation removal, SQLite indexing).
2. ShareAlike (SA): If you remix, transform, or build upon this adapted dictionary edition,
   you must distribute your contributions under CC BY-SA 4.0 (or a compatible license).
3. No additional restrictions: You may not apply legal terms or technological measures that
   legally restrict others from doing anything the license permits.
4. No warranties: The licensed material is provided as-is without warranties of any kind.
"""

CC_BY_4_0_OEWN_SUMMARY = """Creative Commons Attribution 4.0 International (CC BY 4.0) + Princeton WordNet 3.1 License
Canonical CC BY 4.0 URL: https://creativecommons.org/licenses/by/4.0/legalcode

Open English Wordnet 2026 Copyright 2026 by the Open English Wordnet team.
Licensed under the Creative Commons Attribution 4.0 International License (CC BY 4.0).

WordNet 3.1 Copyright 2011 by Princeton University. All rights reserved.

Permission to use, copy, modify and distribute this software and database and its
documentation for any purpose and without fee or royalty is hereby granted, provided
that you agree to comply with the following copyright notice and statements, including
the disclaimer, and that the same appear on ALL copies of the software, database and
documentation, including modifications that you make for internal use or for distribution.

THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON UNIVERSITY MAKES NO
REPRESENTATIONS OR WARRANTIES, EXPRESS OR IMPLIED. BY WAY OF EXAMPLE, BUT NOT LIMITATION,
PRINCETON UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF MERCHANTABILITY OR FITNESS
FOR ANY PARTICULAR PURPOSE OR THAT THE USE OF THE LICENSED SOFTWARE, DATABASE OR
DOCUMENTATION WILL NOT INFRINGE ANY THIRD PARTY PATENTS, COPYRIGHTS, TRADEMARKS OR OTHER
RIGHTS.

The name of Princeton University or Princeton may not be used in advertising or publicity
pertaining to distribution of the software and/or database. Title to copyright in this
software, database and any associated documentation shall at all times remain with
Princeton University and LICENSEE agrees to preserve same.
"""


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            block = fh.read(1024 * 1024)
            if not block:
                break
            h.update(block)
    return h.hexdigest()


def build_sqlite_edition(
    entries: list[ParsedEntry],
    redirects: list[PendingRedirect],
    provenance: SourceProvenance,
    stats: BuildStats,
    output_dir: Path,
    *,
    max_line_bytes: int = DEFAULT_MAX_LINE_BYTES,
    max_redirect_depth: int = DEFAULT_MAX_REDIRECT_DEPTH,
    package_gzip: bool = True,
    chunk_size_bytes: int = DEFAULT_CHUNK_SIZE_BYTES,
    license_full_text: str | None = None,
) -> dict[str, Any]:
    """Write a deterministic read-only SQLite edition, manifest, credits, and optional gzip package."""
    output_dir.mkdir(parents=True, exist_ok=True)
    sqlite_name = f"{provenance.edition_id}.sqlite"
    sqlite_path = output_dir / sqlite_name

    # Sort entries canonically so IDs and SQLite B-tree layout are 100% deterministic
    sorted_entries = sorted(entries, key=canonical_entry_sort_key)

    conn = create_database(sqlite_path)
    try:
        entries_by_key: dict[str, list[tuple[int, str]]] = {}
        entry_rows: list[tuple[Any, ...]] = []
        sense_rows: list[tuple[Any, ...]] = []
        lookup_rows: list[tuple[Any, ...]] = []
        relation_rows: list[tuple[Any, ...]] = []

        # Track per-headword entry_rank deterministically
        rank_counter: dict[str, int] = {}
        seen_lookup_pairs: set[tuple[str, int]] = set()
        sense_id = 0
        relation_id = 0

        for idx, entry in enumerate(sorted_entries, start=1):
            norm_key = entry.normalized_key
            rank_counter[norm_key] = rank_counter.get(norm_key, 0) + 1
            sense_penalty = (20 - min(len(entry.senses), 20)) * 20
            pron_penalty = 0 if entry.pronunciations else 5
            archaic_penalty = (
                600
                if entry.senses
                and all(
                    any(t in {"archaic", "dated", "obsolete", "rare", "dialectal"} for t in s.tags)
                    for s in entry.senses
                )
                else 0
            )
            entry_rank = (
                pos_rank(entry.pos) * 1000
                + archaic_penalty
                + sense_penalty
                + pron_penalty
                + min(rank_counter[norm_key], 19)
            )

            primary_ipa = entry.pronunciations[0]["ipa"] if entry.pronunciations else None
            prons_json = (
                json.dumps(entry.pronunciations, ensure_ascii=False, separators=(",", ":"))
                if len(entry.pronunciations) > 1 or (entry.pronunciations and entry.pronunciations[0].get("tags"))
                else None
            )

            entry_rows.append(
                (
                    idx,
                    entry.headword,
                    norm_key,
                    entry.folded_key,
                    entry.lang_code,
                    entry.pos,
                    entry.etymology_num,
                    primary_ipa,
                    prons_json,
                    entry.etymology,
                    entry.source_ref,
                    entry_rank,
                )
            )
            entries_by_key.setdefault(norm_key, []).append((idx, entry.pos))
            stats.accepted_entries += 1
            if entry.pronunciations:
                stats.accepted_pronunciations += len(entry.pronunciations)

            # Exact lookup key (priority 0)
            exact_pair = (norm_key, idx)
            if exact_pair not in seen_lookup_pairs:
                seen_lookup_pairs.add(exact_pair)
                lookup_rows.append((norm_key, "exact", idx, None, 0))

            # Folded lookup key when different (priority 1)
            if entry.folded_key and entry.folded_key != norm_key:
                folded_pair = (entry.folded_key, idx)
                if folded_pair not in seen_lookup_pairs:
                    seen_lookup_pairs.add(folded_pair)
                    lookup_rows.append((entry.folded_key, "folded", idx, f"spelling of {entry.headword}", 1))

            # Direct inflected forms listed on this entry (priority 2)
            for form_key, form_label in sorted(entry.forms, key=lambda x: (x[0], x[1] or "")):
                form_pair = (form_key, idx)
                if form_pair not in seen_lookup_pairs:
                    seen_lookup_pairs.add(form_pair)
                    lookup_rows.append((form_key, "form", idx, form_label, 2))
                    stats.accepted_forms += 1
                form_folded = fold_lookup_key(form_key)
                if form_folded and form_folded != form_key:
                    ff_pair = (form_folded, idx)
                    if ff_pair not in seen_lookup_pairs:
                        seen_lookup_pairs.add(ff_pair)
                        lookup_rows.append((form_folded, "form", idx, form_label, 2))

            # Ordered senses
            for s_order, s in enumerate(entry.senses, start=1):
                sense_id += 1
                tags_json = json.dumps(s.tags, ensure_ascii=False, separators=(",", ":")) if s.tags else None
                examples_json = (
                    json.dumps(s.examples, ensure_ascii=False, separators=(",", ":")) if s.examples else None
                )
                synonyms_json = (
                    json.dumps(s.synonyms, ensure_ascii=False, separators=(",", ":")) if s.synonyms else None
                )
                sense_rows.append(
                    (
                        sense_id,
                        idx,
                        s_order,
                        s.gloss,
                        tags_json,
                        examples_json,
                        synonyms_json,
                        s.source_sense_ref,
                    )
                )
                stats.accepted_senses += 1
                stats.accepted_examples += len(s.examples)

            # Entry-level relations
            for r_order, (rel_type, target_word) in enumerate(entry.relations, start=1):
                relation_id += 1
                relation_rows.append((relation_id, idx, rel_type, target_word, r_order))
                stats.accepted_relations += 1

        # Resolve deferred redirects safely with depth limit and cycle detection
        resolved = resolve_redirects(entries_by_key, redirects, stats, max_depth=max_redirect_depth)
        for l_key, kind, target_id, label, priority in resolved:
            pair = (l_key, target_id)
            if pair not in seen_lookup_pairs:
                seen_lookup_pairs.add(pair)
                lookup_rows.append((l_key, kind, target_id, label, priority))

        # Canonical sort of lookup_rows before assigning deterministic IDs
        lookup_rows.sort(key=lambda r: (r[0], r[4], r[2], r[1], r[3] or ""))
        numbered_lookup_rows = [
            (lid, row[0], row[1], row[2], row[3], row[4])
            for lid, row in enumerate(lookup_rows, start=1)
        ]
        stats.accepted_lookup_keys = len(numbered_lookup_rows)

        conn.executemany(
            """
            INSERT INTO entries(
                id, headword, normalized_key, folded_key, lang_code, pos, etymology_num,
                pronunciation, pronunciations_json, etymology, source_ref, entry_rank
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
            """,
            entry_rows,
        )
        conn.executemany(
            """
            INSERT INTO senses(
                id, entry_id, sense_order, gloss, tags_json, examples_json, synonyms_json, source_sense_ref
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
            """,
            sense_rows,
        )
        conn.executemany(
            """
            INSERT INTO lookup_index(id, lookup_key, key_kind, entry_id, match_label, priority)
            VALUES (?, ?, ?, ?, ?, ?);
            """,
            numbered_lookup_rows,
        )
        conn.executemany(
            """
            INSERT INTO entry_relations(id, entry_id, relation_type, target_word, relation_order)
            VALUES (?, ?, ?, ?, ?);
            """,
            relation_rows,
        )

        write_edition_meta(
            conn,
            {
                "schema_version": str(SCHEMA_VERSION),
                "edition_id": provenance.edition_id,
                "display_name": provenance.display_name,
                "language": provenance.language,
                "language_name": provenance.language_name,
                "source_name": provenance.source_name,
                "source_url": provenance.source_url,
                "dump_date": provenance.dump_date,
                "extracted_date": provenance.extracted_date,
                "extractor": provenance.extractor,
                "extractor_version": provenance.extractor_version,
                "source_sha256": provenance.source_sha256,
                "license_spdx": provenance.license_spdx,
                "license_name": provenance.license_name,
                "license_url": provenance.license_url,
                "required_notice": provenance.required_notice,
                "entry_count": str(stats.accepted_entries),
                "sense_count": str(stats.accepted_senses),
                "lookup_key_count": str(stats.accepted_lookup_keys),
                "tool_version": TOOL_VERSION,
            },
        )
        finalize_database(conn)
    finally:
        conn.close()

    uncompressed_size = sqlite_path.stat().st_size
    uncompressed_sha256 = sha256_file(sqlite_path)

    storage: dict[str, Any] = {
        "schemaVersion": SCHEMA_VERSION,
        "sqliteFile": sqlite_name,
        "uncompressedSizeBytes": uncompressed_size,
        "uncompressedSha256": uncompressed_sha256,
        "pageSize": 4096,
    }

    if package_gzip:
        gz_name = f"{sqlite_name}.gz"
        gz_path = output_dir / gz_name
        compress_deterministic_gzip(sqlite_path, gz_path)
        gz_size = gz_path.stat().st_size
        gz_sha256 = sha256_file(gz_path)
        storage["compression"] = "gzip"
        storage["compressedSizeBytes"] = gz_size
        storage["compressedSha256"] = gz_sha256
        if gz_size > chunk_size_bytes:
            chunks = split_file_into_chunks(gz_path, chunk_size_bytes)
            gz_path.unlink()
            storage["chunks"] = chunks
        else:
            storage["compressedFile"] = gz_name
            storage["chunks"] = [{"file": gz_name, "sizeBytes": gz_size, "sha256": gz_sha256}]
    else:
        storage["compression"] = "none"

    credits_file = "CREDITS.md"
    license_file = "LICENSE.txt"
    _write_credits_and_license(
        output_dir=output_dir,
        provenance=provenance,
        stats=stats,
        credits_file=credits_file,
        license_file=license_file,
        license_full_text=license_full_text,
    )

    manifest = {
        "formatVersion": MANIFEST_FORMAT_VERSION,
        "editionId": provenance.edition_id,
        "displayName": provenance.display_name,
        "language": provenance.language,
        "languageName": provenance.language_name,
        "source": {
            "name": provenance.source_name,
            "url": provenance.source_url,
            "dumpDate": provenance.dump_date,
            "extractedDate": provenance.extracted_date,
            "extractor": provenance.extractor,
            "extractorVersion": provenance.extractor_version,
            "sourceSha256": provenance.source_sha256,
            "sourceSizeBytes": provenance.source_size_bytes,
            "filteringRules": provenance.filtering_rules,
        },
        "license": {
            "spdx": provenance.license_spdx,
            "name": provenance.license_name,
            "url": provenance.license_url,
            "shareAlike": provenance.share_alike,
            "noticesFile": credits_file,
            "licenseFile": license_file,
            "summary": provenance.license_summary,
        },
        "attribution": {
            "requiredNotice": provenance.required_notice,
            "contributors": provenance.contributors,
            "extractorCredit": provenance.extractor_credit,
            "citation": provenance.citation,
        },
        "storage": storage,
        "counts": {
            "inputRecords": stats.total_input_records,
            "entries": stats.accepted_entries,
            "senses": stats.accepted_senses,
            "lookupKeys": stats.accepted_lookup_keys,
            "pronunciations": stats.accepted_pronunciations,
            "examples": stats.accepted_examples,
            "relations": stats.accepted_relations,
            "forms": stats.accepted_forms,
            "resolvedRedirects": stats.resolved_redirects,
            "excludedQuotations": stats.excluded_quotations,
            "rejectedTotal": stats.rejected_total,
            "rejectedByReason": dict(sorted(stats.rejected_by_reason.items())),
        },
        "build": {
            "toolVersion": TOOL_VERSION,
            "builtDeterministically": True,
            "maxLineBytes": max_line_bytes,
            "maxRedirectDepth": max_redirect_depth,
            "excludedQuotationExamples": True,
        },
    }

    manifest_path = output_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return manifest


def compress_deterministic_gzip(src: Path, dst: Path) -> None:
    """Write a deterministic gzip stream (mtime=0, empty filename header)."""
    with src.open("rb") as fin, dst.open("wb") as raw_out:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw_out, compresslevel=9, mtime=0) as gz_out:
            while True:
                buf = fin.read(1024 * 1024)
                if not buf:
                    break
                gz_out.write(buf)


def split_file_into_chunks(src: Path, chunk_size_bytes: int) -> list[dict[str, Any]]:
    """Split a compressed archive into deterministic <= chunk_size_bytes parts."""
    chunks: list[dict[str, Any]] = []
    part_idx = 0
    with src.open("rb") as fin:
        while True:
            data = fin.read(chunk_size_bytes)
            if not data:
                break
            part_name = f"{src.name}.part{part_idx:02d}"
            part_path = src.parent / part_name
            part_path.write_bytes(data)
            chunks.append(
                {
                    "file": part_name,
                    "sizeBytes": len(data),
                    "sha256": hashlib.sha256(data).hexdigest(),
                }
            )
            part_idx += 1
    return chunks


def checked_sha256(path: Path, expected: str | None) -> str:
    """Hash a source file, and refuse it when it is not the file that the caller expects."""
    actual = sha256_file(path)
    if expected and expected.strip().lower() != actual:
        raise ValueError(f"The checksum of {path.name} is {actual}, not {expected}.")
    return actual


def unpack_packaged_edition(package_dir: Path, destination_sqlite: Path, max_bytes: int = MAX_UNPACKED_BYTES) -> Path:
    """Verify manifest checksums and unpack single or chunked gzipped SQLite edition.

    A package may come from someone else, so its file names must stay in its own folder and its size is limited.
    """
    manifest = json.loads((package_dir / "manifest.json").read_text(encoding="utf-8"))
    storage = manifest["storage"]
    chunks = storage.get("chunks") or []
    if not chunks:
        raise ValueError("Manifest contains no packaged chunks.")

    for chunk in chunks:
        name = chunk["file"]
        if not name or name in {".", ".."} or any(mark in name for mark in "/\\:"):
            raise ValueError(f"Invalid chunk file name: {name!r}")

    combined_hash = hashlib.sha256()
    compressed_tmp = destination_sqlite.with_suffix(".sqlite.gz.tmp")
    sqlite_tmp = destination_sqlite.with_suffix(".sqlite.tmp")
    destination_sqlite.parent.mkdir(parents=True, exist_ok=True)
    try:
        with compressed_tmp.open("wb") as fout:
            for chunk in chunks:
                data = (package_dir / chunk["file"]).read_bytes()
                if hashlib.sha256(data).hexdigest() != chunk["sha256"]:
                    raise ValueError(f"Chunk checksum mismatch for {chunk['file']}")
                fout.write(data)
                combined_hash.update(data)
        if combined_hash.hexdigest() != storage["compressedSha256"]:
            raise ValueError("Combined compressed archive checksum mismatch.")

        uncompressed_hash = hashlib.sha256()
        written = 0
        with gzip.open(compressed_tmp, "rb") as gz_in, sqlite_tmp.open("wb") as sqlite_out:
            while block := gz_in.read(1024 * 1024):
                written += len(block)
                if written > max_bytes:
                    raise ValueError(f"The unpacked dictionary is too large: more than {max_bytes} bytes.")
                sqlite_out.write(block)
                uncompressed_hash.update(block)
        if uncompressed_hash.hexdigest() != storage["uncompressedSha256"]:
            raise ValueError("Uncompressed SQLite checksum mismatch.")
        sqlite_tmp.replace(destination_sqlite)
    finally:
        compressed_tmp.unlink(missing_ok=True)
        sqlite_tmp.unlink(missing_ok=True)

    return destination_sqlite


def verify_sqlite_integrity(db_path: Path, expected_manifest: dict[str, Any] | None = None) -> dict[str, Any]:
    """Run structural, schema, integrity, and invariant checks on a built SQLite edition."""
    conn = sqlite3.connect(f"file:{db_path.resolve().as_posix()}?mode=ro", uri=True)
    try:
        quick_check = conn.execute("PRAGMA quick_check;").fetchone()[0]
        if quick_check != "ok":
            raise AssertionError(f"SQLite quick_check failed: {quick_check}")
        fk_errors = conn.execute("PRAGMA foreign_key_check;").fetchall()
        if fk_errors:
            raise AssertionError(f"Foreign key violations: {fk_errors[:5]}")
        user_version = conn.execute("PRAGMA user_version;").fetchone()[0]
        if user_version != SCHEMA_VERSION:
            raise AssertionError(f"Unexpected user_version {user_version}, expected {SCHEMA_VERSION}")

        # Verify zero entries without senses
        empty_entries = conn.execute(
            "SELECT COUNT(*) FROM entries e WHERE NOT EXISTS (SELECT 1 FROM senses s WHERE s.entry_id = e.id);"
        ).fetchone()[0]
        if empty_entries != 0:
            raise AssertionError(f"Found {empty_entries} entries with zero senses")

        # Verify zero dangling lookup_index rows (every lookup points to an entry with >= 1 sense)
        dangling_lookups = conn.execute(
            """
            SELECT COUNT(*) FROM lookup_index li
            WHERE NOT EXISTS (SELECT 1 FROM senses s WHERE s.entry_id = li.entry_id);
            """
        ).fetchone()[0]
        if dangling_lookups != 0:
            raise AssertionError(f"Found {dangling_lookups} lookup rows with no target sense")

        # Verify zero empty/markup-only glosses
        bad_glosses = conn.execute(
            "SELECT COUNT(*) FROM senses WHERE trim(gloss) = '' OR gloss LIKE '%{{%' OR gloss LIKE '%[[%';"
        ).fetchone()[0]
        if bad_glosses != 0:
            raise AssertionError(f"Found {bad_glosses} empty or raw-markup glosses")

        counts = {
            "entries": conn.execute("SELECT COUNT(*) FROM entries;").fetchone()[0],
            "senses": conn.execute("SELECT COUNT(*) FROM senses;").fetchone()[0],
            "lookupKeys": conn.execute("SELECT COUNT(*) FROM lookup_index;").fetchone()[0],
            "relations": conn.execute("SELECT COUNT(*) FROM entry_relations;").fetchone()[0],
        }
        if expected_manifest:
            for k in ("entries", "senses", "lookupKeys", "relations"):
                if counts[k] != expected_manifest["counts"][k]:
                    raise AssertionError(f"Count mismatch for {k}: db={counts[k]} vs manifest={expected_manifest['counts'][k]}")
        return {"quickCheck": quick_check, "userVersion": user_version, "counts": counts}
    finally:
        conn.close()


def _write_credits_and_license(
    *,
    output_dir: Path,
    provenance: SourceProvenance,
    stats: BuildStats,
    credits_file: str,
    license_file: str,
    license_full_text: str | None,
) -> None:
    rules_md = "\n".join(f"- {rule}" for rule in provenance.filtering_rules)
    credits_md = f"""# Offline Dictionary Credits & Attribution

- **Edition:** {provenance.display_name} (`{provenance.edition_id}`)
- **Language:** {provenance.language_name} (`{provenance.language}`)
- **Source:** {provenance.source_name}
- **Source URL:** {provenance.source_url}
- **Source dump date:** {provenance.dump_date}
- **Extraction / release date:** {provenance.extracted_date}
- **Extractor:** {provenance.extractor} ({provenance.extractor_version})
- **Source SHA-256:** `{provenance.source_sha256}`
- **License:** {provenance.license_name} (`{provenance.license_spdx}`) — {provenance.license_url}

## Required Attribution

{provenance.required_notice}

- **Contributors:** {provenance.contributors}
- **Extractor / Tooling:** {provenance.extractor_credit}
- **Citation:** {provenance.citation}

## Documented Changes Made for Nibble

{rules_md}

## Counts

- Entries: {stats.accepted_entries:,}
- Senses: {stats.accepted_senses:,}
- Indexed lookup keys: {stats.accepted_lookup_keys:,}
- Excluded third-party quotation examples: {stats.excluded_quotations:,}
- Rejected input records: {stats.rejected_total:,}

See `{license_file}` in this same directory for the offline license terms.
"""
    (output_dir / credits_file).write_text(credits_md, encoding="utf-8")

    default_license = CC_BY_SA_4_0_SUMMARY if provenance.share_alike else CC_BY_4_0_OEWN_SUMMARY
    (output_dir / license_file).write_text((license_full_text or default_license).strip() + "\n", encoding="utf-8")

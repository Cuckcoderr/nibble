"""Command-line entry point for building, verifying, and benchmarking dictionary editions."""

from __future__ import annotations

import argparse
import json
from pathlib import Path

from .builder import (
    DEFAULT_CHUNK_SIZE_BYTES,
    build_sqlite_edition,
    checked_sha256,
    unpack_packaged_edition,
    verify_sqlite_integrity,
)
from .coverage import benchmark_latency_and_memory, evaluate_corpus, evaluate_quality_cases
from .kaikki import parse_kaikki_stream
from .model import BuildStats, SourceProvenance
from .normalize import DEFAULT_MAX_LINE_BYTES, DEFAULT_MAX_REDIRECT_DEPTH, MAX_SENSES_PER_ENTRY
from .oewn import parse_oewn_xml


def _cmd_build_kaikki(args: argparse.Namespace) -> None:
    src = Path(args.input)
    out = Path(args.output)
    stats = BuildStats()
    source_sha = checked_sha256(src, args.source_sha256)
    source_size = src.stat().st_size

    is_compact = args.profile == "compact"
    max_senses = args.max_senses if args.max_senses is not None else (8 if is_compact else MAX_SENSES_PER_ENTRY)
    max_etymology_chars = 180 if is_compact else 400
    max_examples_per_sense = 2 if is_compact else 3

    entries, redirects = parse_kaikki_stream(
        src,
        stats,
        profile=args.profile,
        max_line_bytes=args.max_line_bytes,
        max_records=args.max_records,
        max_senses_per_entry=max_senses,
        include_etymology=not args.no_etymology,
        include_examples=not args.no_examples,
        include_relations=not args.no_relations,
        max_etymology_chars=max_etymology_chars,
        max_examples_per_sense=max_examples_per_sense,
        keep_source_sense_ref=not is_compact,
    )

    profile_desc = {
        "full": "retain all valid English entries with usable glosses and resolved inflections/redirects.",
        "core": "retain broad reading vocabulary across open- and closed-class POS, contractions, 2-3 word phrases, and well-attested proper nouns; exclude obsolete-only/misspelling/eye-dialect stubs.",
        "compact": "mobile-bundled reading edition retaining all closed-class words and contractions, high-signal single-word open-class lemmas (IPA pronunciation, >=2 senses, or editor examples), concise 2-3 word idioms/phrases, and major proper nouns, plus resolved inflection/redirect links.",
    }[args.profile]

    filtering_rules = [
        "Filter to lang_code == 'en' (English entries only).",
        f"Profile '{args.profile}': {profile_desc}",
        f"Enforce bounded streaming line limit ({args.max_line_bytes} bytes per JSONL line).",
        f"Resolve page redirects and form-of/alt-of chains with max depth {args.max_redirect_depth} and explicit cycle detection; preserve contraction glosses intact; emit redirects only when terminating at a sense-bearing entry.",
        "Strip wiki templates, links, and HTML tags; reject markup-only or empty glosses.",
        "Exclude third-party quotations and untyped examples (require type=='example' with no bibliographic ref/author/title/isbn/url fields); keep only concise editor-written usage examples.",
        f"Cap senses at {max_senses} per entry and normalize lookup keys (NFC, lowercase, straight apostrophes/hyphens, diacritic folding).",
    ]

    edition_id = args.edition_id or f"en-wiktionary-{args.profile}-{args.dump_date}"
    display_name = args.display_name or {
        "compact": "English (Wiktionary Compact)",
        "core": "English (Wiktionary Core)",
        "full": "English (Wiktionary Full)",
    }[args.profile]

    provenance = SourceProvenance(
        edition_id=edition_id,
        display_name=display_name,
        language="en",
        language_name="English",
        source_name="Kaikki English-language Wiktionary Extract",
        source_url=args.source_url,
        dump_date=args.dump_date,
        extracted_date=args.extracted_date,
        extractor="wiktextract",
        extractor_version=args.extractor_version,
        source_sha256=source_sha,
        source_size_bytes=source_size,
        filtering_rules=filtering_rules,
        license_spdx="CC-BY-SA-4.0",
        license_name="Creative Commons Attribution-ShareAlike 4.0 International",
        license_url="https://creativecommons.org/licenses/by-sa/4.0/",
        share_alike=True,
        required_notice=(
            "Adapted from English Wiktionary (CC BY-SA 4.0) via Kaikki.org / Wiktextract. "
            "Original entries by Wiktionary contributors; adapted edition distributed under CC BY-SA 4.0."
        ),
        contributors="English Wiktionary contributors (https://en.wiktionary.org/wiki/Wiktionary:Copyrights)",
        extractor_credit="Kaikki.org / Wiktextract by Tatu Ylonen (https://github.com/tatuylonen/wiktextract)",
        citation=(
            "Tatu Ylonen (2022). Wiktextract: Wiktionary as Machine-Readable Structured Data. "
            "LREC 2022, pp. 1317-1325. https://kaikki.org/dictionary/"
        ),
        license_summary=(
            "Adapted Wiktionary text licensed under CC BY-SA 4.0. Keep attribution, change summary, "
            "entry source references, and share-alike license notice offline with the edition."
        ),
    )

    license_text = Path(args.license_file).read_text(encoding="utf-8") if args.license_file else None
    manifest = build_sqlite_edition(
        entries,
        redirects,
        provenance,
        stats,
        out,
        max_line_bytes=args.max_line_bytes,
        max_redirect_depth=args.max_redirect_depth,
        package_gzip=not args.no_gzip,
        chunk_size_bytes=args.chunk_size_bytes,
        license_full_text=license_text,
    )
    if args.drop_uncompressed_sqlite:
        (out / manifest["storage"]["sqliteFile"]).unlink(missing_ok=True)
    print(json.dumps(manifest, indent=2, ensure_ascii=False))


def _cmd_build_oewn(args: argparse.Namespace) -> None:
    src = Path(args.input)
    out = Path(args.output)
    stats = BuildStats()
    source_sha = checked_sha256(src, args.source_sha256)
    source_size = src.stat().st_size

    entries, redirects = parse_oewn_xml(src, stats, max_senses_per_entry=args.max_senses)

    filtering_rules = [
        "Stream Open English Wordnet WN-LMF XML LexicalEntry and Synset records (language='en').",
        "Preserve open-class parts of speech (noun, verb, adjective, adverb), IPA pronunciations with variety tags, irregular inflected forms, definitions, examples, and synset-member synonyms.",
        "Strip markup and reject empty or markup-only definitions.",
        f"Cap senses at {args.max_senses} per entry and index exact, folded, and inflected lookup keys.",
    ]

    edition_id = args.edition_id or f"en-oewn-{args.release_version}"
    display_name = args.display_name or f"English (Open English Wordnet {args.release_version})"

    provenance = SourceProvenance(
        edition_id=edition_id,
        display_name=display_name,
        language="en",
        language_name="English",
        source_name=f"Open English Wordnet {args.release_version}",
        source_url=args.source_url,
        dump_date=args.release_date,
        extracted_date=args.release_date,
        extractor="oewn-xml-streaming-parser",
        extractor_version=args.release_version,
        source_sha256=source_sha,
        source_size_bytes=source_size,
        filtering_rules=filtering_rules,
        license_spdx="CC-BY-4.0",
        license_name="Creative Commons Attribution 4.0 International + Princeton WordNet 3.1 License",
        license_url="https://creativecommons.org/licenses/by/4.0/",
        share_alike=False,
        required_notice=(
            f"Derived from Open English Wordnet {args.release_version} (CC BY 4.0) and Princeton WordNet 3.1 "
            "(WordNet License). Open English Wordnet 2026 Copyright 2026 by the Open English Wordnet team; "
            "WordNet 3.1 Copyright 2011 by Princeton University."
        ),
        contributors="Open English Wordnet Team (2019-2026) and Princeton University WordNet contributors",
        extractor_credit="Read on Mob WN-LMF streaming converter (tools/dictionary/dictbuild/oewn.py)",
        citation=(
            "John P. McCrae, Alexandre Rademaker, Francis Bond, Ewa Rudnicka and Christiane Fellbaum (2019). "
            "English WordNet 2019 - An Open-Source WordNet for English. GWC 2019."
        ),
        license_summary=(
            "Open English Wordnet is licensed under CC BY 4.0 and incorporates Princeton WordNet 3.1 under "
            "the WordNet License. Keep both attribution and disclaimer notices offline with the edition."
        ),
    )

    license_text = Path(args.license_file).read_text(encoding="utf-8") if args.license_file else None
    manifest = build_sqlite_edition(
        entries,
        redirects,
        provenance,
        stats,
        out,
        package_gzip=not args.no_gzip,
        chunk_size_bytes=args.chunk_size_bytes,
        license_full_text=license_text,
    )
    if args.drop_uncompressed_sqlite:
        (out / manifest["storage"]["sqliteFile"]).unlink(missing_ok=True)
    print(json.dumps(manifest, indent=2, ensure_ascii=False))


def _cmd_verify(args: argparse.Namespace) -> None:
    db_path = Path(args.db)
    manifest = json.loads(Path(args.manifest).read_text(encoding="utf-8")) if args.manifest else None
    result = verify_sqlite_integrity(db_path, manifest)
    print(json.dumps(result, indent=2))


def _cmd_unpack(args: argparse.Namespace) -> None:
    out_sqlite = unpack_packaged_edition(Path(args.package_dir), Path(args.output_sqlite))
    res = verify_sqlite_integrity(out_sqlite, json.loads((Path(args.package_dir) / "manifest.json").read_text(encoding="utf-8")))
    print(json.dumps({"unpacked": str(out_sqlite), "verified": res}, indent=2))


def _cmd_benchmark(args: argparse.Namespace) -> None:
    db_path = Path(args.db)
    corpora_dir = Path(args.corpora_dir)
    dev_res = evaluate_corpus(db_path, corpora_dir / "dev_corpus.json")
    val_res = evaluate_corpus(db_path, corpora_dir / "validation_corpus.json")
    qual_res = evaluate_quality_cases(db_path, corpora_dir / "quality_cases.json")
    cases = json.loads((corpora_dir / "quality_cases.json").read_text(encoding="utf-8"))["cases"]
    sample_queries = [c["query"] for c in cases[:100]]
    perf_res = benchmark_latency_and_memory(db_path, sample_queries)

    report = {
        "dbPath": str(db_path),
        "dbSizeBytes": db_path.stat().st_size,
        "devCorpus": dev_res,
        "validationCorpus": val_res,
        "quality200": qual_res,
        "performance": perf_res,
    }
    if args.output_json:
        Path(args.output_json).write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2, ensure_ascii=False))


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(prog="dictbuild", description="Read on Mob offline dictionary builder")
    sub = parser.add_subparsers(dest="cmd", required=True)

    pk = sub.add_parser("build-kaikki", help="Build SQLite edition from pinned Kaikki Wiktionary JSONL(.gz)")
    pk.add_argument("--input", required=True)
    pk.add_argument("--output", required=True)
    pk.add_argument("--profile", choices=("full", "core", "compact"), default="compact")
    pk.add_argument("--edition-id", default=None)
    pk.add_argument("--display-name", default=None)
    pk.add_argument("--source-url", default="https://kaikki.org/dictionary/English/kaikki.org-dictionary-English.jsonl.gz")
    pk.add_argument("--dump-date", default="2026-10-01")
    pk.add_argument("--extracted-date", default="2026-10-30")
    pk.add_argument("--extractor-version", default="wiktextract@19f9a30 / wikitextprocessor@6f96ddf")
    pk.add_argument("--source-sha256", default=None)
    pk.add_argument("--max-line-bytes", type=int, default=DEFAULT_MAX_LINE_BYTES)
    pk.add_argument("--max-redirect-depth", type=int, default=DEFAULT_MAX_REDIRECT_DEPTH)
    pk.add_argument("--max-records", type=int, default=None)
    pk.add_argument("--max-senses", type=int, default=None)
    pk.add_argument("--no-etymology", action="store_true")
    pk.add_argument("--no-examples", action="store_true")
    pk.add_argument("--no-relations", action="store_true")
    pk.add_argument("--no-gzip", action="store_true")
    pk.add_argument("--drop-uncompressed-sqlite", action="store_true")
    pk.add_argument("--chunk-size-bytes", type=int, default=DEFAULT_CHUNK_SIZE_BYTES)
    pk.add_argument("--license-file", default=None)
    pk.set_defaults(func=_cmd_build_kaikki)

    po = sub.add_parser("build-oewn", help="Build SQLite edition from pinned Open English Wordnet XML(.gz)")
    po.add_argument("--input", required=True)
    po.add_argument("--output", required=True)
    po.add_argument("--edition-id", default=None)
    po.add_argument("--display-name", default=None)
    po.add_argument("--source-url", default="https://github.com/globalwordnet/english-wordnet/releases/download/2026-edition/english-wordnet-2026.xml.gz")
    po.add_argument("--release-version", default="2026")
    po.add_argument("--release-date", default="2026-12-11")
    po.add_argument("--source-sha256", default=None)
    po.add_argument("--max-senses", type=int, default=MAX_SENSES_PER_ENTRY)
    po.add_argument("--no-gzip", action="store_true")
    po.add_argument("--drop-uncompressed-sqlite", action="store_true")
    po.add_argument("--chunk-size-bytes", type=int, default=DEFAULT_CHUNK_SIZE_BYTES)
    po.add_argument("--license-file", default=None)
    po.set_defaults(func=_cmd_build_oewn)

    pv = sub.add_parser("verify", help="Verify SQLite schema, invariants, and manifest counts")
    pv.add_argument("--db", required=True)
    pv.add_argument("--manifest", default=None)
    pv.set_defaults(func=_cmd_verify)

    pu = sub.add_parser("unpack", help="Verify and unpack single or chunked gzip edition")
    pu.add_argument("--package-dir", required=True)
    pu.add_argument("--output-sqlite", required=True)
    pu.set_defaults(func=_cmd_unpack)

    pb = sub.add_parser("benchmark", help="Run coverage, 200-case quality, and latency benchmarks")
    pb.add_argument("--db", required=True)
    pb.add_argument("--corpora-dir", required=True)
    pb.add_argument("--output-json", default=None)
    pb.set_defaults(func=_cmd_benchmark)

    args = parser.parse_args(argv)
    args.func(args)


if __name__ == "__main__":
    main()

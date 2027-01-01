"""Unit and determinism tests for the Read on Mob offline dictionary builder."""

from __future__ import annotations

import gzip
import json
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parents[1]
if str(TOOLS_DIR) not in sys.path:
    sys.path.insert(0, str(TOOLS_DIR))

from dictbuild.builder import (
    build_sqlite_edition,
    checked_sha256,
    sha256_file,
    unpack_packaged_edition,
    verify_sqlite_integrity,
)
from dictbuild.kaikki import parse_kaikki_stream
from dictbuild.model import BuildStats, SourceProvenance
from dictbuild.normalize import clean_plain_text, fold_lookup_key, normalize_lookup_key
from dictbuild.oewn import parse_oewn_xml
from dictbuild.schema import ReadOnlyDictionary

FIXTURES = Path(__file__).resolve().parent / "fixtures"


def _sample_provenance(edition_id: str, share_alike: bool = True) -> SourceProvenance:
    return SourceProvenance(
        edition_id=edition_id,
        display_name="Test Edition",
        language="en",
        language_name="English",
        source_name="Test Fixture",
        source_url="https://example.org/fixture",
        dump_date="2026-10-01",
        extracted_date="2026-10-30",
        extractor="test",
        extractor_version="1.0",
        source_sha256="0" * 64,
        source_size_bytes=1234,
        filtering_rules=["Filter to lang_code == 'en'."],
        license_spdx="CC-BY-SA-4.0" if share_alike else "CC-BY-4.0",
        license_name="Test License",
        license_url="https://creativecommons.org/licenses/by-sa/4.0/",
        share_alike=share_alike,
        required_notice="Test attribution notice.",
        contributors="Test contributors",
        extractor_credit="Test extractor",
        citation="Test citation",
        license_summary="Test summary",
    )


class NormalizationTests(unittest.TestCase):
    def test_lookup_normalization_and_folding(self) -> None:
        self.assertEqual(normalize_lookup_key("  Don’t! "), "don't")
        self.assertEqual(normalize_lookup_key("well–being"), "well-being")
        self.assertEqual(normalize_lookup_key("  in   spite\tof  "), "in spite of")
        self.assertEqual(fold_lookup_key(normalize_lookup_key("Naïve")), "naive")
        self.assertEqual(fold_lookup_key(normalize_lookup_key("well-being")), "well being")

    def test_clean_plain_text_rejects_markup_only(self) -> None:
        self.assertIsNone(clean_plain_text("{{label|en|rare}}", 200))
        self.assertIsNone(clean_plain_text("   <b></b>  ", 200))
        self.assertEqual(clean_plain_text("A [[river|stream]] of <i>water</i>.", 200), "A stream of water.")


class KaikkiConverterTests(unittest.TestCase):
    def test_streaming_conversion_redirects_bounds_and_quotations(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "out"
            stats = BuildStats()
            entries, redirects = parse_kaikki_stream(FIXTURES / "kaikki_mini.jsonl", stats, profile="full")
            manifest = build_sqlite_edition(
                entries,
                redirects,
                _sample_provenance("en-test-kaikki"),
                stats,
                out,
                max_redirect_depth=4,
            )

            db_path = out / manifest["storage"]["sqliteFile"]
            verify_sqlite_integrity(db_path, manifest)

            # Verify rejected categories
            rej = manifest["counts"]["rejectedByReason"]
            self.assertEqual(rej["non_english_lang"], 2)
            self.assertEqual(rej["invalid_json"], 1)
            self.assertEqual(rej["non_object_json"], 1)
            self.assertEqual(rej["markup_only_gloss"], 1)
            self.assertGreaterEqual(rej["redirect_cycle"], 2)  # ping<->pong + selfloop
            self.assertGreaterEqual(rej["redirect_depth_exceeded"], 1)  # deep1..deep5 -> color
            self.assertGreaterEqual(rej["redirect_dangling"], 1)  # ghost -> nonexistent
            self.assertEqual(manifest["counts"]["excludedQuotations"], 1)

            with ReadOnlyDictionary(db_path) as dic:
                # Non-English excluded
                self.assertEqual(dic.lookup("bonjour"), [])
                self.assertEqual(dic.lookup("banque"), [])

                # Homographs kept separate for "bank"
                bank_hits = dic.lookup("bank")
                self.assertEqual(len(bank_hits), 3)
                self.assertEqual([h.pos for h in bank_hits], ["noun", "noun", "verb"])
                # Editor example kept, quotation excluded
                self.assertEqual(
                    bank_hits[0].senses[0]["examples"],
                    ["They sat on the grassy bank watching the boats."],
                )

                # Irregular inflection "went" resolves directly to "go" FIRST (ahead of archaic "gan")
                went_hits = dic.lookup("went")
                self.assertGreaterEqual(len(went_hits), 1)
                self.assertEqual(went_hits[0].headword, "go")
                self.assertIn("past", (went_hits[0].match_label or "").lower())

                # Mixed entry "saw": keeps own noun/verb senses AND links to "see"
                saw_hits = dic.lookup("saw")
                saw_headwords = [h.headword for h in saw_hits]
                self.assertIn("saw", saw_headwords)
                self.assertIn("see", saw_headwords)

                # Hyphenated, curly apostrophe, accented, phrase, archaic, profanity tags, proper noun
                self.assertEqual(dic.lookup("well-being")[0].headword, "well-being")
                self.assertEqual(dic.lookup("well being")[0].headword, "well-being")
                self.assertEqual(dic.lookup("don’t")[0].headword, "don't")
                wasnt_hits = dic.lookup("wasn't")
                self.assertEqual(wasnt_hits[0].headword, "wasn't")
                self.assertIn("was + not", wasnt_hits[0].senses[0]["gloss"].lower())
                self.assertEqual(dic.lookup("naive")[0].headword, "naïve")
                self.assertEqual(dic.lookup("in spite of")[0].headword, "in spite of")
                self.assertIn("archaic", dic.lookup("forsooth")[0].senses[0]["tags"])
                bloody_tags = [t for s in dic.lookup("bloody")[0].senses for t in s["tags"]]
                self.assertIn("vulgar", bloody_tags)
                self.assertEqual(dic.lookup("London")[0].pos, "proper noun")

                # Safe 2-hop redirect resolves; cycle/depth-exceeded/dangling do not
                self.assertEqual(dic.lookup("colour")[0].headword, "color")
                self.assertEqual(dic.lookup("hop1")[0].headword, "color")
                self.assertEqual(dic.lookup("deep1"), [])
                self.assertEqual(dic.lookup("ping"), [])
                self.assertEqual(dic.lookup("selfloop"), [])
                self.assertEqual(dic.lookup("ghost"), [])
                self.assertEqual(dic.lookup("markup_only"), [])

            # Credits and license files emitted offline
            self.assertTrue((out / "CREDITS.md").is_file())
            self.assertTrue((out / "LICENSE.txt").is_file())

    def test_compact_profile_keeps_modern_words_with_obsolete_senses_and_drops_obsolete_only(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "compact_out"
            stats = BuildStats()
            entries, redirects = parse_kaikki_stream(FIXTURES / "kaikki_mini.jsonl", stats, profile="compact")
            manifest = build_sqlite_edition(entries, redirects, _sample_provenance("en-test-compact"), stats, out)
            db_path = out / manifest["storage"]["sqliteFile"]
            verify_sqlite_integrity(db_path, manifest)

            with ReadOnlyDictionary(db_path) as dic:
                self.assertEqual(dic.lookup("careful")[0].headword, "careful")
                self.assertEqual(dic.lookup("wasn't")[0].headword, "wasn't")
                self.assertEqual(dic.lookup("obsoletum"), [])

    def test_oversized_line_is_bounded_and_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "oversized.jsonl"
            big_line = json.dumps({"word": "huge", "lang_code": "en", "pos": "noun", "senses": [{"glosses": ["x" * 5000]}]})
            ok_line = json.dumps({"word": "tiny", "lang_code": "en", "pos": "noun", "senses": [{"glosses": ["Very small."]}]})
            p.write_text(big_line + "\n" + ok_line + "\n", encoding="utf-8")

            stats = BuildStats()
            entries, _ = parse_kaikki_stream(p, stats, profile="full", max_line_bytes=1024)
            self.assertEqual(len(entries), 1)
            self.assertEqual(entries[0].headword, "tiny")
            self.assertEqual(stats.rejected_by_reason["line_too_large"], 1)

    def test_double_build_determinism_and_chunk_reassembly(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out1 = Path(tmp) / "run1"
            out2 = Path(tmp) / "run2"

            stats1 = BuildStats()
            e1, r1 = parse_kaikki_stream(FIXTURES / "kaikki_mini.jsonl", stats1, profile="full")
            m1 = build_sqlite_edition(e1, r1, _sample_provenance("en-det"), stats1, out1, chunk_size_bytes=1500)

            stats2 = BuildStats()
            e2, r2 = parse_kaikki_stream(FIXTURES / "kaikki_mini.jsonl", stats2, profile="full")
            m2 = build_sqlite_edition(e2, r2, _sample_provenance("en-det"), stats2, out2, chunk_size_bytes=1500)

            self.assertEqual(m1["counts"], m2["counts"])
            self.assertEqual(m1["storage"]["uncompressedSha256"], m2["storage"]["uncompressedSha256"])
            self.assertEqual(m1["storage"]["compressedSha256"], m2["storage"]["compressedSha256"])
            self.assertGreater(len(m1["storage"]["chunks"]), 1)

            # Unpack chunked archive and verify exact SQLite byte match
            unpacked = Path(tmp) / "unpacked.sqlite"
            unpack_packaged_edition(out1, unpacked)
            self.assertEqual(sha256_file(unpacked), m1["storage"]["uncompressedSha256"])
            verify_sqlite_integrity(unpacked, m1)

    def test_unpack_refuses_other_folders_and_endless_files(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            package = Path(tmp) / "package"
            stats = BuildStats()
            entries, redirects = parse_kaikki_stream(FIXTURES / "kaikki_mini.jsonl", stats, profile="full")
            manifest = build_sqlite_edition(entries, redirects, _sample_provenance("en-safe"), stats, package)
            target = Path(tmp) / "unpacked.sqlite"
            size = manifest["storage"]["uncompressedSizeBytes"]
            with self.assertRaisesRegex(ValueError, "too large"):
                unpack_packaged_edition(package, target, max_bytes=size - 1)
            self.assertEqual([p.name for p in Path(tmp).iterdir()], ["package"])
            unpack_packaged_edition(package, target, max_bytes=size)

            chunk = manifest["storage"]["chunks"][0]
            outside = Path(tmp) / "outside.gz"
            outside.write_bytes((package / chunk["file"]).read_bytes())
            for name in ("../outside.gz", str(outside), "..\\outside.gz", "", ".."):
                chunk["file"] = name
                (package / "manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "file name"):
                    unpack_packaged_edition(package, target)

    def test_a_given_checksum_must_match_the_file(self) -> None:
        source = FIXTURES / "kaikki_mini.jsonl"
        actual = sha256_file(source)
        self.assertEqual(checked_sha256(source, None), actual)
        self.assertEqual(checked_sha256(source, actual.upper()), actual)
        with self.assertRaisesRegex(ValueError, "checksum"):
            checked_sha256(source, "0" * 64)


class OewnConverterTests(unittest.TestCase):
    def test_oewn_streaming_conversion_into_shared_schema(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "oewn_out"
            stats = BuildStats()
            entries, redirects = parse_oewn_xml(FIXTURES / "oewn_mini.xml", stats)
            manifest = build_sqlite_edition(
                entries,
                redirects,
                _sample_provenance("en-test-oewn", share_alike=False),
                stats,
                out,
            )
            db_path = out / manifest["storage"]["sqliteFile"]
            verify_sqlite_integrity(db_path, manifest)

            with ReadOnlyDictionary(db_path) as dic:
                bank = dic.lookup("bank")
                self.assertEqual(len(bank), 1)
                self.assertEqual(len(bank[0].senses), 2)
                self.assertEqual(bank[0].pronunciation, "/bæŋk/")
                self.assertIn("shore", bank[0].senses[0]["synonyms"])

                went = dic.lookup("went")
                self.assertEqual(len(went), 1)
                self.assertEqual(went[0].headword, "go")

                wb = dic.lookup("well being")
                self.assertEqual(wb[0].headword, "well-being")

    def test_refuses_entities_and_endless_archives_but_not_a_doctype(self) -> None:
        plain = (FIXTURES / "oewn_mini.xml").read_text(encoding="utf-8")
        start = plain.index("<LexicalResource")
        doctype = '<!DOCTYPE LexicalResource SYSTEM "http://example.org/WN-LMF.dtd">\n'
        entity = '<!DOCTYPE LexicalResource [<!ENTITY a "aaaa">]>\n'
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "wordnet.xml"
            source.write_text(plain[:start] + doctype + plain[start:], encoding="utf-8")
            entries, _ = parse_oewn_xml(source, BuildStats())
            self.assertTrue(entries)
            source.write_text(plain[:start] + entity + plain[start:], encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "entities"):
                parse_oewn_xml(source, BuildStats())
            packed = Path(tmp) / "wordnet.xml.gz"
            packed.write_bytes(gzip.compress(plain.encode()))
            self.assertTrue(parse_oewn_xml(packed, BuildStats())[0])
            with self.assertRaisesRegex(ValueError, "too large"):
                parse_oewn_xml(packed, BuildStats(), max_bytes=1000)


if __name__ == "__main__":
    unittest.main()

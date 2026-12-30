"""Read-only SQLite schema, writer helpers, and reference lookup queries."""

from __future__ import annotations

import json
import sqlite3
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from . import SCHEMA_VERSION
from .normalize import fold_lookup_key, normalize_lookup_key

SCHEMA_DDL = """
CREATE TABLE edition_meta (
    key TEXT PRIMARY KEY NOT NULL,
    value TEXT NOT NULL
);

CREATE TABLE entries (
    id INTEGER PRIMARY KEY NOT NULL,
    headword TEXT NOT NULL,
    normalized_key TEXT NOT NULL,
    folded_key TEXT NOT NULL,
    lang_code TEXT NOT NULL,
    pos TEXT NOT NULL,
    etymology_num INTEGER NOT NULL DEFAULT 1,
    pronunciation TEXT,
    pronunciations_json TEXT,
    etymology TEXT,
    source_ref TEXT NOT NULL,
    entry_rank INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE senses (
    id INTEGER PRIMARY KEY NOT NULL,
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    sense_order INTEGER NOT NULL,
    gloss TEXT NOT NULL,
    tags_json TEXT,
    examples_json TEXT,
    synonyms_json TEXT,
    source_sense_ref TEXT
);

CREATE TABLE lookup_index (
    id INTEGER PRIMARY KEY NOT NULL,
    lookup_key TEXT NOT NULL,
    key_kind TEXT NOT NULL,
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    match_label TEXT,
    priority INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE entry_relations (
    id INTEGER PRIMARY KEY NOT NULL,
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    relation_type TEXT NOT NULL,
    target_word TEXT NOT NULL,
    relation_order INTEGER NOT NULL DEFAULT 0
);
"""

INDEX_DDL = """
CREATE INDEX idx_lookup_key_priority ON lookup_index(lookup_key, priority, entry_id);
CREATE INDEX idx_entries_normalized_key ON entries(normalized_key);
CREATE INDEX idx_senses_entry_order ON senses(entry_id, sense_order);
CREATE INDEX idx_relations_entry_type ON entry_relations(entry_id, relation_type, relation_order);
"""


def create_database(db_path: Path) -> sqlite3.Connection:
    """Create a fresh SQLite database configured for compact, Android-compatible read-only use."""
    if db_path.exists():
        db_path.unlink()
    db_path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(db_path))
    conn.execute("PRAGMA page_size = 4096;")
    conn.execute("PRAGMA encoding = 'UTF-8';")
    conn.execute("PRAGMA journal_mode = OFF;")
    conn.execute("PRAGMA synchronous = OFF;")
    conn.execute("PRAGMA temp_store = MEMORY;")
    conn.execute("PRAGMA foreign_keys = ON;")
    conn.execute(f"PRAGMA user_version = {SCHEMA_VERSION};")
    conn.executescript(SCHEMA_DDL)
    return conn


def finalize_database(conn: sqlite3.Connection) -> None:
    """Create covering indexes, run ANALYZE, and compact via VACUUM for deterministic size."""
    conn.executescript(INDEX_DDL)
    conn.commit()
    conn.execute("ANALYZE;")
    conn.commit()
    # Set journal_mode=DELETE before VACUUM so no -wal/-shm sidecar files exist.
    conn.execute("PRAGMA journal_mode = DELETE;")
    conn.execute("VACUUM;")
    conn.commit()


def write_edition_meta(conn: sqlite3.Connection, meta: dict[str, str]) -> None:
    """Persist sorted key-value metadata inside the SQLite file."""
    rows = [(str(k), str(v)) for k, v in sorted(meta.items())]
    conn.executemany("INSERT OR REPLACE INTO edition_meta(key, value) VALUES (?, ?);", rows)
    conn.commit()


@dataclass(frozen=True)
class LookupHit:
    entry_id: int
    headword: str
    lang_code: str
    pos: str
    etymology_num: int
    pronunciation: str | None
    pronunciations: list[dict[str, Any]]
    etymology: str | None
    source_ref: str
    key_kind: str
    match_label: str | None
    priority: int
    senses: list[dict[str, Any]]
    relations: list[dict[str, str]]


class ReadOnlyDictionary:
    """Reference read-only query client demonstrating the exact contract for Android stage 2.2."""

    def __init__(self, db_path: Path) -> None:
        uri = f"file:{db_path.resolve().as_posix()}?mode=ro"
        self.conn = sqlite3.connect(uri, uri=True)
        self.conn.row_factory = sqlite3.Row

    def close(self) -> None:
        self.conn.close()

    def __enter__(self) -> "ReadOnlyDictionary":
        return self

    def __exit__(self, *args: object) -> None:
        self.close()

    def meta(self) -> dict[str, str]:
        return {r["key"]: r["value"] for r in self.conn.execute("SELECT key, value FROM edition_meta ORDER BY key")}

    def lookup(self, raw_query: str, limit: int = 12, allow_stem_fallback: bool = True) -> list[LookupHit]:
        """Look up a word or phrase with exact -> folded -> verified English fallback stem order."""
        norm = normalize_lookup_key(raw_query)
        if not norm:
            return []

        rows = self._query_key(norm, limit)
        if not rows:
            folded = fold_lookup_key(norm)
            if folded and folded != norm:
                rows = self._query_key(folded, limit)

        # Try English orthographic fallback stems only when direct/indexed form lookup misses
        if not rows and allow_stem_fallback and " " not in norm and len(norm) >= 4:
            for stem, label in _english_fallback_stems(norm):
                candidate_rows = self._query_key_exact_only(stem, limit)
                if candidate_rows:
                    rows = [
                        {**dict(r), "key_kind": "stem_fallback", "match_label": f"{label} of {r['headword']}", "priority": 4}
                        for r in candidate_rows
                    ]
                    break

        if not rows:
            return []

        # Deduplicate by entry_id keeping best priority row
        best_by_entry: dict[int, dict[str, Any]] = {}
        ordered_ids: list[int] = []
        for r in rows:
            d = dict(r)
            eid = d["id"]
            if eid not in best_by_entry:
                best_by_entry[eid] = d
                ordered_ids.append(eid)

        placeholders = ",".join("?" for _ in ordered_ids)
        senses_by_entry: dict[int, list[dict[str, Any]]] = {eid: [] for eid in ordered_ids}
        for sr in self.conn.execute(
            f"""
            SELECT entry_id, sense_order, gloss, tags_json, examples_json, synonyms_json, source_sense_ref
            FROM senses
            WHERE entry_id IN ({placeholders})
            ORDER BY entry_id ASC, sense_order ASC
            """,
            ordered_ids,
        ):
            senses_by_entry[sr["entry_id"]].append(
                {
                    "order": sr["sense_order"],
                    "gloss": sr["gloss"],
                    "tags": json.loads(sr["tags_json"]) if sr["tags_json"] else [],
                    "examples": json.loads(sr["examples_json"]) if sr["examples_json"] else [],
                    "synonyms": json.loads(sr["synonyms_json"]) if sr["synonyms_json"] else [],
                    "source_sense_ref": sr["source_sense_ref"],
                }
            )

        rels_by_entry: dict[int, list[dict[str, str]]] = {eid: [] for eid in ordered_ids}
        for rr in self.conn.execute(
            f"""
            SELECT entry_id, relation_type, target_word
            FROM entry_relations
            WHERE entry_id IN ({placeholders})
            ORDER BY entry_id ASC, relation_type ASC, relation_order ASC
            """,
            ordered_ids,
        ):
            rels_by_entry[rr["entry_id"]].append({"type": rr["relation_type"], "word": rr["target_word"]})

        hits: list[LookupHit] = []
        for eid in ordered_ids:
            d = best_by_entry[eid]
            hits.append(
                LookupHit(
                    entry_id=eid,
                    headword=d["headword"],
                    lang_code=d["lang_code"],
                    pos=d["pos"],
                    etymology_num=d["etymology_num"],
                    pronunciation=d["pronunciation"],
                    pronunciations=json.loads(d["pronunciations_json"]) if d["pronunciations_json"] else [],
                    etymology=d["etymology"],
                    source_ref=d["source_ref"],
                    key_kind=d["key_kind"],
                    match_label=d["match_label"],
                    priority=d["priority"],
                    senses=senses_by_entry[eid],
                    relations=rels_by_entry[eid],
                )
            )
        return hits

    def suggest(self, prefix: str, limit: int = 8) -> list[str]:
        """Prefix suggestions via covering B-tree index on lookup_key."""
        norm = normalize_lookup_key(prefix)
        if not norm:
            return []
        upper = norm[:-1] + chr(ord(norm[-1]) + 1)
        cur = self.conn.execute(
            """
            SELECT DISTINCT e.headword
            FROM lookup_index li
            JOIN entries e ON e.id = li.entry_id
            WHERE li.lookup_key >= ?1 AND li.lookup_key < ?2 AND li.priority <= 1
            ORDER BY li.lookup_key ASC, e.entry_rank ASC
            LIMIT ?3
            """,
            (norm, upper, limit),
        )
        return [r[0] for r in cur.fetchall()]

    def _query_key(self, key: str, limit: int) -> list[sqlite3.Row]:
        return self.conn.execute(
            """
            SELECT li.key_kind, li.match_label, li.priority,
                   e.id, e.headword, e.lang_code, e.pos, e.etymology_num,
                   e.pronunciation, e.pronunciations_json, e.etymology, e.source_ref, e.entry_rank
            FROM lookup_index li
            JOIN entries e ON e.id = li.entry_id
            WHERE li.lookup_key = ?1
            ORDER BY li.priority ASC, e.entry_rank ASC, e.id ASC
            LIMIT ?2
            """,
            (key, limit),
        ).fetchall()

    def _query_key_exact_only(self, key: str, limit: int) -> list[sqlite3.Row]:
        return self.conn.execute(
            """
            SELECT li.key_kind, li.match_label, li.priority,
                   e.id, e.headword, e.lang_code, e.pos, e.etymology_num,
                   e.pronunciation, e.pronunciations_json, e.etymology, e.source_ref, e.entry_rank
            FROM lookup_index li
            JOIN entries e ON e.id = li.entry_id
            WHERE li.lookup_key = ?1 AND li.priority <= 1
            ORDER BY li.priority ASC, e.entry_rank ASC, e.id ASC
            LIMIT ?2
            """,
            (key, limit),
        ).fetchall()


def _english_fallback_stems(word: str) -> list[tuple[str, str]]:
    """Conservative English orthographic stem fallbacks used only when indexed forms miss."""
    candidates: list[tuple[str, str]] = []
    if word.endswith("'s") and len(word) > 3:
        candidates.append((word[:-2], "possessive form"))
    if word.endswith("ies") and len(word) > 4:
        candidates.append((word[:-3] + "y", "inflected form"))
    if word.endswith("ves") and len(word) > 4:
        candidates.append((word[:-3] + "f", "plural form"))
        candidates.append((word[:-3] + "fe", "plural form"))
    if word.endswith("es") and len(word) > 4:
        candidates.append((word[:-2], "inflected form"))
    if word.endswith("s") and not word.endswith("ss") and len(word) > 3:
        candidates.append((word[:-1], "inflected form"))
    if word.endswith("ied") and len(word) > 4:
        candidates.append((word[:-3] + "y", "past form"))
    if word.endswith("ed") and len(word) > 4:
        base = word[:-2]
        candidates.append((base, "past form"))
        candidates.append((word[:-1], "past form"))
        if len(base) >= 3 and base[-1] == base[-2]:
            candidates.append((base[:-1], "past form"))
    if word.endswith("ing") and len(word) > 5:
        base = word[:-3]
        candidates.append((base, "participle form"))
        candidates.append((base + "e", "participle form"))
        if len(base) >= 3 and base[-1] == base[-2]:
            candidates.append((base[:-1], "participle form"))
    if word.endswith("ier") and len(word) > 4:
        candidates.append((word[:-3] + "y", "comparative form"))
    if word.endswith("iest") and len(word) > 5:
        candidates.append((word[:-4] + "y", "superlative form"))
    if word.endswith("er") and len(word) > 4:
        candidates.append((word[:-2], "comparative form"))
        candidates.append((word[:-1], "comparative form"))
    if word.endswith("est") and len(word) > 5:
        candidates.append((word[:-3], "superlative form"))
        candidates.append((word[:-2], "superlative form"))
    if word.endswith("ly") and len(word) > 4:
        candidates.append((word[:-2], "adverbial form"))
    return candidates

"""Normalization, markup stripping, and safety bounds for dictionary text."""

from __future__ import annotations

import re
import unicodedata
from typing import Iterable

# Input and field safety bounds
DEFAULT_MAX_LINE_BYTES = 2 * 1024 * 1024  # 2 MiB per JSONL line
DEFAULT_MAX_REDIRECT_DEPTH = 4
MAX_HEADWORD_CHARS = 160
MAX_GLOSS_CHARS = 600
MAX_EXAMPLE_CHARS = 280
MAX_ETYMOLOGY_CHARS = 400
MAX_SENSES_PER_ENTRY = 20
MAX_EXAMPLES_PER_SENSE = 3
MAX_SYNONYMS_PER_SENSE = 8
MAX_RELATIONS_PER_ENTRY = 12
MAX_PRONUNCIATIONS_PER_ENTRY = 4
MAX_FORMS_PER_ENTRY = 64

_APOSTROPHE_TRANS = str.maketrans(
    {
        "\u2018": "'",
        "\u2019": "'",
        "\u02bc": "'",
        "\u2032": "'",
        "`": "'",
        "\u2010": "-",
        "\u2011": "-",
        "\u2012": "-",
        "\u2013": "-",
        "\u2014": "-",
        "\u2212": "-",
        "\u00a0": " ",
    }
)

_WHITESPACE_RE = re.compile(r"\s+")
_BLOCK_HTML_RE = re.compile(r"<(?:br\s*/?|/?(?:p|div|li|tr|td|th)\b[^>]*)>", re.IGNORECASE)
_HTML_TAG_RE = re.compile(r"<[^>]+>")
_TEMPLATE_RE = re.compile(r"\{\{[^{}]*\}\}")
_WIKILINK_PIPE_RE = re.compile(r"\[\[[^|\]]+\|([^\]]+)\]\]")
_WIKILINK_SIMPLE_RE = re.compile(r"\[\[([^\]]+)\]\]")
_HAS_ALNUM_RE = re.compile(r"[A-Za-z0-9]")
_OUTER_STRIP_CHARS = " \t\r\n\"“”„«»()[]{}<>,;:!?…•·—–/\\"

# Canonical part-of-speech mapping shared across Kaikki and OEWN
POS_MAP = {
    "noun": "noun",
    "n": "noun",
    "verb": "verb",
    "v": "verb",
    "adj": "adjective",
    "adjective": "adjective",
    "a": "adjective",
    "s": "adjective",  # WordNet adjective satellite
    "adv": "adverb",
    "adverb": "adverb",
    "r": "adverb",
    "pron": "pronoun",
    "pronoun": "pronoun",
    "prep": "preposition",
    "preposition": "preposition",
    "conj": "conjunction",
    "conjunction": "conjunction",
    "intj": "interjection",
    "interjection": "interjection",
    "det": "determiner",
    "determiner": "determiner",
    "article": "article",
    "num": "numeral",
    "numeral": "numeral",
    "name": "proper noun",
    "proper noun": "proper noun",
    "phrase": "phrase",
    "prep_phrase": "phrase",
    "proverb": "proverb",
    "contraction": "contraction",
    "particle": "particle",
    "abbrev": "abbreviation",
    "abbreviation": "abbreviation",
    "prefix": "affix",
    "suffix": "affix",
    "affix": "affix",
    "interfix": "affix",
    "infix": "affix",
    "character": "symbol",
    "symbol": "symbol",
    "punct": "punctuation",
}

# Display ranking order for homographs of the same headword
POS_RANK = {
    "noun": 10,
    "verb": 20,
    "adjective": 30,
    "adverb": 40,
    "pronoun": 50,
    "preposition": 60,
    "conjunction": 70,
    "determiner": 80,
    "article": 85,
    "interjection": 90,
    "contraction": 95,
    "numeral": 100,
    "particle": 105,
    "phrase": 110,
    "proverb": 115,
    "proper noun": 120,
    "abbreviation": 130,
    "affix": 140,
    "symbol": 150,
    "punctuation": 160,
}

# Usage and region tags worth surfacing beside meanings in the UI
CURATED_USAGE_TAGS = frozenset(
    {
        "UK",
        "US",
        "Australia",
        "Canada",
        "Ireland",
        "New-Zealand",
        "Scotland",
        "India",
        "South-Africa",
        "British",
        "American",
        "Commonwealth",
        "archaic",
        "dated",
        "obsolete",
        "historical",
        "literary",
        "poetic",
        "formal",
        "informal",
        "colloquial",
        "slang",
        "figurative",
        "idiomatic",
        "humorous",
        "ironic",
        "derogatory",
        "pejorative",
        "offensive",
        "vulgar",
        "euphemistic",
        "rare",
        "dialectal",
        "regional",
        "technical",
        "transitive",
        "intransitive",
        "uncountable",
        "countable",
        "plural-only",
        "chiefly",
    }
)


def normalize_pos(raw_pos: str | None) -> str | None:
    """Normalize a raw POS label to our canonical set, or None if invalid/unsupported."""
    if not raw_pos or not isinstance(raw_pos, str):
        return None
    key = raw_pos.strip().lower()
    return POS_MAP.get(key)


def pos_rank(pos: str) -> int:
    """Return deterministic display sort rank for a canonical POS."""
    return POS_RANK.get(pos, 200)


def normalize_whitespace(text: str) -> str:
    """Collapse internal whitespace and strip outer spaces."""
    return _WHITESPACE_RE.sub(" ", text).strip()


def normalize_headword(raw: str | None) -> str | None:
    """Clean a display headword while preserving original casing and diacritics."""
    if not raw or not isinstance(raw, str):
        return None
    cleaned = unicodedata.normalize("NFC", raw)
    cleaned = normalize_whitespace(cleaned)
    if not cleaned or len(cleaned) > MAX_HEADWORD_CHARS:
        return None
    if not _HAS_ALNUM_RE.search(cleaned):
        return None
    return cleaned


def normalize_lookup_key(raw: str | None) -> str:
    """Canonical lookup key: NFC, straight apostrophes/hyphens, lowercase, trimmed outer punctuation.

    This exact algorithm must be mirrored by the Android Kotlin lookup client.
    """
    if not raw or not isinstance(raw, str):
        return ""
    text = unicodedata.normalize("NFC", raw)
    text = text.translate(_APOSTROPHE_TRANS)
    text = normalize_whitespace(text)
    text = text.strip(_OUTER_STRIP_CHARS)
    # Also trim stray leading/trailing hyphens or apostrophes only if they aren't meaningful
    # Keep internal apostrophes ("don't", "o'clock") and hyphens ("well-being").
    # Preserve leading apostrophe only for known contractions like "'tis" / "'hood" via exact match,
    # while folded key strips outer punctuation.
    return text.lower()


def fold_lookup_key(normalized_key: str) -> str:
    """Diacritic-folded, hyphen-spaced, apostrophe-outer-stripped fallback lookup key."""
    if not normalized_key:
        return ""
    decomposed = unicodedata.normalize("NFKD", normalized_key)
    without_marks = "".join(ch for ch in decomposed if unicodedata.category(ch) != "Mn")
    folded = unicodedata.normalize("NFC", without_marks)
    folded = folded.replace("-", " ")
    folded = folded.strip("'- ")
    folded = normalize_whitespace(folded)
    return folded.lower()


def clean_plain_text(raw: str | None, max_chars: int) -> str | None:
    """Strip wiki/HTML markup and reject markup-only or empty strings."""
    if not raw or not isinstance(raw, str):
        return None
    text = unicodedata.normalize("NFC", raw)
    # Iteratively strip nested {{templates}} up to 4 levels
    for _ in range(4):
        updated = _TEMPLATE_RE.sub("", text)
        if updated == text:
            break
        text = updated
    text = _WIKILINK_PIPE_RE.sub(r"\1", text)
    text = _WIKILINK_SIMPLE_RE.sub(r"\1", text)
    text = _BLOCK_HTML_RE.sub(" ", text)
    text = _HTML_TAG_RE.sub("", text)
    # Remove lingering raw wiki brackets or braces if unbalanced
    if "{{" in text or "}}" in text or "[[" in text or "]]" in text:
        text = text.replace("{{", "").replace("}}", "").replace("[[", "").replace("]]", "")
    text = normalize_whitespace(text)
    if not text or not _HAS_ALNUM_RE.search(text):
        return None
    # Reject leftover raw markup artifacts like "(, )" or "()"
    if re.fullmatch(r"[\W_]+", text):
        return None
    if len(text) > max_chars:
        text = text[: max_chars - 1].rstrip(" ,;:-") + "…"
    return text


def filter_usage_tags(tags: Iterable[str] | None) -> list[str]:
    """Keep concise, reader-useful usage and region labels in deterministic order."""
    if not tags:
        return []
    seen: set[str] = set()
    kept: list[str] = []
    for raw in tags:
        if not isinstance(raw, str):
            continue
        tag = raw.strip()
        if tag in CURATED_USAGE_TAGS and tag not in seen:
            seen.add(tag)
            kept.append(tag)
        if len(kept) >= 6:
            break
    return kept


def dedupe_preserve_order(items: Iterable[str], limit: int) -> list[str]:
    """Deduplicate strings case-insensitively while preserving order."""
    seen: set[str] = set()
    out: list[str] = []
    for item in items:
        norm = item.strip()
        if not norm:
            continue
        key = norm.lower()
        if key in seen:
            continue
        seen.add(key)
        out.append(norm)
        if len(out) >= limit:
            break
    return out

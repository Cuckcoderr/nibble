"""Streaming parser and redirect resolver for Kaikki / Wiktextract JSONL dumps."""

from __future__ import annotations

import gzip
import io
import json
import re
from pathlib import Path
from typing import Any, BinaryIO, Iterator

from .model import BuildStats, ParsedEntry, ParsedSense, PendingRedirect
from .normalize import (
    DEFAULT_MAX_LINE_BYTES,
    DEFAULT_MAX_REDIRECT_DEPTH,
    MAX_ETYMOLOGY_CHARS,
    MAX_EXAMPLES_PER_SENSE,
    MAX_EXAMPLE_CHARS,
    MAX_FORMS_PER_ENTRY,
    MAX_GLOSS_CHARS,
    MAX_PRONUNCIATIONS_PER_ENTRY,
    MAX_RELATIONS_PER_ENTRY,
    MAX_SENSES_PER_ENTRY,
    MAX_SYNONYMS_PER_SENSE,
    clean_plain_text,
    dedupe_preserve_order,
    filter_usage_tags,
    fold_lookup_key,
    normalize_headword,
    normalize_lookup_key,
    normalize_pos,
    pos_rank,
)

# Fields indicating a third-party bibliographic quotation rather than an editor-written usage example
_QUOTATION_KEYS = frozenset({"ref", "author", "title", "isbn", "url", "book", "publication", "year", "chapter", "page"})

# Tags indicating a sense is purely a form-of or spelling redirect
_REDIRECT_SENSE_TAGS = frozenset({"form-of", "alt-of"})

# Tags indicating an entry should be skipped in the compact 'core' profile
_CORE_EXCLUDED_ENTRY_TAGS = frozenset(
    {
        "misspelling",
        "eye-dialect",
        "pronunciation-spelling",
        "nonstandard",
        "unattested",
        "obsolete",
        "reconstruction",
        "taxonomic",
    }
)

# Form tags worth surfacing cleanly when showing "past tense of go"
_READABLE_FORM_TAGS = {
    "plural": "plural",
    "past": "past tense",
    "participle": "participle",
    "present": "present",
    "third-person": "3rd-person singular",
    "singular": "singular",
    "comparative": "comparative",
    "superlative": "superlative",
    "gerund": "gerund",
    "inflection-of": "inflection",
    "alternative": "variant",
    "archaic": "archaic form",
}

_FORM_SKIP_TAGS = frozenset(
    {
        "table-tags",
        "inflection-template",
        "class",
        "canonical",
        "romanization",
        "header",
        "multiword-construction",
    }
)

_ASCII_WORD_RE = re.compile(r"^[A-Za-zÀ-ÖØ-öø-ÿ][A-Za-zÀ-ÖØ-öø-ÿ'\- ]*[A-Za-zÀ-ÖØ-öø-ÿ.']?$")

# Closed-class and essential reading POS always prioritized in core profile
_CORE_ALLOWED_POS = frozenset(
    {
        "noun",
        "verb",
        "adjective",
        "adverb",
        "pronoun",
        "preposition",
        "conjunction",
        "interjection",
        "determiner",
        "article",
        "contraction",
        "numeral",
        "particle",
        "phrase",
        "proverb",
        "proper noun",
        "abbreviation",
    }
)


def _open_binary(path: Path) -> BinaryIO:
    if path.suffix == ".gz":
        return gzip.open(path, "rb")  # type: ignore[return-value]
    return path.open("rb")


def iter_bounded_jsonl(
    path: Path,
    stats: BuildStats,
    max_line_bytes: int = DEFAULT_MAX_LINE_BYTES,
    max_records: int | None = None,
) -> Iterator[dict[str, Any]]:
    """Stream JSON objects one line at a time with strict per-line byte ceiling."""
    with _open_binary(path) as raw_stream:
        reader = io.BufferedReader(raw_stream)
        yielded = 0
        while True:
            if max_records is not None and yielded >= max_records:
                break
            line = reader.readline(max_line_bytes + 1)
            if not line:
                break
            stats.total_input_records += 1
            if len(line) > max_line_bytes and not line.endswith(b"\n"):
                # Drain the remainder of the oversized line safely without retaining it
                while True:
                    chunk = reader.readline(65536)
                    if not chunk or chunk.endswith(b"\n"):
                        break
                stats.reject("line_too_large")
                continue
            stripped = line.strip()
            if not stripped:
                stats.reject("empty_line")
                continue
            try:
                obj = json.loads(stripped.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                stats.reject("invalid_json")
                continue
            if not isinstance(obj, dict):
                stats.reject("non_object_json")
                continue
            yielded += 1
            yield obj


def _extract_pronunciations(obj: dict[str, Any], limit: int) -> list[dict[str, Any]]:
    sounds = obj.get("sounds")
    if not isinstance(sounds, list):
        return []
    seen: set[str] = set()
    out: list[dict[str, Any]] = []
    for item in sounds:
        if not isinstance(item, dict):
            continue
        ipa = item.get("ipa")
        if not isinstance(ipa, str):
            continue
        ipa_clean = clean_plain_text(ipa, 96)
        if not ipa_clean or ipa_clean in seen:
            continue
        seen.add(ipa_clean)
        tags = []
        raw_tags = item.get("tags")
        if isinstance(raw_tags, list):
            tags = [str(t).strip() for t in raw_tags if isinstance(t, str) and t.strip() in {"US", "UK", "RP", "GA", "General-American", "Received-Pronunciation", "Australia", "Canada", "Ireland", "Scotland"}][:2]
        out.append({"ipa": ipa_clean, "tags": tags})
        if len(out) >= limit:
            break
    return out


def _is_quotation_example(ex: dict[str, Any]) -> bool:
    """Reject third-party quotations and untyped examples whose provenance is unclear."""
    ex_type = str(ex.get("type", "")).strip().lower()
    if ex_type != "example":
        return True
    for k in _QUOTATION_KEYS:
        if ex.get(k):
            return True
    return False


def _format_form_label(tags: list[str] | None, target_word: str) -> str:
    if not tags:
        return f"form of {target_word}"
    tag_set = {t.strip().lower() for t in tags if isinstance(t, str)}
    if "past" in tag_set and "participle" in tag_set:
        return f"past participle of {target_word}"
    if "present" in tag_set and "participle" in tag_set:
        return f"present participle of {target_word}"
    if "past" in tag_set:
        return f"past tense of {target_word}"
    if "plural" in tag_set:
        return f"plural of {target_word}"
    if "comparative" in tag_set:
        return f"comparative of {target_word}"
    if "superlative" in tag_set:
        return f"superlative of {target_word}"
    if "third-person" in tag_set:
        return f"3rd-person singular of {target_word}"
    if "alt-of" in tag_set or "alternative" in tag_set:
        return f"variant of {target_word}"
    for key, readable in _READABLE_FORM_TAGS.items():
        if key in tag_set:
            return f"{readable} of {target_word}"
    return f"form of {target_word}"


def _extract_gloss_text(sense_obj: dict[str, Any]) -> str | None:
    glosses = sense_obj.get("glosses")
    if isinstance(glosses, list) and glosses:
        parts = [clean_plain_text(g, MAX_GLOSS_CHARS) for g in glosses if isinstance(g, str)]
        parts = [p for p in parts if p]
        if not parts:
            return None
        if len(parts) == 1:
            return parts[0]
        # Wiktextract stores [parent_gloss, sub_gloss]; keep the specific gloss when non-redundant.
        if parts[-1].lower() != parts[0].lower() and len(parts[-1]) >= 12:
            return parts[-1]
        return clean_plain_text("; ".join(parts), MAX_GLOSS_CHARS)
    raw_glosses = sense_obj.get("raw_glosses")
    if isinstance(raw_glosses, list) and raw_glosses:
        return clean_plain_text(raw_glosses[-1], MAX_GLOSS_CHARS)
    return None


def _passes_core_profile(
    headword: str,
    pos: str,
    senses: list[ParsedSense],
    per_sense_raw_tags: list[set[str]],
    has_pronunciation: bool,
    has_forms: bool,
    is_proper_noun: bool,
) -> bool:
    """Select broad English reading vocabulary for the 'core' edition."""
    if pos not in _CORE_ALLOWED_POS:
        return False
    if not _ASCII_WORD_RE.match(headword):
        return False
    words = headword.split()
    if len(words) > 4 or len(headword) > 48:
        return False

    # Drop entries ONLY when EVERY sense is tagged obsolete/misspelling/eye-dialect/nonstandard.
    if per_sense_raw_tags and all(
        bool(st) and bool(st & _CORE_EXCLUDED_ENTRY_TAGS) for st in per_sense_raw_tags
    ):
        return False

    # Keep all closed-class words unconditionally
    if pos in {
        "pronoun",
        "preposition",
        "conjunction",
        "determiner",
        "article",
        "contraction",
        "numeral",
        "particle",
        "interjection",
    }:
        return True

    if is_proper_noun:
        if len(words) > 2:
            return False
        return has_pronunciation or len(senses) >= 2

    if len(words) >= 2:
        if pos == "proverb":
            return False
        if len(words) == 2 and len(headword) <= 24:
            return has_pronunciation or len(senses) >= 1
        if len(words) == 3:
            return pos in {"phrase", "preposition", "conjunction", "adverb"} or has_pronunciation
        return False

    return True


def _passes_compact_profile(
    headword: str,
    pos: str,
    senses: list[ParsedSense],
    per_sense_raw_tags: list[set[str]],
    has_pronunciation: bool,
    has_forms: bool,
    is_proper_noun: bool,
) -> bool:
    """Select mobile-bundled English reading vocabulary for the 'compact' edition.

    Retains all closed-class function words and contractions, high-signal single-word
    open-class lemmas (with IPA pronunciation, multiple senses, or editor examples),
    concise idioms/phrases, and major proper nouns while keeping total SQLite size practical
    for bundled offline mobile storage.
    """
    if not _passes_core_profile(
        headword=headword,
        pos=pos,
        senses=senses,
        per_sense_raw_tags=per_sense_raw_tags,
        has_pronunciation=has_pronunciation,
        has_forms=has_forms,
        is_proper_noun=is_proper_noun,
    ):
        return False

    if pos in {
        "pronoun",
        "preposition",
        "conjunction",
        "determiner",
        "article",
        "contraction",
        "numeral",
        "particle",
        "interjection",
    }:
        return True

    words = headword.split()
    has_examples = any(bool(s.examples) for s in senses)

    if is_proper_noun:
        return len(words) == 1 and has_pronunciation and (len(senses) >= 2 or has_examples)

    if len(words) >= 2:
        if len(words) > 3 or len(headword) > 24:
            return False
        return (
            has_pronunciation
            or has_examples
            or len(senses) >= 2
            or pos in {"preposition", "conjunction", "adverb"}
        )

    # Single-word open-class (noun, verb, adjective, adverb, abbreviation):
    return has_pronunciation or len(senses) >= 2 or has_examples


def parse_kaikki_stream(
    path: Path,
    stats: BuildStats,
    profile: str = "full",
    max_line_bytes: int = DEFAULT_MAX_LINE_BYTES,
    max_records: int | None = None,
    max_senses_per_entry: int = MAX_SENSES_PER_ENTRY,
    include_etymology: bool = True,
    include_examples: bool = True,
    include_relations: bool = True,
    max_etymology_chars: int = MAX_ETYMOLOGY_CHARS,
    max_examples_per_sense: int = MAX_EXAMPLES_PER_SENSE,
    keep_source_sense_ref: bool = True,
) -> tuple[list[ParsedEntry], list[PendingRedirect]]:
    """Stream Kaikki/Wiktextract JSONL(.gz) into normalized entries and pending redirects."""
    if profile not in {"full", "core", "compact"}:
        raise ValueError(f"Unsupported Kaikki profile: {profile}")

    entries: list[ParsedEntry] = []
    redirects: list[PendingRedirect] = []

    for obj in iter_bounded_jsonl(path, stats, max_line_bytes=max_line_bytes, max_records=max_records):
        lang_code = str(obj.get("lang_code", "")).strip().lower()
        if lang_code != "en":
            stats.reject("non_english_lang")
            continue

        headword = normalize_headword(obj.get("word"))
        if not headword:
            stats.reject("missing_headword")
            continue
        norm_key = normalize_lookup_key(headword)
        if not norm_key:
            stats.reject("missing_headword")
            continue

        # Handle explicit page-level redirects (e.g., {"word": "colour", "redirect": "color", "lang_code": "en"})
        raw_redirect = obj.get("redirect")
        raw_pos = str(obj.get("pos", "")).strip().lower()
        if isinstance(raw_redirect, str) and raw_redirect.strip():
            target_key = normalize_lookup_key(raw_redirect)
            if target_key:
                redirects.append(
                    PendingRedirect(
                        source_key=norm_key,
                        target_key=target_key,
                        target_pos=None,
                        label=f"variant of {raw_redirect.strip()}",
                        kind="redirect",
                    )
                )
            else:
                stats.reject("redirect_dangling")
            continue
        if raw_pos == "soft-redirect":
            redirects_list = obj.get("redirects")
            if isinstance(redirects_list, list) and redirects_list and isinstance(redirects_list[0], str):
                target_word = redirects_list[0].strip()
                target_key = normalize_lookup_key(target_word)
                if target_key:
                    redirects.append(
                        PendingRedirect(
                            source_key=norm_key,
                            target_key=target_key,
                            target_pos=None,
                            label=f"variant of {target_word}",
                            kind="redirect",
                        )
                    )
                    continue
            stats.reject("redirect_dangling")
            continue

        pos = normalize_pos(raw_pos)
        if not pos:
            stats.reject("missing_or_unsupported_pos")
            continue

        raw_senses = obj.get("senses")
        if not isinstance(raw_senses, list) or not raw_senses:
            stats.reject("no_usable_senses")
            continue

        parsed_senses: list[ParsedSense] = []
        sense_redirects: list[PendingRedirect] = []
        per_sense_raw_tags: list[set[str]] = []
        had_markup_only_gloss = False

        for s_idx, s_obj in enumerate(raw_senses):
            if not isinstance(s_obj, dict):
                continue
            raw_tags = [t.strip() for t in s_obj.get("tags", []) if isinstance(t, str) and t.strip()]
            raw_tags_lower = {t.lower() for t in raw_tags}
            is_contraction = pos == "contraction" or "contraction" in raw_tags_lower

            # Extract form_of / alt_of targets as redirect links, EXCEPT for contractions
            # whose own gloss ("Contraction of was + not.") must be preserved intact.
            form_of_list = s_obj.get("form_of")
            alt_of_list = s_obj.get("alt_of")
            extracted_redirect = False
            if not is_contraction and isinstance(form_of_list, list) and form_of_list:
                for target_obj in form_of_list[:3]:
                    if isinstance(target_obj, dict) and isinstance(target_obj.get("word"), str):
                        target_word = target_obj["word"].strip()
                        target_key = normalize_lookup_key(target_word)
                        if target_key:
                            sense_redirects.append(
                                PendingRedirect(
                                    source_key=norm_key,
                                    target_key=target_key,
                                    target_pos=pos,
                                    label=_format_form_label(raw_tags, target_word),
                                    kind="form",
                                )
                            )
                            extracted_redirect = True
            if not is_contraction and isinstance(alt_of_list, list) and alt_of_list:
                for target_obj in alt_of_list[:3]:
                    if isinstance(target_obj, dict) and isinstance(target_obj.get("word"), str):
                        target_word = target_obj["word"].strip()
                        target_key = normalize_lookup_key(target_word)
                        if target_key:
                            sense_redirects.append(
                                PendingRedirect(
                                    source_key=norm_key,
                                    target_key=target_key,
                                    target_pos=pos,
                                    label=f"variant of {target_word}",
                                    kind="redirect",
                                )
                            )
                            extracted_redirect = True

            # Skip creating a redundant gloss if this sense is strictly a form-of/alt-of pointer
            if not is_contraction and extracted_redirect and (raw_tags_lower & _REDIRECT_SENSE_TAGS):
                continue

            if len(parsed_senses) >= max_senses_per_entry:
                continue

            gloss = _extract_gloss_text(s_obj)
            if not gloss:
                if s_obj.get("glosses") or s_obj.get("raw_glosses"):
                    had_markup_only_gloss = True
                continue

            usage_tags = filter_usage_tags(raw_tags)

            examples: list[str] = []
            if include_examples and isinstance(s_obj.get("examples"), list):
                for ex in s_obj["examples"]:
                    if not isinstance(ex, dict):
                        continue
                    if _is_quotation_example(ex):
                        stats.excluded_quotations += 1
                        continue
                    ex_text = clean_plain_text(ex.get("text"), MAX_EXAMPLE_CHARS)
                    if ex_text:
                        examples.append(ex_text)
                    if len(examples) >= max_examples_per_sense:
                        break

            sense_syns: list[str] = []
            if include_relations and isinstance(s_obj.get("synonyms"), list):
                raw_syns = [
                    syn["word"]
                    for syn in s_obj["synonyms"]
                    if isinstance(syn, dict) and isinstance(syn.get("word"), str)
                ]
                sense_syns = dedupe_preserve_order(raw_syns, MAX_SYNONYMS_PER_SENSE)

            source_sense_ref = None
            if keep_source_sense_ref:
                sense_id = s_obj.get("id")
                source_sense_ref = str(sense_id)[:120] if isinstance(sense_id, str) and sense_id.strip() else f"{s_idx + 1}"

            per_sense_raw_tags.append(raw_tags_lower)
            parsed_senses.append(
                ParsedSense(
                    gloss=gloss,
                    tags=usage_tags,
                    examples=examples,
                    synonyms=sense_syns,
                    source_sense_ref=source_sense_ref,
                )
            )

        # Always preserve extracted form/alt redirects even if entry has no non-redirect senses
        redirects.extend(sense_redirects)

        if not parsed_senses:
            if not sense_redirects:
                if had_markup_only_gloss:
                    stats.reject("markup_only_gloss")
                else:
                    stats.reject("no_usable_senses")
            continue

        pronunciations = _extract_pronunciations(obj, MAX_PRONUNCIATIONS_PER_ENTRY)

        forms: list[tuple[str, str | None]] = []
        if isinstance(obj.get("forms"), list):
            seen_forms: set[str] = set()
            for f_obj in obj["forms"]:
                if not isinstance(f_obj, dict):
                    continue
                f_tags_raw = f_obj.get("tags")
                f_tags = [t.strip() for t in f_tags_raw if isinstance(t, str)] if isinstance(f_tags_raw, list) else []
                if any(t.lower() in _FORM_SKIP_TAGS for t in f_tags):
                    continue
                form_word = normalize_headword(f_obj.get("form"))
                if not form_word:
                    continue
                form_key = normalize_lookup_key(form_word)
                if not form_key or form_key == norm_key or form_key in seen_forms:
                    continue
                seen_forms.add(form_key)
                forms.append((form_key, _format_form_label(f_tags, headword)))
                if len(forms) >= MAX_FORMS_PER_ENTRY:
                    break

        if profile == "core":
            if not _passes_core_profile(
                headword=headword,
                pos=pos,
                senses=parsed_senses,
                per_sense_raw_tags=per_sense_raw_tags,
                has_pronunciation=bool(pronunciations),
                has_forms=bool(forms),
                is_proper_noun=(pos == "proper noun"),
            ):
                stats.reject("filtered_by_core_policy")
                continue
        elif profile == "compact":
            if not _passes_compact_profile(
                headword=headword,
                pos=pos,
                senses=parsed_senses,
                per_sense_raw_tags=per_sense_raw_tags,
                has_pronunciation=bool(pronunciations),
                has_forms=bool(forms),
                is_proper_noun=(pos == "proper noun"),
            ):
                stats.reject("filtered_by_compact_policy")
                continue

        etymology = None
        if include_etymology and isinstance(obj.get("etymology_text"), str):
            etymology = clean_plain_text(obj.get("etymology_text"), max_etymology_chars)

        ety_num_raw = obj.get("etymology_number")
        etymology_num = int(ety_num_raw) if isinstance(ety_num_raw, int) and ety_num_raw >= 1 else 1

        relations: list[tuple[str, str]] = []
        if include_relations:
            for rel_key, rel_type in (("synonyms", "synonym"), ("antonyms", "antonym")):
                raw_rels = obj.get(rel_key)
                if isinstance(raw_rels, list):
                    words = [
                        r["word"]
                        for r in raw_rels
                        if isinstance(r, dict) and isinstance(r.get("word"), str)
                    ]
                    for w in dedupe_preserve_order(words, MAX_RELATIONS_PER_ENTRY // 2):
                        relations.append((rel_type, w))

        folded_key = fold_lookup_key(norm_key)
        entries.append(
            ParsedEntry(
                headword=headword,
                normalized_key=norm_key,
                folded_key=folded_key or norm_key,
                lang_code="en",
                pos=pos,
                etymology_num=etymology_num,
                pronunciations=pronunciations,
                etymology=etymology,
                source_ref=f"wiktionary:en:{headword}",
                senses=parsed_senses,
                forms=forms,
                relations=relations[:MAX_RELATIONS_PER_ENTRY],
            )
        )

    return entries, redirects


def resolve_redirects(
    entries_by_key: dict[str, list[tuple[int, str]]],
    redirects: list[PendingRedirect],
    stats: BuildStats,
    max_depth: int = DEFAULT_MAX_REDIRECT_DEPTH,
) -> list[tuple[str, str, int, str | None, int]]:
    """Resolve redirect chains safely with bounded depth and cycle detection.

    Returns rows of (lookup_key, key_kind, entry_id, match_label, priority).
    A redirect is emitted ONLY when it terminates at one or more entries that have senses.
    """
    # Build deterministic redirect adjacency map: source_key -> list of PendingRedirect
    # Sort redirects canonically so resolution is 100% deterministic.
    sorted_redirects = sorted(
        redirects,
        key=lambda r: (r.source_key, r.kind, r.target_key, r.target_pos or "", r.label or ""),
    )
    adj: dict[str, list[PendingRedirect]] = {}
    for r in sorted_redirects:
        adj.setdefault(r.source_key, []).append(r)

    emitted: list[tuple[str, str, int, str | None, int]] = []
    seen_pairs: set[tuple[str, int]] = set()

    for r in sorted_redirects:
        if r.source_key == r.target_key:
            stats.reject("redirect_cycle")
            continue

        visited: set[str] = {r.source_key}
        current_key = r.target_key
        current_pos = r.target_pos
        label = r.label
        depth = 1
        resolved_targets: list[tuple[int, str]] | None = None
        failure_reason: str | None = None

        while True:
            if current_key in visited:
                failure_reason = "redirect_cycle"
                break
            visited.add(current_key)

            candidates = entries_by_key.get(current_key)
            if candidates:
                # Prefer matching POS if specified; otherwise keep all entries for that target headword
                if current_pos:
                    pos_matched = [c for c in candidates if c[1] == current_pos]
                    resolved_targets = pos_matched if pos_matched else candidates
                else:
                    resolved_targets = candidates
                break

            next_hops = adj.get(current_key)
            if not next_hops:
                failure_reason = "redirect_dangling"
                break
            if depth >= max_depth:
                failure_reason = "redirect_depth_exceeded"
                break

            # Follow the canonical first hop
            hop = next_hops[0]
            current_key = hop.target_key
            if current_pos is None:
                current_pos = hop.target_pos
            depth += 1

        if failure_reason:
            stats.reject(failure_reason)
            continue

        assert resolved_targets is not None
        priority = 2 if r.kind == "form" else 3
        for entry_id, _entry_pos in resolved_targets[:4]:
            pair = (r.source_key, entry_id)
            if pair in seen_pairs:
                continue
            seen_pairs.add(pair)
            emitted.append((r.source_key, r.kind, entry_id, label, priority))
            stats.resolved_redirects += 1

    return emitted


def canonical_entry_sort_key(entry: ParsedEntry) -> tuple[str, int, int, str, str]:
    """Deterministic ordering for entries across rebuilds."""
    return (
        entry.normalized_key,
        pos_rank(entry.pos),
        entry.etymology_num,
        entry.headword,
        entry.source_ref,
    )

"""Streaming parser for Open English Wordnet (WN-LMF XML / .xml.gz)."""

from __future__ import annotations

import gzip
import xml.etree.ElementTree as ET
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import BinaryIO

from .model import BuildStats, ParsedEntry, ParsedSense, PendingRedirect
from .normalize import (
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
    fold_lookup_key,
    normalize_headword,
    normalize_lookup_key,
    normalize_pos,
)


MAX_XML_BYTES = 2 * 1024 * 1024 * 1024
_HEAD_BYTES = 64 * 1024


class _BoundedReader:
    """Stops an archive that unpacks to more than the limit."""

    def __init__(self, source: BinaryIO, max_bytes: int) -> None:
        self._source = source
        self._left = max_bytes

    def read(self, size: int = -1) -> bytes:
        data = self._source.read(self._left + 1 if size < 0 else min(size, self._left + 1))
        self._left -= len(data)
        if self._left < 0:
            raise ValueError("The unpacked wordnet file is too large.")
        return data


@contextmanager
def _open_xml(path: Path, max_bytes: int) -> Iterator[_BoundedReader]:
    with gzip.open(path, "rb") if path.suffix == ".gz" else path.open("rb") as source:
        # The real file names a DTD, which is never fetched. Entities it declares itself could grow without end.
        head, root, _ = source.read(_HEAD_BYTES).partition(b"<LexicalResource")
        if not root or b"<!ENTITY" in head:
            raise ValueError("The file declares entities or is not a wordnet file.")
        source.seek(0)
        yield _BoundedReader(source, max_bytes)


def _strip_ns(tag: str) -> str:
    if "}" in tag:
        return tag.rsplit("}", 1)[1]
    return tag


def parse_oewn_xml(
    path: Path,
    stats: BuildStats,
    max_senses_per_entry: int = MAX_SENSES_PER_ENTRY,
    max_bytes: int = MAX_XML_BYTES,
) -> tuple[list[ParsedEntry], list[PendingRedirect]]:
    """Stream Open English Wordnet WN-LMF XML into normalized ParsedEntry objects.

    Two streaming passes keep memory bounded:
      1. Collect Synset definitions, examples, and member sense IDs.
      2. Stream LexicalEntry elements, join senses to their synsets, emit entries + forms.
    """
    # Pass 1: stream Synset definitions, examples, and member lists
    synsets: dict[str, tuple[str, list[str], list[str]]] = {}  # synset_id -> (gloss, examples, member_sense_ids)
    # Also map sense_id -> synset_id and synset_id -> list of lemma strings in pass 2
    with _open_xml(path, max_bytes) as fh:
        for _event, elem in ET.iterparse(fh, events=("end",)):
            tag = _strip_ns(elem.tag)
            if tag == "Synset":
                syn_id = elem.attrib.get("id", "").strip()
                if syn_id:
                    gloss_raw = None
                    examples: list[str] = []
                    for child in elem:
                        ctag = _strip_ns(child.tag)
                        if ctag == "Definition" and gloss_raw is None:
                            gloss_raw = clean_plain_text(child.text, MAX_GLOSS_CHARS)
                        elif ctag == "Example" and len(examples) < MAX_EXAMPLES_PER_SENSE:
                            ex_clean = clean_plain_text(child.text, MAX_EXAMPLE_CHARS)
                            if ex_clean:
                                examples.append(ex_clean)
                    if gloss_raw:
                        members = elem.attrib.get("members", "").split()
                        synsets[syn_id] = (gloss_raw, examples, members)
                    else:
                        stats.reject("markup_only_gloss")
                elem.clear()
            elif tag == "LexicalEntry":
                elem.clear()

    # Pass 2: stream LexicalEntry elements
    raw_entries: list[dict[str, object]] = []
    synset_lemmas: dict[str, list[str]] = {}

    with _open_xml(path, max_bytes) as fh:
        for _event, elem in ET.iterparse(fh, events=("end",)):
            tag = _strip_ns(elem.tag)
            if tag == "LexicalEntry":
                stats.total_input_records += 1
                entry_id = elem.attrib.get("id", "").strip()
                lemma_el = None
                forms: list[str] = []
                prons: list[dict[str, object]] = []
                sense_refs: list[tuple[str, str]] = []

                for child in elem:
                    ctag = _strip_ns(child.tag)
                    if ctag == "Lemma":
                        lemma_el = child
                        for gchild in child:
                            if _strip_ns(gchild.tag) == "Pronunciation" and len(prons) < MAX_PRONUNCIATIONS_PER_ENTRY:
                                ipa = clean_plain_text(gchild.text, 96)
                                if ipa:
                                    variety = gchild.attrib.get("variety", "").strip()
                                    tags = [variety] if variety else []
                                    prons.append({"ipa": f"/{ipa}/" if not ipa.startswith("/") else ipa, "tags": tags})
                    elif ctag == "Form":
                        wf = normalize_headword(child.attrib.get("writtenForm"))
                        if wf:
                            forms.append(wf)
                    elif ctag == "Sense":
                        s_id = child.attrib.get("id", "").strip()
                        syn_id = child.attrib.get("synset", "").strip()
                        if syn_id:
                            sense_refs.append((s_id, syn_id))

                if lemma_el is None:
                    stats.reject("missing_headword")
                    elem.clear()
                    continue

                headword = normalize_headword(lemma_el.attrib.get("writtenForm"))
                pos = normalize_pos(lemma_el.attrib.get("partOfSpeech"))
                if not headword:
                    stats.reject("missing_headword")
                    elem.clear()
                    continue
                if not pos:
                    stats.reject("missing_or_unsupported_pos")
                    elem.clear()
                    continue

                for _s_id, syn_id in sense_refs:
                    synset_lemmas.setdefault(syn_id, []).append(headword)

                raw_entries.append(
                    {
                        "entry_id": entry_id,
                        "headword": headword,
                        "pos": pos,
                        "prons": prons,
                        "forms": forms,
                        "sense_refs": sense_refs,
                    }
                )
                elem.clear()
            elif tag == "Synset":
                elem.clear()

    # Build ParsedEntry objects with synset-derived synonyms
    entries: list[ParsedEntry] = []
    for item in raw_entries:
        headword = str(item["headword"])
        pos = str(item["pos"])
        norm_key = normalize_lookup_key(headword)
        if not norm_key:
            stats.reject("missing_headword")
            continue
        folded_key = fold_lookup_key(norm_key) or norm_key

        parsed_senses: list[ParsedSense] = []
        all_syns: list[str] = []
        for s_id, syn_id in item["sense_refs"]:  # type: ignore[attr-defined]
            if len(parsed_senses) >= max_senses_per_entry:
                break
            syn_data = synsets.get(syn_id)
            if not syn_data:
                continue
            gloss, examples, _members = syn_data
            syns = [
                w for w in synset_lemmas.get(syn_id, [])
                if w.lower() != headword.lower()
            ]
            syns_dedup = dedupe_preserve_order(syns, MAX_SYNONYMS_PER_SENSE)
            all_syns.extend(syns_dedup)
            parsed_senses.append(
                ParsedSense(
                    gloss=gloss,
                    tags=[],
                    examples=examples,
                    synonyms=syns_dedup,
                    source_sense_ref=syn_id or s_id or None,
                )
            )

        if not parsed_senses:
            stats.reject("no_usable_senses")
            continue

        form_pairs: list[tuple[str, str | None]] = []
        seen_forms: set[str] = set()
        for f_word in item["forms"]:  # type: ignore[attr-defined]
            f_key = normalize_lookup_key(f_word)
            if not f_key or f_key == norm_key or f_key in seen_forms:
                continue
            seen_forms.add(f_key)
            form_pairs.append((f_key, f"inflected form of {headword}"))
            if len(form_pairs) >= MAX_FORMS_PER_ENTRY:
                break

        relations = [("synonym", s) for s in dedupe_preserve_order(all_syns, MAX_RELATIONS_PER_ENTRY)]
        entry_ref = str(item["entry_id"]) or f"{headword}-{pos}"

        entries.append(
            ParsedEntry(
                headword=headword,
                normalized_key=norm_key,
                folded_key=folded_key,
                lang_code="en",
                pos=pos,
                etymology_num=1,
                pronunciations=item["prons"],  # type: ignore[arg-type]
                etymology=None,
                source_ref=f"oewn:{entry_ref}",
                senses=parsed_senses,
                forms=form_pairs,
                relations=relations,
            )
        )

    return entries, []

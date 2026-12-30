"""Intermediate data models and build statistics shared across dictionary sources."""

from __future__ import annotations

from collections import Counter
from dataclasses import dataclass, field
from typing import Any


@dataclass
class ParsedSense:
    gloss: str
    tags: list[str] = field(default_factory=list)
    examples: list[str] = field(default_factory=list)
    synonyms: list[str] = field(default_factory=list)
    source_sense_ref: str | None = None


@dataclass
class ParsedEntry:
    headword: str
    normalized_key: str
    folded_key: str
    lang_code: str
    pos: str
    etymology_num: int
    pronunciations: list[dict[str, Any]] = field(default_factory=list)
    etymology: str | None = None
    source_ref: str = ""
    senses: list[ParsedSense] = field(default_factory=list)
    forms: list[tuple[str, str | None]] = field(default_factory=list)  # (surface_form, label)
    relations: list[tuple[str, str]] = field(default_factory=list)  # (relation_type, target_word)


@dataclass(frozen=True)
class PendingRedirect:
    source_key: str
    target_key: str
    target_pos: str | None
    label: str | None
    kind: str  # 'form' | 'redirect'


@dataclass
class BuildStats:
    total_input_records: int = 0
    accepted_entries: int = 0
    accepted_senses: int = 0
    accepted_lookup_keys: int = 0
    accepted_pronunciations: int = 0
    accepted_examples: int = 0
    accepted_relations: int = 0
    accepted_forms: int = 0
    resolved_redirects: int = 0
    excluded_quotations: int = 0
    rejected_by_reason: Counter[str] = field(default_factory=Counter)

    def reject(self, reason: str, count: int = 1) -> None:
        self.rejected_by_reason[reason] += count

    @property
    def rejected_total(self) -> int:
        return sum(self.rejected_by_reason.values())


@dataclass(frozen=True)
class SourceProvenance:
    edition_id: str
    display_name: str
    language: str
    language_name: str
    source_name: str
    source_url: str
    dump_date: str
    extracted_date: str
    extractor: str
    extractor_version: str
    source_sha256: str
    source_size_bytes: int
    filtering_rules: list[str]
    license_spdx: str
    license_name: str
    license_url: str
    share_alike: bool
    required_notice: str
    contributors: str
    extractor_credit: str
    citation: str
    license_summary: str

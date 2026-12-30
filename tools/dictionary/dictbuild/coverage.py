"""Coverage, quality, and latency evaluation harness for offline English editions."""

from __future__ import annotations

import json
import re
import time
import tracemalloc
from collections import Counter
from pathlib import Path
from typing import Any

from .normalize import normalize_lookup_key
from .schema import ReadOnlyDictionary

_WORD_TOKEN_RE = re.compile(r"[A-Za-zÀ-ÖØ-öø-ÿ]+(?:['’\-][A-Za-zÀ-ÖØ-öø-ÿ]+)*")


def _extract_tokens(text: str) -> list[str]:
    return _WORD_TOKEN_RE.findall(text)


def _percentile(sorted_vals: list[float], p: float) -> float:
    if not sorted_vals:
        return 0.0
    idx = min(len(sorted_vals) - 1, max(0, int(round((p / 100.0) * (len(sorted_vals) - 1)))))
    return sorted_vals[idx]


def evaluate_corpus(db_path: Path, corpus_path: Path) -> dict[str, Any]:
    """Measure running-word and distinct-vocabulary coverage on a rights-cleared corpus."""
    corpus = json.loads(corpus_path.read_text(encoding="utf-8"))
    passages = corpus["passages"]
    proper_names = {normalize_lookup_key(w) for w in corpus.get("excludedProperNames", [])}
    excluded_tokens = {normalize_lookup_key(w) for w in corpus.get("excludedTokens", [])}

    running_total = 0
    running_resolved = 0
    running_proper_excluded = 0
    running_other_excluded = 0
    running_misses: Counter[str] = Counter()
    genre_stats: dict[str, dict[str, int]] = {}
    distinct_eligible: set[str] = set()
    distinct_resolved: set[str] = set()
    distinct_proper: set[str] = set()
    cache: dict[str, bool] = {}
    resolve_kind_counts: Counter[str] = Counter()

    with ReadOnlyDictionary(db_path) as dic:
        for p in passages:
            genre = p["genre"]
            g = genre_stats.setdefault(genre, {"runningEligible": 0, "runningResolved": 0})
            for raw_tok in _extract_tokens(p["text"]):
                norm = normalize_lookup_key(raw_tok)
                if not norm:
                    continue
                if norm in proper_names:
                    running_proper_excluded += 1
                    distinct_proper.add(norm)
                    continue
                if norm in excluded_tokens or norm.isdigit():
                    running_other_excluded += 1
                    continue

                running_total += 1
                g["runningEligible"] += 1
                distinct_eligible.add(norm)

                if norm not in cache:
                    hits = dic.lookup(raw_tok, limit=4)
                    resolved = bool(hits and any(h.senses for h in hits))
                    cache[norm] = resolved
                    if resolved:
                        resolve_kind_counts[hits[0].key_kind] += 1
                if cache[norm]:
                    running_resolved += 1
                    g["runningResolved"] += 1
                    distinct_resolved.add(norm)
                else:
                    running_misses[norm] += 1

    distinct_misses = sorted(distinct_eligible - distinct_resolved)
    miss_categories: Counter[str] = Counter()
    for m in distinct_misses:
        if "'" in m:
            miss_categories["contraction_or_possessive"] += 1
        elif "-" in m:
            miss_categories["hyphenated_compound"] += 1
        elif len(m) <= 3:
            miss_categories["short_function_or_abbrev"] += 1
        else:
            miss_categories["other_lexical"] += 1

    running_pct = (running_resolved / running_total * 100.0) if running_total else 0.0
    distinct_pct = (len(distinct_resolved) / len(distinct_eligible) * 100.0) if distinct_eligible else 0.0

    return {
        "corpusName": corpus["name"],
        "passageCount": len(passages),
        "runningEligibleTokens": running_total,
        "runningResolvedTokens": running_resolved,
        "runningCoveragePct": round(running_pct, 2),
        "distinctEligibleVocab": len(distinct_eligible),
        "distinctResolvedVocab": len(distinct_resolved),
        "distinctCoveragePct": round(distinct_pct, 2),
        "excludedProperNameOccurrences": running_proper_excluded,
        "excludedProperNameDistinct": len(distinct_proper),
        "excludedOtherTokens": running_other_excluded,
        "resolutionKindsDistinct": dict(sorted(resolve_kind_counts.items())),
        "byGenre": {
            genre: {
                **vals,
                "runningCoveragePct": round(
                    (vals["runningResolved"] / vals["runningEligible"] * 100.0) if vals["runningEligible"] else 0.0,
                    2,
                ),
            }
            for genre, vals in sorted(genre_stats.items())
        },
        "missCategoriesDistinct": dict(sorted(miss_categories.items())),
        "topMissedTokens": running_misses.most_common(40),
    }


def evaluate_quality_cases(db_path: Path, cases_path: Path) -> dict[str, Any]:
    """Run the 200-case curated quality evaluation across common, irregular, literary, polysemous, and phrases."""
    data = json.loads(cases_path.read_text(encoding="utf-8"))
    cases = data["cases"]

    passed = 0
    by_category: dict[str, dict[str, int]] = {}
    failures: list[dict[str, Any]] = []

    with ReadOnlyDictionary(db_path) as dic:
        for case in cases:
            cat = case["category"]
            cstats = by_category.setdefault(cat, {"total": 0, "passed": 0})
            cstats["total"] += 1

            query = case["query"]
            expect_hit = case.get("expectHit", True)
            hits = dic.lookup(query, limit=12)

            ok = True
            reason = ""
            if not expect_hit:
                if hits:
                    ok = False
                    reason = f"Expected miss, got headwords {[h.headword for h in hits[:3]]}"
            else:
                if not hits:
                    ok = False
                    reason = "No lookup hit"
                else:
                    # Check expected headword(s) if specified
                    exp_headwords = [w.lower() for w in case.get("expectedHeadwords", [])]
                    got_headwords = [h.headword.lower() for h in hits]
                    if exp_headwords and not any(hw in got_headwords for hw in exp_headwords):
                        ok = False
                        reason = f"Expected headword in {exp_headwords}, got {got_headwords[:5]}"

                    # Check expected POS if specified
                    exp_pos = [p.lower() for p in case.get("expectedPos", [])]
                    got_pos = [h.pos.lower() for h in hits]
                    if ok and exp_pos and not any(p in got_pos for p in exp_pos):
                        ok = False
                        reason = f"Expected POS in {exp_pos}, got {got_pos[:5]}"

                    # Check minimum total senses if specified (e.g., polysemous words like "bank")
                    min_senses = int(case.get("minTotalSenses", 1))
                    total_senses = sum(len(h.senses) for h in hits)
                    if ok and total_senses < min_senses:
                        ok = False
                        reason = f"Expected >= {min_senses} senses, got {total_senses}"

                    # Check at least one expected sense keyword appears in combined glosses
                    keywords = [k.lower() for k in case.get("expectedSenseKeywords", [])]
                    if ok and keywords:
                        combined_gloss = " ".join(s["gloss"].lower() for h in hits for s in h.senses)
                        if not any(kw in combined_gloss for kw in keywords):
                            ok = False
                            reason = f"None of keywords {keywords} found in glosses"

                    # Check optional required usage tag (e.g., archaic/vulgar/offensive)
                    exp_tags = [t.lower() for t in case.get("expectedTags", [])]
                    if ok and exp_tags:
                        all_tags = {t.lower() for h in hits for s in h.senses for t in s.get("tags", [])}
                        if not any(t in all_tags for t in exp_tags):
                            ok = False
                            reason = f"Expected tag in {exp_tags}, got {sorted(all_tags)}"

            if ok:
                passed += 1
                cstats["passed"] += 1
            else:
                failures.append({"query": query, "category": cat, "reason": reason})

    total = len(cases)
    return {
        "totalCases": total,
        "passedCases": passed,
        "passRatePct": round((passed / total * 100.0) if total else 0.0, 2),
        "byCategory": by_category,
        "failures": failures,
    }


def benchmark_latency_and_memory(db_path: Path, sample_queries: list[str]) -> dict[str, Any]:
    """Measure 20 cold queries (fresh connection each) and 100 warm queries on host SQLite."""
    cold_queries = (sample_queries * 5)[:20]
    warm_queries = (sample_queries * 10)[:100]

    cold_ms: list[float] = []
    for q in cold_queries:
        t0 = time.perf_counter()
        with ReadOnlyDictionary(db_path) as dic:
            dic.lookup(q)
        cold_ms.append((time.perf_counter() - t0) * 1000.0)

    tracemalloc.start()
    warm_ms: list[float] = []
    with ReadOnlyDictionary(db_path) as dic:
        # One priming lookup before warm loop
        dic.lookup(warm_queries[0])
        for q in warm_queries:
            t0 = time.perf_counter()
            dic.lookup(q)
            warm_ms.append((time.perf_counter() - t0) * 1000.0)
    current_mem, peak_mem = tracemalloc.get_traced_memory()
    tracemalloc.stop()

    cold_sorted = sorted(cold_ms)
    warm_sorted = sorted(warm_ms)
    return {
        "environment": "host-python-sqlite3 (not Android device)",
        "coldQueries": len(cold_sorted),
        "coldP50Ms": round(_percentile(cold_sorted, 50), 3),
        "coldP95Ms": round(_percentile(cold_sorted, 95), 3),
        "coldMaxMs": round(cold_sorted[-1] if cold_sorted else 0.0, 3),
        "warmQueries": len(warm_sorted),
        "warmP50Ms": round(_percentile(warm_sorted, 50), 3),
        "warmP95Ms": round(_percentile(warm_sorted, 95), 3),
        "warmMaxMs": round(warm_sorted[-1] if warm_sorted else 0.0, 3),
        "pythonHeapCurrentBytes": current_mem,
        "pythonHeapPeakBytes": peak_mem,
    }

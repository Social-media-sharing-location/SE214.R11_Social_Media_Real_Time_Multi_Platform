"""Score the production aspect extractor against the hand-labelled reviews (SE214-101). Needs a real API key.

Run from recommendation-service:  GEMINI_API_KEY=... python -m evaluation.absa_eval [--delay 4.5] [--limit N]

Flow, identical to what the service does for one review:
  1. ``build_providers`` builds the configured adapter (Gemini by default) on the shared, rate-limited HTTP client.
  2. The adapter returns raw JSON; ``app.analysis.parser.parse`` validates it (evidence must be an exact substring of
     the review, sentiment is clamped, an attributeId outside the category catalog becomes a free aspect).
  3. Each validated aspect is mapped to a gold concept and compared with the labels in ``absa_gold``.

The key is read only from the environment by ``Settings`` and is never printed or written. Free-tier Gemini allows
about 15 requests per minute, so calls are paced by ``--delay`` seconds (default 4.5 s: 68 reviews take about 5 min).
"""

import argparse
import json
import math
import sys
import time
from collections.abc import Callable, Sequence
from dataclasses import dataclass, field
from statistics import median

from app.ai import build_providers
from app.ai.base import AiProviderError, AspectExtractor
from app.analysis import parser
from app.analysis.labels import normalize
from app.config import Settings
from evaluation.absa_gold import CATALOG, FREE_CONCEPT_KEYWORDS, GOLD_REVIEWS, GoldReview

NEUTRAL_BAND = 0.2  # a sentiment with |value| below this counts as neutral (sign 0)
DEFAULT_DELAY_SECONDS = 4.5  # 60 / 15 requests per minute = 4 s, plus headroom


@dataclass
class Tally:
    """True positives, false positives and false negatives of aspect detection."""

    hits: int = 0
    extra: int = 0
    missed: int = 0

    @property
    def precision(self) -> float:
        return self.hits / (self.hits + self.extra) if self.hits + self.extra else 0.0

    @property
    def recall(self) -> float:
        return self.hits / (self.hits + self.missed) if self.hits + self.missed else 0.0

    @property
    def f1(self) -> float:
        total = self.precision + self.recall
        return 2 * self.precision * self.recall / total if total else 0.0


@dataclass
class AbsaReport:
    reviews: int = 0
    failed_calls: int = 0  # the vendor call or the reply parser raised AiProviderError; these reviews are not scored
    overall: Tally = field(default_factory=Tally)  # every aspect, official or free
    official: Tally = field(default_factory=Tally)  # only aspects tied to a catalog attribute
    signs_correct: int = 0
    signs_checked: int = 0
    raw_items: int = 0  # aspects in the raw model replies, before validation
    invalid_evidence: int = 0  # raw items whose evidence is not an exact substring of the review
    latencies: list[float] = field(default_factory=list)  # seconds per successful extraction call, retries included
    mistakes: list[str] = field(default_factory=list)

    @property
    def sign_accuracy(self) -> float:
        return self.signs_correct / self.signs_checked if self.signs_checked else 0.0

    @property
    def evidence_validity(self) -> float:
        return 1 - self.invalid_evidence / self.raw_items if self.raw_items else 0.0

    def latency_percentile(self, fraction: float) -> float:
        """Nearest-rank percentile: with 68 calls, p95 is the 65th fastest."""
        ordered = sorted(self.latencies)
        return ordered[max(0, math.ceil(fraction * len(ordered)) - 1)] if ordered else 0.0


def concept_of(aspect: parser.ExtractedAspect) -> str:
    """The gold concept a validated aspect stands for: its attribute id, else the free concept its label names."""
    if aspect.attribute_id:
        return aspect.attribute_id
    padded = f" {normalize(aspect.label)} "
    for concept, keywords in FREE_CONCEPT_KEYWORDS.items():
        if any(keyword in padded for keyword in keywords):
            return concept
    return f"other:{padded.strip()}"


def sign_of(sentiment: float) -> int:
    return 0 if abs(sentiment) < NEUTRAL_BAND else (1 if sentiment > 0 else -1)


def count_invalid_evidence(raw_json: str, review_text: str) -> tuple[int, int]:
    """(items, items without a non-empty evidence string that appears verbatim in the review) in a raw reply."""
    items = json.loads(raw_json)["aspects"]  # parser.parse already accepted this shape
    bad = sum(
        1
        for item in items
        if not isinstance(item, dict)
        or not isinstance(item.get("evidence"), str)
        or not item["evidence"].strip()
        or item["evidence"].strip() not in review_text
    )
    return len(items), bad


def score_review(report: AbsaReport, review: GoldReview, aspects: Sequence[parser.ExtractedAspect]) -> None:
    """Compare one review's validated aspects with its gold labels and update the tallies."""
    official_ids = {option.id for option in CATALOG[review.category]}
    # Several aspects can name the same concept ("giá" and "đắt"): average them like the taste profile merges them.
    sentiments: dict[str, list[float]] = {}
    for aspect in aspects:
        sentiments.setdefault(concept_of(aspect), []).append(aspect.sentiment)
    predicted = {concept: sum(values) / len(values) for concept, values in sentiments.items()}

    for concept, sentiment in predicted.items():
        if concept in review.optional:
            continue
        is_official = concept in official_ids
        if concept in review.concepts:
            report.overall.hits += 1
            report.official.hits += is_official
            report.signs_checked += 1
            if sign_of(sentiment) == review.concepts[concept]:
                report.signs_correct += 1
            else:
                report.mistakes.append(
                    f"WRONG_SIGN {concept} gold={review.concepts[concept]:+d} got={sentiment:+.2f}: {review.text}"
                )
        else:
            report.overall.extra += 1
            report.official.extra += is_official
            report.mistakes.append(f"EXTRA {concept} ({sentiment:+.2f}): {review.text}")
    for concept in review.concepts.keys() - predicted.keys():
        report.overall.missed += 1
        report.official.missed += concept in official_ids
        report.mistakes.append(f"MISSED {concept}: {review.text}")


def evaluate(
    extractor: AspectExtractor,
    reviews: Sequence[GoldReview] = GOLD_REVIEWS,
    *,
    delay: float = DEFAULT_DELAY_SECONDS,
    sleep: Callable[[float], None] = time.sleep,
    clock: Callable[[], float] = time.perf_counter,
) -> AbsaReport:
    """Extract aspects for every review (``delay`` seconds apart) and score them."""
    report = AbsaReport()
    for position, review in enumerate(reviews):
        if position:
            sleep(delay)  # pacing: stay under the vendor's per-minute quota
        report.reviews += 1
        started = clock()
        try:
            raw = extractor.extract(review.text, CATALOG[review.category])
            aspects = parser.parse(raw, review.text, CATALOG[review.category])
        except AiProviderError as failure:
            report.failed_calls += 1
            report.mistakes.append(f"CALL_FAILED {failure}: {review.text}")
            continue
        report.latencies.append(clock() - started)
        items, invalid = count_invalid_evidence(raw, review.text)
        report.raw_items += items
        report.invalid_evidence += invalid
        score_review(report, review, aspects)
    return report


def format_report(report: AbsaReport) -> str:
    scored = report.reviews - report.failed_calls
    return "\n".join(
        [
            f"reviews {report.reviews}, scored {scored}, failed calls {report.failed_calls}",
            f"all aspects      P={report.overall.precision:.3f} R={report.overall.recall:.3f}"
            f" F1={report.overall.f1:.3f}",
            f"                 hits {report.overall.hits}, extra {report.overall.extra},"
            f" missed {report.overall.missed}",
            f"official only    P={report.official.precision:.3f} R={report.official.recall:.3f}"
            f" F1={report.official.f1:.3f}",
            f"sign accuracy    {report.signs_correct}/{report.signs_checked} = {report.sign_accuracy:.3f}",
            f"evidence valid   {report.raw_items - report.invalid_evidence}/{report.raw_items}"
            f" raw items = {report.evidence_validity:.3f}",
            f"latency          p50 {median(report.latencies) if report.latencies else 0:.2f} s,"
            f" p95 {report.latency_percentile(0.95):.2f} s",
        ]
    )


def main() -> int:
    arguments = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    arguments.add_argument("--delay", type=float, default=DEFAULT_DELAY_SECONDS, help="seconds between calls")
    arguments.add_argument("--limit", type=int, default=None, help="score only the first N reviews")
    arguments.add_argument("--mistakes", action="store_true", help="also list every miss, extra aspect and wrong sign")
    args = arguments.parse_args()

    extractor, _ = build_providers(Settings())
    if not extractor.configured:
        print(
            "No API key in the environment (GEMINI_API_KEY or OPENAI_API_KEY for AI_PROVIDER=openai).", file=sys.stderr
        )
        return 2
    report = evaluate(extractor, GOLD_REVIEWS[: args.limit], delay=args.delay)
    print(f"{extractor.provider} / {extractor.model}")
    print(format_report(report))
    if args.mistakes:
        print("\n".join(report.mistakes))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

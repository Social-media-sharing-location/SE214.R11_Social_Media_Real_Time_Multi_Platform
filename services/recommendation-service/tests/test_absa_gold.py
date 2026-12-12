"""ABSA gold set (SE214-101): structure checks and scoring logic run always; the real-model F1 check is ``live``."""

import json
import os
from collections import Counter

import pytest

from app.ai import build_providers
from app.ai.base import AiProviderError, AttributeOption
from app.config import Settings
from evaluation.absa_eval import evaluate, format_report
from evaluation.absa_gold import CATALOG, FREE_CONCEPT_KEYWORDS, GOLD_REVIEWS, GoldReview

MIN_F1 = 0.80


# --- gold file structure -------------------------------------------------------------------------------------


def test_gold_set_has_no_duplicate_or_empty_texts():
    texts = [review.text for review in GOLD_REVIEWS]
    assert len(GOLD_REVIEWS) >= 68
    assert all(text.strip() for text in texts)
    assert [text for text, count in Counter(texts).items() if count > 1] == []


def test_every_review_uses_a_known_category_and_valid_signs():
    for review in GOLD_REVIEWS:
        assert review.category in CATALOG, review.text
        assert set(review.concepts.values()) <= {-1, 0, 1}, review.text


def test_concepts_are_catalog_ids_of_the_reviews_own_category_or_free_concepts():
    for review in GOLD_REVIEWS:
        official = {option.id for option in CATALOG[review.category]}
        for concept in review.concepts.keys() | review.optional:
            assert concept in official or concept in FREE_CONCEPT_KEYWORDS, f"{concept!r} in: {review.text}"


def test_a_concept_is_never_both_required_and_optional():
    assert [review.text for review in GOLD_REVIEWS if review.concepts.keys() & review.optional] == []


def test_catalog_ids_are_unique_and_do_not_collide_with_free_concepts():
    ids = [option.id for options in CATALOG.values() for option in options]
    assert len(ids) == len(set(ids))
    assert not set(ids) & FREE_CONCEPT_KEYWORDS.keys()
    assert all(keywords for keywords in FREE_CONCEPT_KEYWORDS.values())


def test_gold_set_covers_every_category_and_includes_no_aspect_reviews():
    assert {review.category for review in GOLD_REVIEWS} == set(CATALOG)
    assert any(not review.concepts for review in GOLD_REVIEWS)


# --- scoring logic with scripted extractors (no network) -----------------------------------------------------


class ScriptedExtractor:
    """Answers each review from a function, like the adapter would with the model's raw JSON."""

    configured = True
    provider = "scripted"
    model = "test"

    def __init__(self, answer):
        self._answer = answer

    def extract(self, review_content: str, category_attributes: list[AttributeOption]) -> str:
        return self._answer(review_content)


def _gold_answer(text: str) -> str:
    """The reply of a model that agrees with the gold labels on every review."""
    review = next(row for row in GOLD_REVIEWS if row.text == text)
    official = {option.id: option.name for option in CATALOG[review.category]}
    aspects = []
    for concept, sign in review.concepts.items():
        label = official.get(concept) or FREE_CONCEPT_KEYWORDS[concept][0].strip()
        aspects.append(
            {
                "aspect": label,
                "attributeId": concept if concept in official else None,
                "sentiment": 0.8 * sign,
                "evidence": text,
            }
        )
    return json.dumps({"aspects": aspects})


def run(answer, reviews: list[GoldReview] | None = None):
    return evaluate(ScriptedExtractor(answer), reviews or GOLD_REVIEWS, delay=0, sleep=lambda _: None)


def test_a_model_that_matches_the_gold_labels_scores_perfectly():
    report = run(_gold_answer)

    assert (report.overall.precision, report.overall.recall, report.overall.f1) == (1.0, 1.0, 1.0)
    assert (report.official.precision, report.official.recall) == (1.0, 1.0)
    assert report.sign_accuracy == 1.0
    assert report.evidence_validity == 1.0
    assert report.failed_calls == 0
    assert report.mistakes == []


def test_a_model_that_finds_nothing_has_zero_recall_and_no_division_error():
    report = run(lambda _: json.dumps({"aspects": []}))

    assert (report.overall.hits, report.overall.extra) == (0, 0)
    assert report.overall.recall == 0.0
    assert report.overall.f1 == 0.0
    assert report.sign_accuracy == 0.0
    assert "F1=0.000" in format_report(report)


def test_wrong_sign_extra_and_missed_aspects_are_counted_separately():
    review = GoldReview("cafe", "Cà phê ngon nhưng ồn", {"drink-quality": 1, "quiet-space": -1}, frozenset())

    def answer(text: str) -> str:
        return json.dumps(
            {
                "aspects": [
                    {"aspect": "x", "attributeId": "drink-quality", "sentiment": -0.9, "evidence": "Cà phê ngon"},
                    {"aspect": "giá", "attributeId": None, "sentiment": 0.5, "evidence": "ngon"},
                ]
            }
        )

    report = run(answer, [review])

    assert (report.overall.hits, report.overall.extra, report.overall.missed) == (1, 1, 1)
    assert (report.official.hits, report.official.extra, report.official.missed) == (1, 0, 1)
    assert (report.signs_correct, report.signs_checked) == (0, 1)
    assert {mistake.split()[0] for mistake in report.mistakes} == {"WRONG_SIGN", "EXTRA", "MISSED"}


def test_optional_concepts_are_neither_hits_nor_errors():
    review = GoldReview("cafe", "Nhạc to nhưng cà phê ngon", {"drink-quality": 1}, frozenset({"quiet-space"}))
    answer = json.dumps(
        {
            "aspects": [
                {"aspect": "q", "attributeId": "quiet-space", "sentiment": -0.8, "evidence": "Nhạc to"},
                {"aspect": "d", "attributeId": "drink-quality", "sentiment": 0.8, "evidence": "cà phê ngon"},
            ]
        }
    )

    report = run(lambda _: answer, [review])

    assert (report.overall.hits, report.overall.extra, report.overall.missed) == (1, 0, 0)


def test_evidence_that_is_not_in_the_review_is_counted_and_dropped():
    review = GoldReview("cafe", "Cà phê ngon", {"drink-quality": 1}, frozenset())
    answer = json.dumps(
        {
            "aspects": [
                {"aspect": "d", "attributeId": "drink-quality", "sentiment": 0.8, "evidence": "Cà phê ngon"},
                {"aspect": "x", "attributeId": None, "sentiment": 0.8, "evidence": "invented quote"},
            ]
        }
    )

    report = run(lambda _: answer, [review])

    assert (report.raw_items, report.invalid_evidence, report.evidence_validity) == (2, 1, 0.5)
    assert report.overall.extra == 0  # the parser already dropped the invented aspect


def test_failed_calls_are_counted_and_skipped():
    def answer(text: str) -> str:
        raise AiProviderError("Gemini request failed: HTTPStatusError")

    report = run(answer, GOLD_REVIEWS[:3])

    assert (report.reviews, report.failed_calls, report.latencies) == (3, 3, [])
    assert "failed calls 3" in format_report(report)


def test_calls_are_paced_and_latency_percentiles_use_nearest_rank():
    pauses, ticks = [], iter(range(0, 1000, 1))
    reviews = GOLD_REVIEWS[:20]

    report = evaluate(
        ScriptedExtractor(_gold_answer),
        reviews,
        delay=4.5,
        sleep=pauses.append,
        clock=lambda: next(ticks),  # every extraction "takes" 1 s
    )

    assert pauses == [4.5] * 19  # between calls, not before the first or after the last
    assert report.latencies == [1] * 20
    assert report.latency_percentile(0.95) == 1


def test_latency_percentile_nearest_rank_example():
    # 20 latencies 1..20 s: p95 is the 19th value, p50 the 10th.
    report = evaluate(ScriptedExtractor(lambda _: json.dumps({"aspects": []})), [], delay=0)
    report.latencies = list(range(20, 0, -1))
    assert report.latency_percentile(0.95) == 19
    assert report.latency_percentile(0.5) == 10


# --- the real model ------------------------------------------------------------------------------------------


@pytest.mark.live
@pytest.mark.skipif(not os.environ.get("GEMINI_API_KEY"), reason="GEMINI_API_KEY is not set")
def test_production_extractor_reaches_the_f1_floor_on_the_gold_set():
    extractor, _ = build_providers(Settings())

    report = evaluate(extractor)

    print(format_report(report))
    assert report.failed_calls == 0
    assert report.overall.f1 >= MIN_F1

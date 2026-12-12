"""Golden tests (SE214-101): the vectorised ranking path must reproduce the original per-pair implementation.

The ``_old_*`` functions below are a frozen copy of the algorithm as it was before vectorisation (one numpy
conversion per cosine, ``pool.remove`` inside MMR). They are the reference; the production code must match them on
seeded synthetic inputs: identical place order and |score difference| <= 1e-9.
"""

import random
from collections import Counter
from dataclasses import replace

import numpy as np
import pytest

from app.recommendations.candidates import Composite, Friends, Nearby, NewPlaces, Quality, TasteMatch
from app.recommendations.domain import CONFIG, Aspect, PlaceProfile, Preference, Taste
from app.recommendations.scoring import (
    RankInput,
    Scored,
    extract_features,
    extract_features_batch,
    rerank,
    score,
    score_batch,
)
from app.vectors import VectorIndex, cosine

DIMENSIONS = 768
ASPECT_KEYS = ("quiet", "food", "service", "value", "music")
TOLERANCE = 1e-9


# --- frozen reference implementation (do not "improve": it is the specification) -------------------------------


def _old_cosine(a, b) -> float:
    if a is None or b is None or len(a) != len(b):
        return 0.0
    x, y = np.asarray(a, dtype=float), np.asarray(b, dtype=float)
    norm = float(np.linalg.norm(x) * np.linalg.norm(y))
    return 0.0 if norm == 0 else float(np.dot(x, y) / norm)


def _old_score(features, dismissed_vectors, config) -> Scored:
    contributions = {name: value * getattr(config, name) for name, value in features.values().items()}
    similarity = max((_old_cosine(features.place.profile.vector, vector) for vector in dismissed_vectors), default=0.0)
    penalty = config.dismissal_penalty * min(1.0, similarity) if similarity >= config.dismissal_threshold else 0.0
    return Scored(features, contributions, max(0.0, sum(contributions.values()) - penalty), penalty)


def _old_place_similarity(left: RankInput, right: RankInput) -> float:
    similarity = _old_cosine(left.profile.vector, right.profile.vector)
    return max(0.2, similarity) if left.category_id == right.category_id else similarity


def _old_rerank(candidates, limit, config) -> list[Scored]:
    pool = list(candidates)
    picked: list[Scored] = []
    counts: Counter[str] = Counter()
    redundancy = dict.fromkeys((row.features.place.place_id for row in pool), 0.0)
    while pool and len(picked) < limit:
        eligible = [
            row for row in pool if len(picked) >= 10 or counts[row.features.place.category_id] < config.category_cap
        ]
        if not eligible:
            break
        winner = min(
            eligible,
            key=lambda row: (
                -(config.mmr_lambda * row.total - (1 - config.mmr_lambda) * redundancy[row.features.place.place_id]),
                row.features.place.place_id,
            ),
        )
        pool.remove(winner)
        picked.append(winner)
        selected = winner.features.place
        counts[selected.category_id] += 1
        for row in pool:
            place = row.features.place
            redundancy[place.place_id] = max(redundancy[place.place_id], _old_place_similarity(place, selected))
    return picked


def _old_pipeline(places, taste, dismissed, config, limit, candidate_limit):
    features = [extract_features(place, taste, config) for place in places]
    candidates = Composite(TasteMatch(), Quality(), Nearby(), Friends(), NewPlaces()).candidates(
        features, candidate_limit
    )
    return _old_rerank([_old_score(row, dismissed, config) for row in candidates], limit, config)


# --- seeded synthetic input ---------------------------------------------------------------------------------


def _vector(rng: np.random.Generator, base: np.ndarray | None = None, noise: float = 1.0) -> list[float]:
    values = rng.normal(size=DIMENSIONS)
    return (values if base is None else base + noise * values).tolist()


def synthetic(count: int, seed: int):
    rng, chooser = np.random.default_rng(seed), random.Random(seed)
    places = []
    for index in range(count):
        aspects = {
            key: Aspect(chooser.uniform(-1, 1), 5, 3, chooser.uniform(1, 5)) for key in ASPECT_KEYS if chooser.random()
        }
        # A few places have no embedding so the "absent vector" path is covered too.
        vector = None if index % 17 == 0 else _vector(rng)
        places.append(
            RankInput(
                f"place-{index:04}",
                f"category-{index % 5}",
                chooser.uniform(3, 5),
                chooser.randint(0, 80),
                PlaceProfile(aspects, vector),
                chooser.choice([None, chooser.randint(100, 8000)]),
                chooser.randint(0, 3),
            )
        )
    taste = Taste({key: Preference(key, chooser.random(), 0.8) for key in ASPECT_KEYS}, _vector(rng))
    # Dismissed vectors include near-duplicates of real places so the 0.85 penalty branch actually triggers.
    dismissed = [_vector(rng) for _ in range(3)]
    dismissed += [places[i].profile.vector for i in (1, 2) if places[i].profile.vector]
    return places, taste, dismissed


def _assert_same_ranking(new: list[Scored], old: list[Scored]) -> None:
    assert [row.features.place.place_id for row in new] == [row.features.place.place_id for row in old]
    for fresh, frozen in zip(new, old, strict=True):
        assert abs(fresh.total - frozen.total) <= TOLERANCE
        assert abs(fresh.penalty - frozen.penalty) <= TOLERANCE


@pytest.mark.parametrize("count", [100, 500])
def test_vectorised_pipeline_matches_frozen_original(count):
    places, taste, dismissed = synthetic(count, seed=count)
    old = _old_pipeline(places, taste, dismissed, CONFIG, 10, 20)

    features = extract_features_batch(places, taste, CONFIG)
    candidates = Composite(TasteMatch(), Quality(), Nearby(), Friends(), NewPlaces()).candidates(features, 20)
    new = rerank(score_batch(list(candidates), dismissed, CONFIG), 10, CONFIG)

    assert len(new) == 10
    _assert_same_ranking(new, old)


@pytest.mark.parametrize("count", [100, 500])
def test_mmr_over_the_whole_pool_matches_frozen_original(count):
    # Candidate pruning hides MMR differences, so also rank every place: the category cap and redundancy bite here.
    places, taste, dismissed = synthetic(count, seed=count + 7)
    features = [extract_features(place, taste) for place in places]
    old = _old_rerank([_old_score(row, dismissed, CONFIG) for row in features], 40, CONFIG)
    new = rerank(score_batch(features, dismissed, CONFIG), 40, CONFIG)
    _assert_same_ranking(new, old)


def test_category_cap_equal_to_limit_matches_frozen_original():
    places, taste, dismissed = synthetic(200, seed=3)
    config = replace(CONFIG, category_cap=10)
    features = [extract_features(place, taste, config) for place in places]
    old = _old_rerank([_old_score(row, dismissed, config) for row in features], 10, config)
    _assert_same_ranking(rerank(score_batch(features, dismissed, config), 10, config), old)


def test_batch_features_and_scores_equal_single_calls():
    places, taste, dismissed = synthetic(60, seed=11)
    batch = extract_features_batch(places, taste, CONFIG)
    for place, row in zip(places, batch, strict=True):
        single = extract_features(place, taste, CONFIG)
        assert abs(row.semantic - single.semantic) <= TOLERANCE
        assert row.values().keys() == single.values().keys()
    for row, together in zip(batch, score_batch(batch, dismissed, CONFIG), strict=True):
        alone = score(row, dismissed, CONFIG)
        assert abs(together.total - alone.total) <= TOLERANCE
        assert abs(together.penalty - alone.penalty) <= TOLERANCE


def test_penalty_branch_is_exercised_by_the_golden_input():
    places, taste, dismissed = synthetic(100, seed=100)
    penalties = [row.penalty for row in score_batch(extract_features_batch(places, taste), dismissed)]
    assert sum(value > 0 for value in penalties) >= 2


def test_injected_similarity_still_drives_mmr():
    # The training replay feeds logged pairwise similarities through this hook.
    places, taste, _ = synthetic(30, seed=5)
    scored = score_batch(extract_features_batch(places, taste), [])
    calls = []

    def logged(left: RankInput, right: RankInput) -> float:
        calls.append((left.place_id, right.place_id))
        return 0.0

    replay = rerank(scored, 5, CONFIG, similarity=logged)
    assert calls
    assert len(replay) == 5


# --- vectors.py contract -----------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("a", "b", "expected"),
    [
        ([1, 0], [1, 1], 0.7071067811865476),
        ([1, 0], [-1, 0], -1.0),
        ([0, 0], [1, 1], 0.0),
        ([1, 0], [1, 0, 0], 0.0),
        (None, [1, 0], 0.0),
    ],
)
def test_cosine_keeps_its_semantics(a, b, expected):
    assert cosine(a, b) == pytest.approx(expected)


def test_vector_index_matches_cosine_for_odd_inputs():
    vectors = [[1.0, 0.0], [1.0, 1.0], [0.0, 0.0], None, [1.0, 0.0, 0.0], [-1.0, 0.0]]
    index = VectorIndex(vectors)
    for query in ([1.0, 0.0], [0.0, 0.0], None, [1.0, 0.0, 0.0]):
        expected = [cosine(query, row) for row in vectors]
        assert index.cosines(query).tolist() == pytest.approx(expected)
    assert VectorIndex([]).cosines([1.0]).tolist() == []

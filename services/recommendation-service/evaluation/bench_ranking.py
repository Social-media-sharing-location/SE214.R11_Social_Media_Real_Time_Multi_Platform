"""Micro-benchmark of the whole ranking path (SE214-101).

Run from recommendation-service: python -m evaluation.bench_ranking

Path measured, exactly as ``RecommendationService.recommend`` runs it for one request:
features for every place -> candidate sources -> dismissal-aware scores -> MMR top 10.
Synthetic places carry 768-dimension embeddings in five categories (the size the Gemini adapter produces).

``--pairwise`` runs the original per-pair maths instead (one list-to-array cosine per place, per dismissed vector and
per MMR update) so the speed-up can be measured on the same machine in the same run.
"""

import argparse
import random
import time
from collections.abc import Callable
from dataclasses import replace
from functools import partial
from statistics import median

import numpy as np

from app.recommendations.candidates import Composite, Friends, Nearby, NewPlaces, Quality, TasteMatch
from app.recommendations.domain import CONFIG, Aspect, PlaceProfile, Preference, Taste
from app.recommendations.scoring import (
    RankInput,
    extract_features,
    extract_features_batch,
    place_similarity,
    rerank,
    score,
    score_batch,
)

SIZES = (100, 500, 2000)
RUNS = 20
LIMIT = 10
DIMENSIONS = 768
ASPECTS = ("quiet", "food", "service", "value", "atmosphere", "music", "coffee")
SOURCES = Composite(TasteMatch(), Quality(), Nearby(), Friends(), NewPlaces())


def synthetic_places(count: int, seed: int = 1) -> tuple[list[RankInput], Taste, list[list[float]]]:
    rng, chooser = np.random.default_rng(seed), random.Random(seed)
    places = [
        RankInput(
            f"place-{index:05}",
            f"category-{index % 5}",
            chooser.uniform(3, 5),
            chooser.randint(0, 80),
            PlaceProfile(
                {key: Aspect(chooser.uniform(-1, 1), 5, 3, chooser.uniform(1, 5)) for key in ASPECTS},
                rng.normal(size=DIMENSIONS).tolist(),
            ),
            chooser.randint(100, 8000),
            chooser.randint(0, 3),
        )
        for index in range(count)
    ]
    taste = Taste(
        {key: Preference(key, chooser.random(), 0.8) for key in ASPECTS}, rng.normal(size=DIMENSIONS).tolist()
    )
    dismissed = [rng.normal(size=DIMENSIONS).tolist() for _ in range(5)]
    return places, taste, dismissed


def request_scoped(places: list[RankInput]) -> list[RankInput]:
    """Fresh profile objects, as the service loads them per request, so cached array conversions never carry over."""
    return [replace(place, profile=PlaceProfile(place.profile.aspects, place.profile.vector)) for place in places]


def vectorised_path(places: list[RankInput], taste: Taste, dismissed: list[list[float]]) -> list[str]:
    features = extract_features_batch(request_scoped(places), taste)
    candidates = list(SOURCES.candidates(features, 2 * LIMIT))
    return [row.features.place.place_id for row in rerank(score_batch(candidates, dismissed), LIMIT)]


def pairwise_path(places: list[RankInput], taste: Taste, dismissed: list[list[float]]) -> list[str]:
    features = [extract_features(place, taste) for place in request_scoped(places)]
    candidates = SOURCES.candidates(features, 2 * LIMIT)
    scored = [score(row, dismissed, CONFIG) for row in candidates]
    return [row.features.place.place_id for row in rerank(scored, LIMIT, CONFIG, similarity=place_similarity)]


def median_ms(path: Callable[[], object], runs: int) -> float:
    path()  # warm-up: imports, BLAS thread start
    timings = []
    for _ in range(runs):
        started = time.perf_counter()
        path()
        timings.append((time.perf_counter() - started) * 1000)
    return median(timings)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--pairwise", action="store_true", help="measure the original per-pair maths")
    parser.add_argument("--runs", type=int, default=RUNS, help=f"timed runs per size (default {RUNS})")
    args = parser.parse_args()
    path = pairwise_path if args.pairwise else vectorised_path
    print(f"{'pairwise (original maths)' if args.pairwise else 'vectorised'}: median of {args.runs} runs, top {LIMIT}")
    print(f"{'candidates':>10} {'ms':>9}")
    for count in SIZES:
        places, taste, dismissed = synthetic_places(count)
        print(f"{count:>10} {median_ms(partial(path, places, taste, dismissed), args.runs):9.1f}")


if __name__ == "__main__":
    main()

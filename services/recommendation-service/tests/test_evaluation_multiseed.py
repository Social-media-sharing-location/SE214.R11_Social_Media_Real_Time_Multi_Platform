"""Multi-seed evaluation (SE214-101): determinism, the seed grid and the ablation switch."""

import pytest

from app.recommendations.domain import CONFIG
from evaluation import learning_to_rank, run
from evaluation.learning_to_rank import SCENARIOS, train_seeds
from evaluation.run import SEED, SEED_STEP, evaluate, evaluate_seeds, spread, without_signal


def test_spread_reports_mean_sample_std_and_range():
    row = spread([0.2, 0.4, 0.6])
    assert (row.mean, row.low, row.high) == pytest.approx((0.4, 0.2, 0.6))
    assert row.std == pytest.approx(0.2)  # sample std of 0.2, 0.4, 0.6
    assert spread([0.5]).std == 0.0  # one seed has no spread, not an error


def test_seed_grid_starts_at_the_single_seed_and_runs_are_deterministic():
    first, again = evaluate_seeds(2), evaluate_seeds(2)

    assert first.seeds == [SEED, SEED + SEED_STEP]
    assert first == again
    # Seed 0 of the multi-seed run is exactly the single-seed report's experiment.
    assert evaluate_seeds(1).ndcg["AI"].mean == evaluate()[0]["AI"][0]


def test_multi_seed_result_covers_every_ranker_and_ablation_variant():
    result = evaluate_seeds(2)

    assert set(result.ndcg) == {"Popular", "Statistics-only", "AI", *(f"AI - {name}" for name in run.FEATURE_NAMES)}
    assert 0 <= result.ai_beats_statistics <= 2
    # Signals that are always 0 in the simulation cannot change the ranking when switched off.
    assert result.ndcg["AI - distance"] == result.ndcg["AI"]
    assert result.ndcg["AI - friends"] == result.ndcg["AI"]


def test_without_signal_zeroes_only_that_weight():
    config = without_signal("semantic")

    assert config.semantic == 0.0
    assert (config.aspect, config.quality, config.mmr_lambda) == (CONFIG.aspect, CONFIG.quality, CONFIG.mmr_lambda)


def test_learning_to_rank_multi_seed_is_deterministic_and_counts_activations():
    name, taste_driven = SCENARIOS[0]
    seeds, first = train_seeds(taste_driven, 2)
    _, again = train_seeds(taste_driven, 2)

    assert seeds == [learning_to_rank.SEED, learning_to_rank.SEED + SEED_STEP]
    assert first == again
    assert 0 <= first.activated <= 2
    assert len(first.outcomes) == 2
    assert name == "Taste-driven"

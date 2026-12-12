"""Fixed-seed, SIMULATED offline comparison. Run from recommendation-service: python -m evaluation.run [--seeds N]."""

import argparse
import random
from dataclasses import dataclass, replace
from math import log2
from pathlib import Path
from statistics import fmean, stdev

from app.recommendations.candidates import Composite, Friends, Nearby, NewPlaces, Quality, TasteMatch
from app.recommendations.domain import CONFIG, Aspect, PlaceProfile, Preference, RankingConfig, Taste
from app.recommendations.scoring import FEATURE_NAMES, RankInput, extract_features_batch, rerank, score_batch

SEED = 21481
DEFAULT_SEEDS = 20
SEED_STEP = 1000  # seed i of a multi-seed run is SEED + i * SEED_STEP, so seed 0 is the single-seed report's seed
K = 10
RANKERS = ("Popular", "Statistics-only", "AI")
CATEGORIES = ("cafe", "restaurant-food", "fashion-store")
ATTRIBUTES = ("quiet", "food", "service", "value")
PERSONAS = ("Tìm nơi yên tĩnh", "Ưu tiên đồ ăn", "Quan tâm phục vụ", "Ưu tiên giá trị")


@dataclass(frozen=True)
class SimulatedPlace:
    metadata: RankInput
    latent: tuple[float, ...]
    statistics: PlaceProfile
    ai: PlaceProfile


@dataclass(frozen=True)
class SimulatedUser:
    persona: str
    statistics: Taste
    ai: Taste
    held_out_likes: set[str]


def _bounded(value: float) -> float:
    return min(1.0, max(0.0, value))


def simulate_places(rng: random.Random) -> list[SimulatedPlace]:
    places = []
    for category in CATEGORIES:
        for index in range(30):
            latent = tuple(rng.uniform(0.12, 0.97) for _ in range(len(ATTRIBUTES) + 1))
            count = rng.randint(1, 65)
            rating = min(5, max(1, 2.4 + 2.2 * fmean(latent) + rng.gauss(0, 0.25)))
            metadata = RankInput(f"{category}-{index:02}", category, rating, count)
            official = {
                key: Aspect(None, 0, 0, 1 + 4 * _bounded(value + rng.gauss(0, 0.21)))
                for key, value in zip(ATTRIBUTES, latent[:-1], strict=True)
            }
            # Synthetic noisy sentiments and embeddings stand in for the LLM in this experiment.
            sentiment = [_bounded(value + rng.gauss(0, 0.15)) for value in latent]
            enriched = {
                key: Aspect(2 * value - 1, count, round(count * value), official[key].rating)
                for key, value in zip(ATTRIBUTES, sentiment[:-1], strict=True)
            }
            enriched["atmosphere"] = Aspect(2 * sentiment[-1] - 1, count, round(count * sentiment[-1]), None)
            embedding = [2 * _bounded(value + rng.gauss(0, 0.14)) - 1 for value in latent]
            places.append(SimulatedPlace(metadata, latent, PlaceProfile(official), PlaceProfile(enriched, embedding)))
    return places


def simulate_users(places: list[SimulatedPlace], seed: int) -> list[SimulatedUser]:
    train = random.Random(seed + 1)
    future = random.Random(seed + 2)
    users = []
    for index in range(80):
        persona = index % len(PERSONAS)
        latent_taste = [1.0 if i == persona else train.uniform(0.05, 0.3) for i in range(len(ATTRIBUTES))]
        latent_taste.append(train.uniform(0.25, 0.9))
        # Earlier review observations are noisy and separate from the future outcomes.
        observed = [_bounded(value + train.gauss(0, 0.20)) for value in latent_taste]
        aspects = {key: Preference(key, value, 0.8) for key, value in zip(ATTRIBUTES, observed[:-1], strict=True)}
        preferences = dict(aspects, atmosphere=Preference("atmosphere", observed[-1], 0.7))
        vector = [_bounded(value + train.gauss(0, 0.10)) for value in latent_taste]
        likes = set()
        for place in places:
            utility = sum(value * weight for value, weight in zip(place.latent, latent_taste, strict=True))
            utility /= sum(latent_taste)
            # A separate noise draw represents a future visit. Nothing from this split enters any ranker.
            if utility + future.gauss(0, 0.13) >= 0.73:
                likes.add(place.metadata.place_id)
        users.append(SimulatedUser(PERSONAS[persona], Taste(aspects), Taste(preferences, vector), likes))
    return users


def popular(places: list[SimulatedPlace]) -> list[str]:
    ordered = sorted(
        places, key=lambda row: (-(row.metadata.rating or 0), -row.metadata.review_count, row.metadata.place_id)
    )
    return [row.metadata.place_id for row in ordered[:K]]


def personalized(
    places: list[SimulatedPlace], user: SimulatedUser, *, ai: bool, config: RankingConfig = CONFIG
) -> list[str]:
    taste = user.ai if ai else user.statistics
    pool = extract_features_batch(
        [
            RankInput(
                row.metadata.place_id,
                row.metadata.category_id,
                row.metadata.rating,
                row.metadata.review_count,
                row.ai if ai else row.statistics,
            )
            for row in places
        ],
        taste,
        config,
    )
    candidates = Composite(TasteMatch(), Quality(), Nearby(), Friends(), NewPlaces()).candidates(pool, 2 * K)
    return [row.features.place.place_id for row in rerank(score_batch(list(candidates), (), config), K, config)]


def without_signal(signal: str) -> RankingConfig:
    """The production weights with one signal switched off (its weight set to 0, the others untouched).

    Totals shrink by the dropped signal's contribution, so MMR's redundancy term weighs a little more. A signal that
    is always 0 in the simulation (distance, friends) changes nothing, which doubles as a sanity check of this switch.
    """
    return replace(CONFIG, **{signal: 0.0})


def metrics(ranked: list[str], liked: set[str]) -> tuple[float, float]:
    # Binary gain: a hit at rank 2 contributes 1/log2(3) ≈ 0.631. Ideal DCG puts all hits first.
    hits = [index + 1 for index, place_id in enumerate(ranked[:K]) if place_id in liked]
    ideal = sum(1 / log2(position + 1) for position in range(1, min(K, len(liked)) + 1))
    return (
        sum(1 / log2(position + 1) for position in hits) / ideal if ideal else 0.0,
        len(hits) / len(liked) if liked else 0.0,
    )


def evaluate(seed: int = SEED) -> tuple[dict[str, tuple[float, float]], list[SimulatedUser]]:
    """Mean (NDCG@10, Recall@10) per ranker for one seed. Ablation variants are named ``AI - <signal>``."""
    places = simulate_places(random.Random(seed))
    users = simulate_users(places, seed)
    popularity = popular(places)
    variants = {signal: without_signal(signal) for signal in FEATURE_NAMES}
    scores: dict[str, list[tuple[float, float]]] = {
        name: [] for name in (*RANKERS, *(f"AI - {signal}" for signal in variants))
    }
    for user in users:
        scores["Popular"].append(metrics(popularity, user.held_out_likes))
        scores["Statistics-only"].append(metrics(personalized(places, user, ai=False), user.held_out_likes))
        scores["AI"].append(metrics(personalized(places, user, ai=True), user.held_out_likes))
        for signal, config in variants.items():
            scores[f"AI - {signal}"].append(
                metrics(personalized(places, user, ai=True, config=config), user.held_out_likes)
            )
    return {
        name: (fmean(ndcg for ndcg, _ in rows), fmean(recall for _, recall in rows)) for name, rows in scores.items()
    }, users


@dataclass(frozen=True)
class Spread:
    """Mean, sample standard deviation and range of one metric over the seeds."""

    mean: float
    std: float
    low: float
    high: float


def spread(values: list[float]) -> Spread:
    return Spread(fmean(values), stdev(values) if len(values) > 1 else 0.0, min(values), max(values))


@dataclass(frozen=True)
class MultiSeed:
    seeds: list[int]
    ndcg: dict[str, Spread]
    recall: dict[str, Spread]
    ai_beats_statistics: int  # seeds where AI has the higher NDCG@10
    statistics_beats_popular: int
    ai_gain: Spread  # AI minus Statistics-only NDCG@10, paired by seed


def evaluate_seeds(count: int) -> MultiSeed:
    """Repeat the whole experiment (places, users, likes) under ``count`` different seeds."""
    seeds = [SEED + index * SEED_STEP for index in range(count)]
    per_seed = [evaluate(seed)[0] for seed in seeds]
    names = per_seed[0].keys()
    ndcg = {name: [result[name][0] for result in per_seed] for name in names}
    return MultiSeed(
        seeds,
        {name: spread(values) for name, values in ndcg.items()},
        {name: spread([result[name][1] for result in per_seed]) for name in names},
        sum(a > b for a, b in zip(ndcg["AI"], ndcg["Statistics-only"], strict=True)),
        sum(a > b for a, b in zip(ndcg["Statistics-only"], ndcg["Popular"], strict=True)),
        spread([a - b for a, b in zip(ndcg["AI"], ndcg["Statistics-only"], strict=True)]),
    )


def report(results: dict[str, tuple[float, float]], users: list[SimulatedUser], multi: MultiSeed) -> str:
    ranked = {name: results[name] for name in RANKERS}
    table = "\n".join(f"| {name} | {ndcg:.4f} | {recall:.4f} |" for name, (ndcg, recall) in ranked.items())
    best_ndcg = max(ranked, key=lambda name: ranked[name][0])
    best_recall = max(ranked, key=lambda name: ranked[name][1])
    leaders = (
        f"{best_ndcg} đạt kết quả cao nhất ở cả NDCG@10 và Recall@10."
        if best_ndcg == best_recall
        else f"{best_ndcg} đạt NDCG@10 cao nhất và {best_recall} đạt Recall@10 cao nhất."
    )
    ai_ndcg, ai_recall = ranked["AI"]
    stat_ndcg, stat_recall = ranked["Statistics-only"]
    total_likes = sum(len(user.held_out_likes) for user in users)
    return f"""# SE214-81 · Đánh giá trên dữ liệu MÔ PHỎNG (SIMULATED)

Mọi con số dưới đây đến từ dữ liệu **mô phỏng** do script tự sinh, không phải người dùng thật.

## Một seed

Seed `{SEED}`. Bộ dữ liệu trong bộ nhớ có {len(users)} người dùng thuộc bốn nhóm sở thích,
90 địa điểm thuộc ba danh mục và {total_likes} lượt thích giữ lại từ các lượt ghé giả lập.
Điểm thuộc tính quan sát và hồ sơ đánh giá được tạo trước. Nhãn lượt thích sau này dùng luồng
ngẫu nhiên riêng, nằm ngoài dữ liệu chấm điểm. Cấu hình xếp hạng lấy trực tiếp từ ứng dụng.

| Ranker | NDCG@10 | Recall@10 |
| --- | ---: | ---: |
{table}

Popular sắp theo R rồi số lượt đánh giá. Statistics-only dùng điểm thuộc tính chính thức.
AI dùng thêm cảm xúc theo khía cạnh và embedding tổng hợp. Hai ranker cá nhân hóa dùng
cùng hàm chấm điểm và MMR. Cảm xúc và embedding trong phép thử này là tín hiệu tổng hợp
có nhiễu. Vị trí, bạn bè và lượt bỏ qua đều vắng mặt trong dữ liệu mô phỏng.

{leaders}
So với Statistics-only, AI chênh {ai_ndcg - stat_ndcg:+.4f} NDCG@10 và
{ai_recall - stat_recall:+.4f} Recall@10. Một seed chỉ là một lần rút ngẫu nhiên,
nên mục dưới đây lặp lại cả thí nghiệm với nhiều seed.

![NDCG@10 và Recall@10 của ba ranker trên dữ liệu mô phỏng](ranking-metrics.png)

{_multi_seed_section(multi)}
{_ablation_section(multi)}
## Giới hạn

- Hồ sơ AI và embedding được sinh từ chính các thuộc tính ẩn mà nhãn thích dựa vào, cộng nhiễu. Ranker AI
  vì thế được thiết kế để có lợi thế. Kết quả cho biết thứ tự giữa các ranker **trong giả định này**,
  không cho biết mức cải thiện với người dùng thật.
- Độ lệch chuẩn giữa các seed đo mức dao động của phép mô phỏng, không phải độ bất định của thế giới thực.
- Khoảng cách và bạn bè không có trong dữ liệu mô phỏng, nên phép thử không nói gì về hai tín hiệu này.
- Cần kiểm chứng bằng lượt ghé hoặc lượt thích thực tế trước khi kết luận về chất lượng.

Từ `services/recommendation-service`, cài thư viện và chạy lại (dưới hai phút với 20 seed trên máy phát triển):

```bash
python -m pip install -r evaluation/requirements.txt
python -m evaluation.run              # 20 seed mặc định
python -m evaluation.run --seeds 50   # nhiều seed hơn
```
"""


def _multi_seed_section(multi: MultiSeed) -> str:
    count = len(multi.seeds)
    rows = "\n".join(
        f"| {name} | {multi.ndcg[name].mean:.4f} ± {multi.ndcg[name].std:.4f} | {multi.ndcg[name].low:.4f} |"
        f" {multi.ndcg[name].high:.4f} | {multi.recall[name].mean:.4f} ± {multi.recall[name].std:.4f} |"
        f" {multi.recall[name].low:.4f} | {multi.recall[name].high:.4f} |"
        for name in RANKERS
    )
    gain = multi.ai_gain
    stability = (
        "Statistics-only vượt Popular ở mọi seed."
        if multi.statistics_beats_popular == count
        else f"Statistics-only không vượt Popular ở mọi seed ({count - multi.statistics_beats_popular}/{count} seed"
        " thua hoặc hòa), nên lợi thế của nó so với Popular chưa ổn định."
    )
    return f"""## Nhiều seed (SIMULATED)

{count} seed, từ `{multi.seeds[0]}` cách nhau {SEED_STEP}. Mỗi seed sinh lại địa điểm, người dùng và lượt thích.
Cột trung bình ± độ lệch chuẩn mẫu, nhỏ nhất và lớn nhất tính trên các seed.

| Ranker | NDCG@10 TB ± std | NDCG@10 min | NDCG@10 max | Recall@10 TB ± std | Recall@10 min | Recall@10 max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
{rows}

AI cao hơn Statistics-only ở {multi.ai_beats_statistics}/{count} seed. Chênh lệch NDCG@10 ghép theo seed có trung bình
{gain.mean:+.4f}, nhỏ nhất {gain.low:+.4f}, lớn nhất {gain.high:+.4f}. {stability}
"""


def _ablation_section(multi: MultiSeed) -> str:
    count = len(multi.seeds)
    full = multi.ndcg["AI"]
    rows = "\n".join(
        f"| {signal} | {multi.ndcg[f'AI - {signal}'].mean:.4f} ± {multi.ndcg[f'AI - {signal}'].std:.4f} |"
        f" {multi.ndcg[f'AI - {signal}'].mean - full.mean:+.4f} |"
        for signal in FEATURE_NAMES
    )
    return f"""## Bỏ từng tín hiệu (SIMULATED)

Ranker AI đầy đủ có NDCG@10 {full.mean:.4f} ± {full.std:.4f} trên {count} seed. Mỗi dòng đặt trọng số của một tín hiệu
về 0 và giữ nguyên các trọng số còn lại, rồi chấm lại trên cùng các seed.

| Bỏ tín hiệu | NDCG@10 TB ± std | Chênh so với AI đầy đủ |
| --- | ---: | ---: |
{rows}

Chênh âm nghĩa là bỏ tín hiệu làm kết quả xấu đi trong mô phỏng. `distance` và `friends` luôn bằng 0 trong
mô phỏng (khoảng cách trống, không có bạn bè), nên bỏ chúng không đổi gì. Đó chỉ xác nhận công tắc hoạt động,
không nói gì về giá trị thật của hai tín hiệu này. Bỏ một tín hiệu cũng thu nhỏ tổng điểm nên MMR phạt trùng lặp
nặng hơn một chút, một phần chênh lệch có thể đến từ đó.
"""


def chart(results: dict[str, tuple[float, float]], multi: MultiSeed, path: Path) -> None:
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    fig, (single, many, ablation) = plt.subplots(
        1, 3, figsize=(15, 4.4), layout="constrained", width_ratios=[1.2, 1, 1.1]
    )
    fig.suptitle("SE214-81 | SIMULATED held-out likes", weight="bold")

    for index, (metric, color) in enumerate((("NDCG@10", "#235789"), ("Recall@10", "#a34826"))):
        offset = (index - 0.5) * 0.36
        values = [results[name][index] for name in RANKERS]
        bars = single.bar([i + offset for i in range(len(values))], values, 0.36, label=metric, color=color)
        single.bar_label(bars, fmt="%.3f", padding=4)
    single.set(xticks=range(len(RANKERS)), xticklabels=RANKERS, ylim=(0, 1), ylabel="Mean metric")
    single.set_title(f"One seed ({SEED})")
    single.legend(loc="upper left")

    means = [multi.ndcg[name].mean for name in RANKERS]
    bars = many.bar(RANKERS, means, 0.5, color="#235789", yerr=[multi.ndcg[name].std for name in RANKERS], capsize=5)
    many.bar_label(bars, fmt="%.3f", padding=18)
    many.set(ylim=(0, 1), ylabel="NDCG@10 (mean ± std)")
    many.set_title(f"{len(multi.seeds)} seeds")

    signals = list(FEATURE_NAMES)
    deltas = [multi.ndcg[f"AI - {signal}"].mean - multi.ndcg["AI"].mean for signal in signals]
    bars = ablation.barh(signals, deltas, color="#a34826")
    ablation.bar_label(bars, fmt="%+.4f", padding=3)
    ablation.invert_yaxis()
    ablation.margins(x=0.25)  # room for the value labels beyond the longest bar
    ablation.axvline(0, color="#444444", linewidth=0.8)
    ablation.set(xlabel="NDCG@10 change vs full AI (mean over seeds)")
    ablation.set_title("Dropping one signal")

    for axis in (single, many, ablation):
        axis.spines[["top", "right"]].set_visible(False)
    fig.savefig(path, dpi=150)
    plt.close(fig)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output-dir", type=Path, default=Path(__file__).resolve().parent)
    parser.add_argument("--seeds", type=int, default=DEFAULT_SEEDS, help="seeds for the multi-seed run")
    args = parser.parse_args()
    args.output_dir.mkdir(parents=True, exist_ok=True)
    results, users = evaluate()
    multi = evaluate_seeds(args.seeds)
    chart(results, multi, args.output_dir / "ranking-metrics.png")
    (args.output_dir / "REPORT.md").write_text(report(results, users, multi), encoding="utf-8", newline="\n")
    for name in RANKERS:
        ndcg, recall = results[name]
        print(f"{name:16} NDCG@10={ndcg:.4f} Recall@10={recall:.4f}  (seed {SEED})")
    for name in (*RANKERS, *(f"AI - {signal}" for signal in FEATURE_NAMES)):
        row = multi.ndcg[name]
        print(
            f"{name:16} NDCG@10 over {len(multi.seeds)} seeds: {row.mean:.4f} +/- {row.std:.4f}"
            f" [{row.low:.4f}, {row.high:.4f}]"
        )


if __name__ == "__main__":
    main()

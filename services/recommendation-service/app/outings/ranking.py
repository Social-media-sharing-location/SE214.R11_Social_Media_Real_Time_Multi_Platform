"""Filter real places by explicit evidence, then rank with private member signals and public place evidence."""

import re
from collections import Counter
from collections.abc import Callable, Iterator, Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from statistics import mean
from typing import cast
from urllib.parse import quote, urlencode

from app.analysis.labels import normalize
from app.client.recommendation_inputs import PlaceInput, PlaceInputSource, RecommendationInputUnavailableError
from app.errors import ServiceUnavailableError
from app.outings.schemas import Criteria, Option
from app.recommendations.domain import PlaceProfile, Preference, RankingConfig, Taste
from app.recommendations.intents import Intent, intent_labels, intent_weights
from app.recommendations.place_profiles import PlaceProfiles, public_reviews
from app.recommendations.scoring import RankInput, extract_features
from app.recommendations.store import RecommendationStore
from app.taste.service import TasteProfileService, TasteSnapshot
from app.training.domain import ActiveModel

# Upper bounds are the canonical post-service tiers. Luxury and missing tiers have no documented upper bound.
PRICE_CEILINGS = {"BUDGET": 50_000, "MODERATE": 150_000, "UPSCALE": 500_000}
INTENT_ALIASES = {
    "hangout": "chill",
    "học bài": "study",
    "học nhóm": "study",
    "làm slide": "study",
    "làm đồ án": "study",
    "hẹn hò": "date",
    "liên hoan": "chill",
    "sinh nhật": "chill",
    "họp lớp": "chill",
}


@dataclass(frozen=True)
class MemberInput:
    user_id: str
    use_taste_profile: bool
    preferences: list[str]


@dataclass(frozen=True)
class MemberTaste:
    taste: Taste
    confidence: float


@dataclass(frozen=True)
class Shortlist:
    options: list[Option]
    shortage: str | None


def eligibility(place: PlaceInput, criteria: Criteria, participant_count: int) -> tuple[str, ...]:
    if not place.is_active():
        return ("trạng thái hoạt động của địa điểm",)
    failures = []
    area = normalize(criteria.area)
    exact_areas = {normalize(place.area_id or ""), normalize(place.area_name or "")}
    if area not in exact_areas and not re.search(rf"(?<!\w){re.escape(area)}(?!\w)", normalize(place.address or "")):
        failures.append("khu vực")
    if criteria.require_capacity and (place.capacity or 0) < max(criteria.expected_size, participant_count):
        failures.append("sức chứa đã xác nhận")
    if criteria.require_wheelchair and place.wheelchair_accessible is not True:
        failures.append("lối vào xe lăn đã xác nhận")
    if criteria.budget_per_person is not None:
        ceiling = place.max_spend_per_person
        if ceiling is None:
            ceiling = PRICE_CEILINGS.get(place.price_level or "")
        if ceiling is None or ceiling > criteria.budget_per_person:
            failures.append("ngân sách mỗi người có thông tin kiểm chứng")
    return tuple(failures)


def group_fit(
    place: RankInput,
    member_tastes: Sequence[MemberTaste],
    purpose: dict[str, Preference],
    config: RankingConfig,
    participant_count: int,
) -> int:
    # Use the existing SE214-81 features with the active model's weights for signals meaningful to a group.
    baseline = extract_features(place, Taste(), config, boosts=purpose)
    common = 0.6 * baseline.quality + 0.4 * baseline.aspect if purpose else baseline.quality
    scores = []
    for member in member_tastes:
        features = extract_features(place, member.taste, config)
        aspect_weight = config.aspect if member.taste.aspects else 0
        semantic_weight = config.semantic if member.taste.vector is not None else 0
        weights = aspect_weight + semantic_weight + config.quality
        individual = (
            (aspect_weight * features.aspect + semantic_weight * features.semantic + config.quality * features.quality)
            / weights
            if weights
            else common
        )
        scores.append(member.confidence * individual + (1 - member.confidence) * common)
    if not scores:
        return round(100 * common)
    # The least satisfied member has influence independent of group size. Limited coverage anchors the estimate.
    fair_fit = 0.65 * mean(scores) + 0.35 * min(scores)
    influence = 0.75 * len(scores) / participant_count
    return round(100 * (influence * fair_fit + (1 - influence) * common))


def _highlight(
    place: PlaceInput,
    profile: PlaceProfile,
    purpose: dict[str, Preference],
    public_count: int,
    criteria: Criteria,
    participant_count: int,
) -> tuple[list[str], list[str]]:
    reasons = []
    if public_count and place.rating is not None:
        reasons.append(f"Điểm địa điểm {place.rating:.1f}/5 và có {public_count} đánh giá công khai.")
    # Name only purpose-related public evidence. A rare personal need can never appear in the group's explanation.
    supported = [
        preference.label
        for key, preference in purpose.items()
        if (aspect := profile.aspects.get(key)) is not None and aspect.positive_reviews >= 2
    ]
    if supported:
        reasons.append("Nhiều đánh giá công khai ghi nhận " + ", ".join(supported) + ".")
    if criteria.require_capacity:
        reasons.append(f"Dữ liệu địa điểm xác nhận sức chứa {place.capacity} người.")
    if criteria.require_wheelchair:
        reasons.append("Dữ liệu địa điểm xác nhận có lối vào xe lăn.")
    if criteria.budget_per_person is not None:
        reasons.append("Mức giá công bố nằm trong ngân sách đã đặt.")
    if not reasons:
        reasons.append("Địa điểm đang hoạt động và thuộc khu vực đã chọn.")

    tradeoffs = ["Cần xác nhận giờ mở cửa với quán vào thời gian đã chọn."]
    if place.capacity is None:
        tradeoffs.append("Sức chứa cần xác nhận với quán.")
    elif place.capacity < max(criteria.expected_size, participant_count):
        tradeoffs.append(f"Sức chứa công bố chỉ {place.capacity} người.")
    if public_count < 2:
        tradeoffs.append("Ít đánh giá công khai để kiểm chứng mức phù hợp.")
    if not purpose.keys() & profile.aspects.keys():
        tradeoffs.append("Chưa có dữ liệu đánh giá cho mục đích đã chọn.")
    return reasons, tradeoffs


class OutingRanker:
    def __init__(
        self,
        catalog: PlaceInputSource,
        taste: TasteProfileService,
        profiles: PlaceProfiles,
        store: RecommendationStore,
        active_model: Callable[[], ActiveModel],
    ) -> None:
        self._catalog = catalog
        self._taste = taste
        self._profiles = profiles
        self._store = store
        self._active_model = active_model

    def _places(self) -> Iterator[PlaceInput]:
        try:
            yield from self._catalog.places()
        except RecommendationInputUnavailableError as failure:
            raise ServiceUnavailableError("Chưa lấy được dữ liệu địa điểm. Vui lòng thử lại.") from failure

    def still_eligible(self, place_ids: set[str], criteria: Criteria, participant_count: int) -> bool:
        remaining = place_ids.copy()
        for place in self._places():
            if place.place_id in remaining:
                if eligibility(place, criteria, participant_count):
                    return False
                remaining.remove(place.place_id)
                if not remaining:
                    break
        return not remaining

    def shortlist(self, criteria: Criteria, members: list[MemberInput], blocked_ids: set[str]) -> Shortlist:
        exclusions: Counter[str] = Counter()
        places = []
        for place in self._places():
            if failures := eligibility(place, criteria, len(members)):
                exclusions.update(failures)
            else:
                places.append(place)

        shortage = None
        if len(places) < 2:
            adjustable = [name for name, _ in exclusions.most_common() if name != "trạng thái hoạt động của địa điểm"]
            guidance = "Hãy xem lại " + ", ".join(adjustable) if adjustable else "Hãy mở rộng khu vực đã chọn"
            shortage = f"Chỉ có {len(places)} địa điểm đủ điều kiện. {guidance}."
            if not places:
                return Shortlist([], shortage)

        # Read an existing private profile only after its owner explicitly opted into this outing.
        # Use current stored analyses because opening a round may read dozens of profiles in one request.
        opted_in = [member.user_id for member in members if member.use_taste_profile]
        with ThreadPoolExecutor(max_workers=4) as workers:
            profiles_to_read = workers.map(
                lambda user_id: self._taste.snapshot(user_id, refresh_analysis=False), opted_in
            )
            snapshots = dict(zip(opted_in, profiles_to_read, strict=True))
        profiles = self._profiles.group_profiles(places, blocked_ids)
        known_aspects = {key for profile in profiles.values() for key in profile.aspects}
        requested_labels = {normalize(label) for member in members for label in member.preferences}
        purpose_label = normalize(criteria.purpose)
        intent = INTENT_ALIASES.get(purpose_label, purpose_label)
        typed_intent = cast(Intent, intent) if intent in {"study", "date", "quick", "chill"} else None
        aliases = intent_labels(typed_intent) if typed_intent else set()
        requested_labels.update(normalize(label) for label in aliases)
        requested_labels.add(purpose_label)
        labels = self._store.canonical_keys(requested_labels)
        labels |= {normalize(label): key for key, label in self._store.canonical_labels(known_aspects).items()}
        purpose = (
            intent_weights(
                typed_intent, {label: labels[normalize(label)] for label in aliases if normalize(label) in labels}
            )
            if typed_intent
            else {labels.get(purpose_label, purpose_label): Preference(criteria.purpose, 1.5, 1.0)}
        )
        if not (purpose.keys() & known_aspects):
            purpose = {}
        tastes = [
            taste for member in members if (taste := _member_taste(member, snapshots.get(member.user_id), labels))
        ]
        config = self._active_model().config
        options = []
        for place in places:
            profile = profiles[place.place_id]
            public_count = len(public_reviews(place, blocked_ids))
            reasons, tradeoffs = _highlight(place, profile, purpose, public_count, criteria, len(members))
            if len(tastes) < len(members):
                tradeoffs.append("Mức phù hợp chỉ dựa trên sở thích đã được cung cấp.")
            query = (
                f"{place.latitude},{place.longitude}"
                if place.latitude is not None and place.longitude is not None
                else ", ".join(filter(None, (place.name, place.address or place.area_name)))
            )
            options.append(
                Option(
                    place_id=place.place_id,
                    name=place.name,
                    category_name=place.category_name,
                    fit_percent=group_fit(
                        RankInput(place.place_id, place.category_id, place.rating, place.review_count, profile),
                        tastes,
                        purpose,
                        config,
                        len(members),
                    ),
                    coverage_count=len(tastes),
                    participant_count=len(members),
                    reasons=reasons,
                    tradeoffs=tradeoffs,
                    place_url=f"/places/{quote(place.place_id, safe='')}",
                    map_url="https://www.google.com/maps/search/?" + urlencode({"api": 1, "query": query}),
                )
            )
        return Shortlist(sorted(options, key=lambda row: (-row.fit_percent, row.place_id))[:3], shortage)


def _member_taste(member: MemberInput, snapshot: TasteSnapshot | None, labels: dict[str, str]) -> MemberTaste | None:
    saved = snapshot.ranking_taste() if snapshot else Taste()
    temporary = {
        labels.get(normalize(label), normalize(label)): Preference(label, 1.5, 1.0) for label in member.preferences
    }
    if not (saved.aspects or saved.vector is not None or temporary):
        return None
    confidence = 1.0 if temporary else snapshot.profile_confidence if snapshot else 0.0
    return MemberTaste(Taste(saved.aspects | temporary, saved.vector), confidence)

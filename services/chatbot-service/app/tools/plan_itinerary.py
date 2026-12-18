"""Plan a personalized outing.

Bước 1: Resolve the area and diversify the requested stops.
Bước 2: Load, filter and rank catalog places by category.
Bước 3: Build options and report omissions.
"""

import asyncio
import re
import unicodedata
from collections import Counter
from dataclasses import dataclass
from typing import Annotated

from pydantic import Field

from app.clients.models import CategoryId
from app.clients.post_service import PostService
from app.clients.recommendation_service import RecommendationService
from app.errors import DataUnavailableError
from app.safety.text import fold
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.itinerary_result import Choice, ItineraryResult, Note, Stop
from app.tools.itinerary_route import Candidate, Coordinates, route_options
from app.tools.my_recommendations import infer_category_from_question
from app.tools.nearby import nearby_places
from app.tools.search_places import resolve_area

_CATALOG_LIMIT = 50
_RANKED_LIMIT = 5
_CATEGORY_LABELS: dict[CategoryId, tuple[str, str]] = {
    "cafe": ("Cà phê", "Coffee"),
    "restaurant-food": ("Ăn uống", "Food"),
    "fashion-store": ("Dạo mua sắm", "Shopping"),
}
_PRICE_LEVELS = ("BUDGET", "MODERATE", "UPSCALE", "LUXURY")
_TIME_PATTERN = r"^(?:[01][0-9]|2[0-3]):[0-5][0-9]$"
Label = Annotated[str, Field(min_length=1, max_length=60)]


class StopArguments(Arguments):
    category_id: CategoryId = Field(alias="categoryId")
    activity: Label
    named: bool
    time: str | None = Field(default=None, pattern=_TIME_PATTERN)


class ItineraryArguments(Arguments):
    area_id: str | None = Field(default=None, alias="areaId", min_length=1, max_length=80)
    near_me: bool = Field(default=False, alias="nearMe")
    stops: list[StopArguments] = Field(default_factory=list, max_length=4)
    unsupported: list[Label] = Field(default_factory=list, max_length=6)
    left_out: list[Label] = Field(default_factory=list, alias="leftOut", max_length=6)
    budget_per_person: int | None = Field(default=None, alias="budgetPerPerson", gt=0)


@dataclass(frozen=True)
class _Activity:
    category: CategoryId
    label: str
    named: bool
    time: str | None = None
    suggested: bool = False


# Labels the model sometimes files under a supported category anyway, for example "xem phim" as a restaurant.
# Matches "xem phim CGV" and "đi đá bóng". Skips "ăn tối gần rạp", which infers a supported category first.
_UNSUPPORTED = re.compile(
    r"\b(xem phim|rạp|karaoke|hát|công viên|đá bóng|đá banh|bơi|bowling|bida|bi-a|gym|bảo tàng|sở thú|cầu lông|"
    r"movie|cinema|park|football|soccer|swim|swimming|museum|zoo)\b"
)
_MOVIE_ACTIVITY = re.compile(r"\b(?:xem phim|watch (?:a |the )?movie|go to (?:the )?cinema)\b")
# FR-14: explicit action phrases let us recover a dropped stop without guessing from a place name.
_EXPLICIT_ACTIVITY = re.compile(
    r"\b(?:xem phim|hat karaoke|da bong|da banh|di boi|watch (?:a |the )?movie|"
    r"hoc bai|uong (?:ca phe|tra(?: sua)?)|di ca phe|ca phe(?: sang| toi)?|"
    r"an (?:sang|trua|toi|vat)|mua (?:quan ao|ao|vay|sam)|"
    r"(?:get|drink|have) coffee|(?:eat|have) (?:breakfast|lunch|dinner)|shop for clothes)\b"
)
# Eating and drinking belong to the app's own categories: "uống trà" that found no slot is left out, not unsupported.
_FOOD_OR_DRINK = re.compile(r"\b(ăn|uống|trà|eat|drink|tea)\b")


def _split_stops(arguments: ItineraryArguments) -> tuple[list[StopArguments], list[str], list[str]]:
    """Correct the model's stops before planning. Return supported stops, unsupported labels and left-out labels.

    "xem phim" (restaurant-food) -> unsupported. "cà phê tối" (cafe, named=false) -> named, because its label says café.
    """
    stops: list[StopArguments] = []
    unsupported: list[str] = []
    left_out: list[str] = []
    for label in arguments.unsupported:
        folded = label.casefold()
        supported = _FOOD_OR_DRINK.search(folded) and not _UNSUPPORTED.search(folded)
        (left_out if supported else unsupported).append(label)
    listed = {label.casefold() for label in unsupported}
    for stop in arguments.stops:
        label = stop.activity.casefold()
        if _activity_category(label) == stop.category_id and not _MOVIE_ACTIVITY.search(fold(label)):
            stops.append(stop.model_copy(update={"named": True}))
        elif label in listed or _UNSUPPORTED.search(label) or _MOVIE_ACTIVITY.search(fold(label)):
            # "ra công viên" repeats the listed "công viên".
            if not any(known in label or label in known for known in listed):
                unsupported.append(stop.activity)
                listed.add(label)
        else:
            stops.append(stop)
    return stops, unsupported, left_out


def _activity_category(label: str) -> CategoryId | None:
    if category := infer_category_from_question(label):
        return category
    phrase = fold(label)
    if phrase in {"hoc bai", "uong tra"}:
        return "cafe"
    if phrase == "shop for clothes":
        return "fashion-store"
    return "restaurant-food" if phrase in {"have breakfast", "eat breakfast"} else None


def _restore_activities(
    stops: list[StopArguments], unsupported: list[str], question: str
) -> tuple[list[StopArguments], list[str], list[str]]:
    # Folding preserves offsets for Vietnamese composed text, so keep the user's spelling in the plan.
    normalized = unicodedata.normalize("NFC", question)
    text = "".join(fold(char) if not char.isspace() else char for char in normalized)
    if len(text) != len(normalized):
        return stops, unsupported, []
    matches = list(_EXPLICIT_ACTIVITY.finditer(text))
    if not matches:
        return stops, unsupported, []
    # Match by category in user order, preserving a mapped stop's label and time. A repeated category uses a new slot.
    remaining = list(stops)
    ordered: list[StopArguments] = []
    missing_slots: list[str] = []
    for index, match in enumerate(matches):
        label = normalized[match.start() : match.end()]
        phrase = match[0]
        if _MOVIE_ACTIVITY.search(phrase) or phrase in {"hat karaoke", "da bong", "da banh", "di boi"}:
            if not any(phrase in fold(item) or fold(item) in phrase for item in unsupported):
                unsupported.append(label)
            continue
        category = _activity_category(label)
        if category is None:
            continue
        if index >= 4:
            missing_slots.append(label)
            continue
        # Keep a later "cà phê tối" stop for that phrase when "cà phê sáng" was omitted.
        later = [activity[0] for activity in matches[index + 1 :]]
        same_category = [stop for stop in remaining if stop.category_id == category]
        candidate = next((stop for stop in same_category if phrase in fold(stop.activity)), None)
        if candidate is None:
            candidate = next(
                (stop for stop in same_category if not any(item in fold(stop.activity) for item in later)), None
            )
        if candidate is not None:
            remaining.remove(candidate)
        ordered.append(candidate or StopArguments(categoryId=category, activity=label, named=True))
    # Keep the model's ordering for intact plans. Reorder only where an explicit stop had to be restored.
    repaired = len(ordered) + len(remaining) > len(stops)
    if not repaired:
        return stops, unsupported, missing_slots
    merged = ordered + remaining
    return merged[:4], unsupported, [*missing_slots, *(stop.activity for stop in merged[4:])]


def _activities(stops: list[StopArguments], *, vietnamese: bool) -> tuple[list[_Activity], list[str]]:
    """Return the diversified stops and the labels that found no slot."""

    def suggested(category: CategoryId, time: str | None = None) -> _Activity:
        return _Activity(category, _CATEGORY_LABELS[category][0 if vietnamese else 1], False, time, True)

    # FR-14: Activities the user named keep their category, even when they share one ("cà phê sáng ... cà phê tối").
    # A vague activity never takes a category named elsewhere: in "cà phê, thư giãn, ăn tối", "thư giãn" becomes
    # a shop, so "ăn tối" keeps its restaurant. With no category left, the vague activity is reported as left out.
    reserved = {stop.category_id for stop in stops if stop.named}
    used: set[CategoryId] = set()
    activities: list[_Activity] = []
    left_out: list[str] = []
    for stop in stops:
        category = stop.category_id
        if stop.named or category not in reserved | used:
            activities.append(_Activity(category, stop.activity, stop.named, stop.time))
            used.add(category)
        elif (free := next((key for key in _CATEGORY_LABELS if key not in reserved | used), None)) is not None:
            activities.append(suggested(free, stop.time))
            used.add(free)
        else:
            left_out.append(stop.activity)
    for category in _CATEGORY_LABELS:
        if category not in used and len(activities) < 4:
            activities.append(suggested(category))
    return activities, left_out


def _affordable_levels(budget: int | None) -> tuple[str, ...]:
    if budget is None:
        return ()
    # Use the whole outing budget: 100,000 VND allows BUDGET; 100,001 VND also allows MODERATE.
    ceiling = sum(budget > threshold for threshold in (100_000, 300_000, 1_000_000))
    return _PRICE_LEVELS[: ceiling + 1]


@dataclass(frozen=True)
class _Ranking:
    choices: list[Choice]
    cold_start: bool = False
    budget_not_met: bool = False
    outside_radius: bool = False


class PlanItinerary(Command[ItineraryArguments]):
    name = "plan_itinerary"
    description = (
        "Plan an outing with areaId (district or catalog area), nearMe=true (from the user's current location), "
        "or both (start from the user and filter places by area). Use nearMe=true if no area was given. "
        "Send up to four stops in order, "
        "with categoryId, activity, named (true if explicitly requested) and optional time in HH:MM. "
        "Omit unsupported activities from stops and list them in unsupported. "
        "List activities after the first four in leftOut and pass a stated per-person VND budget as budgetPerPerson."
    )
    status = ("Đang lên lịch đi chơi...", "Planning your outing...")
    guidance = (
        "Gọi ngay khi cần lên lịch đi chơi, kể cả khi chưa có hoạt động (stops=[]). "
        "Dùng nearMe=true nếu người dùng muốn xuất phát từ vị trí hiện tại hoặc chưa nêu khu vực "
        '(ví dụ "lên lịch đi chơi với bạn thân"). Dùng areaId nếu có khu vực, và gửi cả hai nếu có cả hai ý. '
        "Nếu nhận UNKNOWN_OR_AMBIGUOUS_AREA, hỏi lại khu vực bằng một câu ngắn.\n"
        "- Giữ thứ tự người dùng nêu. Trong bốn hoạt động đầu, ánh xạ học bài, cà phê hoặc uống trà thành cafe, "
        "ăn uống thành restaurant-food, mua quần áo thành fashion-store. "
        "Đặt named=true nếu người dùng nêu rõ loại địa điểm hoặc hoạt động, "
        "named=false cho mong muốn chung như thư giãn ở chỗ mát. Liệt kê hoạt động ngoài ba nhóm "
        "(xem phim, karaoke, công viên, đá bóng, bơi) trong unsupported và không ánh xạ chúng vào stops. "
        "Nếu có hơn bốn hoạt động, liệt kê phần còn lại trong leftOut. Mỗi danh sách ghi tối đa sáu nhãn ngắn.\n"
        "- Truyền time theo HH:MM khi người dùng nêu giờ và budgetPerPerson bằng số nguyên VND khi có ngân sách "
        "mỗi người cho cả buổi. Giữ nguyên các lựa chọn và lưu ý do công cụ trả về.\n"
        "Ví dụ: Lập lịch đi cà phê rồi xem phim; Plan an outing in District 1."
    )
    intent = re.compile(
        r"\b(?:(?:len|lap|xep|sap xep|tao|goi y) (?:giup minh )?(?:mot )?lich (?:trinh|di choi)|"
        r"(?:len|lap|xep|sap|sap xep|tao) (?:\w+ ){0,3}?(?:lich|ke hoach|plan|keo) "
        r"(?:\w+ ){0,2}?di (?:choi|an|uong|ca phe)|"
        r"(?:plan|make|build|suggest) (?:me |us )?(?:an? |the |my |our )?(?:(?:half|full)[- ]day )?"
        r"(?:outing|itinerary|day out))\b"
    )
    arguments = ItineraryArguments

    def __init__(self, post: PostService, recommendations: RecommendationService) -> None:
        self._post = post
        self._recommendations = recommendations

    def prepare_arguments(self, raw: object, question: str) -> object:
        if not isinstance(raw, dict):
            return raw
        if raw.get("areaId") is None and ("nearMe" not in raw or raw["nearMe"] is False):
            return {**raw, "nearMe": True}
        return raw

    async def run(self, context: ToolContext, arguments: ItineraryArguments) -> ToolResult:
        # Bước 1: Reuse the area matcher so the display name comes from the catalog.
        origin = context.location if arguments.near_me else None
        if arguments.near_me and origin is None:
            return ToolResult(error=context.missing_location_error)
        area = None
        if arguments.area_id:
            area = await resolve_area(self._post, context.caller, arguments.area_id)
            if area is None:
                return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
        supported, unsupported, misfiled = _split_stops(arguments)
        supported, unsupported, missing_slots = _restore_activities(
            supported, unsupported, context.question if self.intent.search(fold(context.question)) else ""
        )
        activities, no_slot = _activities(supported, vietnamese=context.vietnamese)

        # Bước 2: Fetch each category once, even for repeated named stops.
        levels = _affordable_levels(arguments.budget_per_person)
        categories = list(dict.fromkeys(activity.category for activity in activities))
        rankings = await asyncio.gather(
            *(
                self._ranked(context.caller, area.id if area else None, category, levels, origin)
                for category in categories
            )
        )
        by_category = dict(zip(categories, rankings, strict=True))

        # Bước 3: If there are too few venues for repeated stops, mark the excess stops as unavailable.
        used_slots: Counter[CategoryId] = Counter()
        stops = []
        for activity in activities:
            choices = by_category[activity.category].choices
            used_slots[activity.category] += 1
            eligible = choices if used_slots[activity.category] <= len(choices) else []
            stops.append(Stop(activity.label, activity.category, activity.suggested, activity.time, eligible))

        options = route_options(
            [
                [Candidate(choice.coordinates, rank, choice.place.place_id) for rank, choice in enumerate(stop.choices)]
                for stop in stops
            ],
            cold_start=any(ranking.cold_start for ranking in rankings),
            origin=origin,
        )
        budget_not_met = [stop.activity for stop in stops if by_category[stop.category_id].budget_not_met]
        no_place = [stop.activity for stop in stops if not stop.choices]
        notes = [
            Note("UNSUPPORTED_ACTIVITY", unsupported[:6]),
            Note("LEFT_OUT", list(dict.fromkeys([*no_slot, *misfiled, *arguments.left_out, *missing_slots]))[:6]),
            Note("BUDGET_NOT_MET", budget_not_met),
            Note("NO_PLACE", no_place),
        ]
        near_name = "Gần bạn" if context.vietnamese else "Near you"
        return ItineraryResult(
            area.name if area else near_name,
            stops,
            options,
            [note for note in notes if note.items],
            starts_near_user=arguments.near_me,
            outside_radius=any(ranking.outside_radius for ranking in rankings),
        )

    async def _ranked(
        self,
        caller: str,
        area_id: str | None,
        category_id: CategoryId,
        levels: tuple[str, ...],
        origin: Coordinates | None,
    ) -> _Ranking:
        params: dict[str, str] = {"categoryId": category_id}
        if area_id is not None:
            params["areaIds"] = area_id
        choices, outside_radius = await self._candidates(caller, params, category_id, origin)
        if not choices:
            return _Ranking([])

        affordable = {key: choice for key, choice in choices.items() if choice.place.price_level in levels}
        budget_not_met = bool(levels) and not affordable
        choices = affordable or choices
        ranked_ids: list[str] = []
        cold_start = False
        try:
            # NFR-15: Send candidate IDs and caller identity only.
            reply = await self._recommendations.ranked_places(
                caller, category_id=category_id, place_ids=list(choices), limit=_RANKED_LIMIT
            )
            ranked_ids = [place.place_id for place in reply.items if place.place_id in choices]
            cold_start = reply.cold_start
        except DataUnavailableError:
            # Catalog order also fills gaps left by places the caller has already reviewed.
            pass

        catalog_order = sorted(
            choices.values(),
            key=lambda choice: (
                choice.place.rating if choice.place.rating is not None else -1,
                choice.place.review_count,
            ),
            reverse=True,
        )
        ordered_ids = list(dict.fromkeys([*ranked_ids, *(choice.place.place_id for choice in catalog_order)]))
        return _Ranking(
            [choices[key] for key in ordered_ids[:_RANKED_LIMIT]], cold_start, budget_not_met, outside_radius
        )

    async def _candidates(
        self,
        caller: str,
        params: dict[str, str],
        category_id: CategoryId,
        origin: Coordinates | None,
    ) -> tuple[dict[str, Choice], bool]:
        if origin is not None:
            nearby, outside_radius = await nearby_places(
                self._post, caller, params, origin, radius_meters=5000, limit=20
            )
            return {
                row.place.place_id: Choice(
                    PlaceFacts(**row.place.model_dump(), distance_meters=row.rounded_meters), row.coordinates
                )
                for row in nearby
                if row.place.category_id == category_id
            }, outside_radius

        rows = await self._post.catalog_search(caller, params, size=_CATALOG_LIMIT)
        choices: dict[str, Choice] = {}
        for row in rows:
            # BR-37 / BR-40: active, unmerged catalog locations with public coordinates only.
            place, point = row.visible_place(), row.location
            if place is None or point is None or point.latitude is None or point.longitude is None:
                continue
            if place.category_id == category_id:
                choices[place.place_id] = Choice(PlaceFacts(**place.model_dump()), (point.latitude, point.longitude))
        return choices, False

"""Plan a personalized outing.

Bước 1: Resolve the area and diversify the requested stops.
Bước 2: Load, filter and rank catalog places by category.
Bước 3: Build options and report omissions.
"""

import asyncio
import re
from collections import Counter
from dataclasses import dataclass
from typing import Annotated

from pydantic import Field

from app.clients.models import CategoryId
from app.clients.post_service import PostService
from app.clients.recommendation_service import RecommendationService
from app.errors import DataUnavailableError
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.itinerary_result import Choice, ItineraryResult, Note, Stop
from app.tools.itinerary_route import Candidate, route_options
from app.tools.my_recommendations import infer_category_from_question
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
    area_id: str = Field(alias="areaId", min_length=1, max_length=80)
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
        if infer_category_from_question(label) == stop.category_id:
            stops.append(stop.model_copy(update={"named": True}))
        elif label in listed or _UNSUPPORTED.search(label):
            # "ra công viên" repeats the listed "công viên".
            if not any(known in label or label in known for known in listed):
                unsupported.append(stop.activity)
                listed.add(label)
        else:
            stops.append(stop)
    return stops, unsupported, left_out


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


class PlanItinerary(Command[ItineraryArguments]):
    name = "plan_itinerary"
    description = (
        "Plan an outing in areaId (district or catalog area). Send up to four stops in order, "
        "with categoryId, activity, named (true if explicitly requested) and optional time in HH:MM. "
        "Omit unsupported activities from stops and list them in unsupported. "
        "List activities after the first four in leftOut and pass a stated per-person VND budget as budgetPerPerson."
    )
    status = "Đang lên lịch đi chơi..."
    arguments = ItineraryArguments

    def __init__(self, post: PostService, recommendations: RecommendationService) -> None:
        self._post = post
        self._recommendations = recommendations

    async def run(self, context: ToolContext, arguments: ItineraryArguments) -> ToolResult:
        # Bước 1: Reuse the area matcher so the display name comes from the catalog.
        area = await resolve_area(self._post, context.caller, arguments.area_id)
        if area is None:
            return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
        supported, unsupported, misfiled = _split_stops(arguments)
        activities, no_slot = _activities(supported, vietnamese=context.vietnamese)

        # Bước 2: Fetch each category once, even for repeated named stops.
        levels = _affordable_levels(arguments.budget_per_person)
        categories = list(dict.fromkeys(activity.category for activity in activities))
        rankings = await asyncio.gather(
            *(self._ranked(context.caller, area.id, category, levels) for category in categories)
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
        )
        budget_not_met = [stop.activity for stop in stops if by_category[stop.category_id].budget_not_met]
        no_place = [stop.activity for stop in stops if not stop.choices]
        notes = [
            Note("UNSUPPORTED_ACTIVITY", unsupported),
            Note("LEFT_OUT", [*no_slot, *misfiled, *arguments.left_out]),
            Note("BUDGET_NOT_MET", budget_not_met),
            Note("NO_PLACE", no_place),
        ]
        return ItineraryResult(area.name, stops, options, [note for note in notes if note.items])

    async def _ranked(self, caller: str, area_id: str, category_id: CategoryId, levels: tuple[str, ...]) -> _Ranking:
        rows = await self._post.catalog_search(
            caller, {"areaIds": area_id, "categoryId": category_id}, size=_CATALOG_LIMIT
        )
        choices: dict[str, Choice] = {}
        for row in rows:
            # BR-37 / BR-40: active, unmerged catalog locations with public coordinates only.
            place, point = row.visible_place(), row.location
            if place is None or point is None or point.latitude is None or point.longitude is None:
                continue
            if place.category_id == category_id:
                choices[place.place_id] = Choice(PlaceFacts(**place.model_dump()), (point.latitude, point.longitude))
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
        return _Ranking([choices[key] for key in ordered_ids[:_RANKED_LIMIT]], cold_start, budget_not_met)

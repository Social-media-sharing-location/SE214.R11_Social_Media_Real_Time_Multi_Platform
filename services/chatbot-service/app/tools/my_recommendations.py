"""Personalized places from stored review evidence.

Bước 1: Resolve location and catalog filters.
Bước 2: Rank eligible places that the caller has not reviewed.
Bước 3: Project reasons and rounded distances into the answer.
"""

import re
import unicodedata
from dataclasses import dataclass
from typing import Any

from pydantic import Field

from app.clients.models import CategoryId
from app.clients.post_service import PostService
from app.clients.recommendation_service import Intent, RecommendationService
from app.safety.guardrails import check_input_guardrail
from app.safety.links import clean_label, place_reference
from app.safety.text import fold
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult
from app.tools.intents import mentions_surroundings, taste_recommendation_intent
from app.tools.nearby import nearby_places
from app.tools.search_places import resolve_area

_UNICODE_CATEGORY_HINTS: tuple[tuple[CategoryId, re.Pattern[str]], ...] = (
    (
        "cafe",
        re.compile(
            r"\b(cà phê|cafe|coffee|trà sữa|trà chanh|trà đá|matcha|latte|bánh ngọt|đồ uống|quán nước|tiệm trà)\b"
        ),
    ),
    (
        "restaurant-food",
        re.compile(
            r"\b(quán ăn|nhà hàng|ăn uống|ăn trưa|ăn tối|ăn sáng|ăn vặt|đồ ăn|món ăn|quán nhậu|hải sản|"
            r"phở|bún|hủ tiếu|lẩu|nướng|cơm|bánh mì|bánh xèo|ramen|sushi|restaurant|food|dinner|lunch)\b"
        ),
    ),
    (
        "fashion-store",
        re.compile(
            r"\b(thời trang|quần áo|mua áo|mua váy|váy|giày|local brand|mua sắm|shop đồ|"
            r"cửa hàng quần áo|fashion|clothing|boutique)\b"
        ),
    ),
)

# ASCII-folded fallback avoids ambiguous bare stems like "pho" (thành phố), "lau" (ngồi lâu/lầu 2), "mua do" (đồ uống).
_ASCII_CATEGORY_HINTS: tuple[tuple[CategoryId, re.Pattern[str]], ...] = (
    (
        "cafe",
        re.compile(
            r"\b(ca phe|cafe|coffee|tra sua|tra chanh|tra da|matcha|latte|banh ngot|do uong|quan nuoc|tiem tra)\b"
        ),
    ),
    (
        "restaurant-food",
        re.compile(
            r"\b(quan an|nha hang|an uong|an trua|an toi|an sang|an vat|do an|mon an|quan nhau|hai san|"
            r"quan pho|an pho|quan lau|an lau|hu tieu|banh mi|banh xeo|com tam|com binh dan|"
            r"bun bo|bun dau|bun cha|ramen|sushi|restaurant|food|dinner|lunch)\b"
        ),
    ),
    (
        "fashion-store",
        re.compile(
            r"\b(thoi trang|quan ao|mua ao|mua sam|shop do|shop quan ao|cua hang quan ao|"
            r"local brand|fashion|clothing|boutique|mua do(?!\s+(?:an|uong)))\b"
        ),
    ),
)


def infer_category_from_question(question: str) -> CategoryId | None:
    """Return a single unambiguous place category implied by the user's question, else None."""
    lowered = question.casefold()
    folded = unicodedata.normalize("NFKD", lowered.replace("đ", "d"))
    ascii_text = "".join(ch for ch in folded if not unicodedata.combining(ch))
    matched: set[CategoryId] = set()
    for category, pattern in _UNICODE_CATEGORY_HINTS:
        if pattern.search(lowered):
            matched.add(category)
    for category, pattern in _ASCII_CATEGORY_HINTS:
        if pattern.search(ascii_text):
            matched.add(category)
    return next(iter(matched)) if len(matched) == 1 else None


# Matches a follow-up task in the same question: "gợi ý quán hợp gu rồi so sánh hai quán đầu".
_NEEDS_MORE = re.compile(r"\b(?:so sanh|len lich|lich trinh|chi tiet|compare|plan|itinerary|details)\b")
_ASPECT_REASON = re.compile(r"\d+ (?:positive reviews? about|bài đánh giá tích cực về) (.+)")


@dataclass
class RecommendationsResult(ToolResult):
    cold_start: bool = False
    reasons: dict[str, tuple[str, list[str]]] | None = None

    def model_facts(self) -> dict[str, Any]:
        reasons = self.reasons or {}
        return {
            "coldStart": self.cold_start,
            self.kind: [
                {**place.payload(), "shortReason": reasons[place.place_id][0], "reasons": reasons[place.place_id][1]}
                if place.place_id in reasons
                else place.payload()
                for place in self.places
            ],
        }

    def final_answer(self, vietnamese: bool, question: str) -> str | None:
        # The list with one verified reason per place is the whole answer. A second model call would only repeat it.
        if self.error is None and self.places and not _NEEDS_MORE.search(fold(question)):
            return self.answer_note(vietnamese)
        return super().final_answer(vietnamese, question)

    def answer_note(self, vietnamese: bool) -> str | None:
        if not self.cold_start and not self.reasons:
            return None
        if self.cold_start:
            intro = "Bạn chưa có đánh giá để mình học gu." if vietnamese else "You have no reviews to learn from yet."
            if self.places:
                intro += (
                    " Các gợi ý địa điểm mới dựa trên điểm cộng đồng."
                    if vietnamese
                    else " These new places are based on community ratings."
                )
        else:
            intro = (
                "Đây là những địa điểm bạn chưa đánh giá."
                if vietnamese
                else "These are places you haven't reviewed yet."
            )
        if self.outside_radius:
            intro += (
                " Các địa điểm gần nhất nằm ngoài bán kính 5 km."
                if vietnamese
                else " The closest places are outside the 5 km radius."
            )
        rows = []
        for place in self.places:
            short, reasons = (self.reasons or {}).get(place.place_id, ("", []))
            reason = next(
                (item for item in reasons if re.search(r"\b(?:about|về)\b", item)),
                next(iter(reasons), short),
            )
            # Reasons come from ranking templates. Keep the aspect label, and leave ratings/counts to the cards.
            if not self.cold_start and (match := _ASPECT_REASON.fullmatch(reason)):
                label = clean_label(match[1])
                reason = (
                    f"Vì bạn quan tâm đến {label} và nơi này được đánh giá tốt về điểm đó"
                    if vietnamese
                    else f"You care about {label}, and this place gets positive reviews for it"
                )
            elif self.cold_start or re.search(r"\d", reason):
                reason = "Gợi ý dựa trên đánh giá cộng đồng" if vietnamese else "Suggested based on community reviews"
            else:
                reason = clean_label(reason)
            if not reason or check_input_guardrail(reason):
                reason = "Gợi ý theo hồ sơ gu của bạn" if vietnamese else "Suggested from your taste profile"
            rows.append(f"- {place_reference(place.link, clean_label(place.name))} — {reason.rstrip('.')}.")
        return "\n".join([intro, *rows])


class RecommendationArguments(Arguments):
    intent: Intent | None = None
    category_id: CategoryId | None = Field(default=None, alias="categoryId")
    near_me: bool = Field(default=False, alias="nearMe")
    area_id: str | None = Field(default=None, alias="areaId", min_length=1, max_length=80)


class MyRecommendations(Command[RecommendationArguments]):
    name = "my_recommendations"
    description = (
        "Get the caller's personalized recommendations. "
        "Optional intent: study, date, quick, chill. "
        "Optional categoryId: cafe, restaurant-food, fashion-store to filter by place type. "
        "nearMe requests nearby recommendations; areaId filters to a district."
    )
    status = ("Đang tìm gợi ý dành cho bạn...", "Finding recommendations for you...")
    guidance = (
        "Gợi ý địa điểm mới hợp gu từ đánh giá của người dùng, dùng categoryId nếu có loại địa điểm, nearMe nếu cần "
        "vị trí, areaId nếu có khu vực. Nói lý do phù hợp cho từng nơi từ dữ liệu trả về. Với coldStart, nói chưa "
        "có đánh giá để học gu và gợi ý dựa trên điểm cộng đồng. Ví dụ: Tìm quán hợp gu mình; "
        "Recommend new places near me based on my reviews."
    )
    intent = taste_recommendation_intent()
    arguments = RecommendationArguments

    def __init__(self, recommendations: RecommendationService, post: PostService) -> None:
        self._post = post
        self._recommendations = recommendations

    def prepare_arguments(self, raw: Any, question: str) -> Any:
        if not isinstance(raw, dict):
            return raw
        if raw.get("categoryId") is None and (category := infer_category_from_question(question)):
            raw = {**raw, "categoryId": category}
        # A forced tool call makes the model guess nearMe=true for "gợi ý quán hợp gu mình", and the app would ask for
        # the location for no reason. Only the user's own words decide.
        return {**raw, "nearMe": mentions_surroundings(fold(question))}

    async def run(self, context: ToolContext, arguments: RecommendationArguments) -> ToolResult:
        # Bước 1: NFR-15: restrict to catalog IDs. For example, 50 candidates can go to the API without any coordinates.
        if arguments.near_me and context.location is None:
            return ToolResult(error=context.missing_location_error)
        params = {"categoryId": arguments.category_id} if arguments.category_id else {}
        if arguments.area_id:
            area = await resolve_area(self._post, context.caller, arguments.area_id)
            if area is None:
                return ToolResult(error="UNKNOWN_OR_AMBIGUOUS_AREA")
            params["areaIds"] = area.id
        distances = {}
        candidate_ids = None
        outside_radius = False
        if arguments.near_me and context.location is not None:
            rows, outside_radius = await nearby_places(
                self._post, context.caller, params, context.location, radius_meters=5000, limit=50
            )
            distances = {row.place.place_id: row.rounded_meters for row in rows}
            candidate_ids = list(distances)
            if not candidate_ids:
                return ToolResult(empty_reason="NO_PLACES_NEARBY")
        elif arguments.area_id:
            rows = await self._post.catalog_search(context.caller, params, size=50)
            candidate_ids = [place.place_id for row in rows if (place := row.visible_place())]
            if not candidate_ids:
                return ToolResult()

        # Bước 2: BR-09: ranking excludes places already reviewed by this caller.
        reply = await self._recommendations.ranked_places(
            context.caller,
            arguments.intent,
            category_id=arguments.category_id,
            place_ids=candidate_ids,
            locale="vi" if context.vietnamese else "en",
        )
        allowed_ids = set(candidate_ids or ())
        places = [
            place
            for place in reply.items
            if (candidate_ids is None or place.place_id in allowed_ids)
            and (arguments.category_id is None or place.category_id in (None, arguments.category_id))
        ]

        # Bước 3: no review previews or reviewer identities enter the result. The card has no reason field.
        return RecommendationsResult(
            cold_start=reply.cold_start,
            places=[
                PlaceFacts(
                    **place.model_dump(exclude={"reasons", "short_reason"}),
                    distance_meters=distances.get(place.place_id),
                )
                for place in places
            ],
            reasons={
                place.place_id: (place.short_reason, [item[:500] for item in place.reasons[:3]])
                for place in places
                if place.reasons or place.short_reason
            },
            outside_radius=outside_radius,
        )

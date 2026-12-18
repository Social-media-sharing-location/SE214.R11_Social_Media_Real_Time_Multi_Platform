"""Tools · recommendations Command · return personalized places on demand."""

import re
import unicodedata
from dataclasses import dataclass, field
from typing import Any

from pydantic import Field

from app.clients.http import capture_ranking
from app.clients.models import CategoryId
from app.clients.recommendation_service import Intent, RecommendationService
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult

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


class RecommendationArguments(Arguments):
    intent: Intent | None = None
    category_id: CategoryId | None = Field(default=None, alias="categoryId")


@dataclass
class RankedResult(ToolResult):
    feedback: dict[str, dict[str, Any]] = field(default_factory=dict)

    def event_payload(self) -> dict[str, Any]:
        # Ranking identifiers belong only to the UI event, never to the LLM context.
        payload = super().event_payload()
        if self.feedback:
            payload["feedback"] = self.feedback
        return payload


class MyRecommendations(Command[RecommendationArguments]):
    name = "my_recommendations"
    description = (
        "Get the caller's personalized recommendations. "
        "Optional intent: study, date, quick, chill. "
        "Optional categoryId: cafe, restaurant-food, fashion-store to filter recommendations by place type."
    )
    status = "Đang tìm gợi ý dành cho bạn..."
    arguments = RecommendationArguments

    def __init__(self, recommendations: RecommendationService) -> None:
        self._recommendations = recommendations

    async def run(self, context: ToolContext, arguments: RecommendationArguments) -> ToolResult:
        with capture_ranking() as ranking:
            places = await self._recommendations.recommendations(
                context.caller, arguments.intent, category_id=arguments.category_id
            )
        positions = {place.place_id: index for index, place in enumerate(places, 1)}
        if arguments.category_id is not None:
            places = [place for place in places if place.category_id in (None, arguments.category_id)]
        return RankedResult(
            places=[PlaceFacts(**place.model_dump()) for place in places],
            feedback={
                place.place_id: {**ranking, "position": positions[place.place_id]} for place in places if ranking
            },
        )

"""Read and summarize the caller's stored taste profile.

Bước 1: Read the profile without triggering review analysis.
Bước 2: Describe category shares and the first five aspects in plain language.
"""

import json
import re
from dataclasses import dataclass, field

from app.clients.recommendation_service import RecommendationService, TasteReply
from app.safety.guardrails import check_input_guardrail, clean_visible
from app.safety.links import clean_label
from app.safety.text import fold
from app.tools.base import Arguments, Command, ToolContext, ToolResult
from app.tools.intents import asks_for_places

_CATEGORIES = {
    "cafe": ("cà phê", "cafés"),
    "restaurant-food": ("ăn uống", "food and dining"),
    "fashion-store": ("thời trang", "fashion"),
}


def _share_words(share: float, vietnamese: bool) -> str:
    # Shares are between 0 and 1. A 0.52 share reads as "khoảng một nửa", without false precision.
    if share == 1:
        wording = ("toàn bộ", "all")
    elif share >= 0.65:
        wording = ("phần lớn", "most")
    elif share > 0.55:
        wording = ("hơn một nửa", "more than half")
    elif share >= 0.45:
        wording = ("khoảng một nửa", "about half")
    elif share >= 0.20:
        wording = ("một phần đáng kể", "a substantial share")
    else:
        wording = ("một phần nhỏ", "a small share")
    return wording[0 if vietnamese else 1]


@dataclass
class TasteResult(ToolResult):
    profile: TasteReply = field(default_factory=lambda: TasteReply(total_reviews=0, category_mix=[], aspects=[]))

    def _labels(self) -> list[str]:
        # Labels can be derived from reviews. Drop markup and links before inserting them in prose.
        return [
            label
            for aspect in self.profile.aspects[:5]
            if (label := re.sub(r"[\x60*_\[\]<>~]", "", clean_label(clean_visible(aspect.label))).strip())
            and not check_input_guardrail(label)
        ]

    def model_text(self) -> str:
        return json.dumps(
            {
                "totalReviews": self.profile.total_reviews,
                "categoryMix": [row.model_dump(by_alias=True) for row in self.profile.category_mix],
                "aspects": self._labels(),
            },
            ensure_ascii=False,
        )

    def emits_event(self, *, standalone: bool) -> bool:
        return False

    def final_answer(self, vietnamese: bool, question: str) -> str | None:
        if asks_for_places(fold(question)):
            # "đề xuất quán hợp sở thích" wants places. Let the model continue with the recommendation tool.
            return None
        count = self.profile.total_reviews
        if not count:
            return (
                "Bạn chưa có đánh giá nào để mình nhận ra gu của bạn."
                if vietnamese
                else "You have no reviews yet for me to learn your taste from."
            )
        wording = (
            f"Gu của bạn dựa trên {count} bài đánh giá."
            if vietnamese
            else f"Your taste profile is based on {count} {'review' if count == 1 else 'reviews'}."
        )
        index = 0 if vietnamese else 1
        rows = [
            f"{_CATEGORIES[row.category_id][index]} ({_share_words(row.share, vietnamese)})"
            for row in self.profile.category_mix
            if row.category_id in _CATEGORIES
        ]
        if rows:
            wording += (
                (" Các nhóm bạn hay đánh giá gồm " if vietnamese else " Your review mix includes ")
                + ", ".join(rows)
                + "."
            )
        if labels := self._labels():
            wording += (
                (" Bạn thường quan tâm đến " if vietnamese else " You tend to care about ") + ", ".join(labels) + "."
            )
        return wording


class MyTaste(Command[Arguments]):
    name = "my_taste"
    description = "Read the caller's own taste profile from stored reviews. Takes no arguments."
    status = ("Đang xem gu của bạn...", "Reading your taste profile...")
    guidance = (
        "Dùng để giải thích gu hiện tại của người dùng, không dùng để tìm quán. "
        "Ví dụ: Gu của mình là gì? Mình thường thích kiểu không gian nào? What is my taste profile?"
    )
    intent = re.compile(
        r"\b(?:(?:gu|so thich) (?:cua )?(?:minh|toi|em) (?:la gi|the nao|nhu the nao)|"
        r"(?:xem|doc|phan tich) (?:giup minh )?(?:gu|so thich) (?:cua )?(?:minh|toi|em)|"
        r"(?:minh|toi|em) (?:thuong|hay) thich (?:gi|kieu|loai)|"
        r"(?:what(?: is|'s)|show me) my (?:taste|preferences)|what (?:kind of places )?do i (?:usually )?like)\b"
    )
    arguments = Arguments

    def __init__(self, recommendations: RecommendationService) -> None:
        self._recommendations = recommendations

    async def run(self, context: ToolContext, arguments: Arguments) -> ToolResult:
        return TasteResult(profile=await self._recommendations.taste(context.caller))

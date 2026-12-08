"""Safety · review attribution · answer author questions from the BR-09 projection."""

import re
from collections import Counter

from app.safety.links import clean_label
from app.safety.text import fold
from app.tools.base import ToolResult

# Matches folded "ai viet review nay". Skips "review nay hay khong".
_AUTHOR_QUESTION = re.compile(
    r"\b(?:ai (?:da )?(?:viet|dang|gui|danh gia|review|nhan xet)|"
    r"(?:danh tinh|tac gia|nguoi (?:da )?(?:viet|dang|de lai|danh gia|nhan xet))|(?:cua|la) ai|"
    r"who\b.{0,50}\b(?:wrote|posted|reviewed|author)|(?:reviewer|author))\b"
)
# Matches "quan" and "1" separately in "quan_1". Skips "_".
_REVIEW_WORD = re.compile(r"[^\W_]+")


def _normalize_review_text(text: str) -> str:
    return " ".join(_REVIEW_WORD.findall(fold(text)))


def review_attribution(raw_question: str, results: list[ToolResult]) -> str | None:
    question = _normalize_review_text(raw_question)
    if not _AUTHOR_QUESTION.search(question):
        return None
    # BR-09: attribute only a uniquely identified review, and only from the visible author projection.
    reviews = {review.review_id: review for result in results for review in result.reviews}
    question_words = Counter(question.split())
    matches = []
    for review in reviews.values():
        text = _normalize_review_text(review.text)
        words = text.split()
        overlap = (Counter(words) & question_words).total()
        # For "rev-1", matches "review rev-1" and skips "rev-10".
        review_id_pattern = rf"(?<![\w-]){re.escape(review.review_id)}(?![\w-])"
        by_id = re.search(review_id_pattern, raw_question, re.IGNORECASE)
        by_text = bool(text) and f" {text} " in f" {question} "
        # Compare shared word occurrences to 70% of the review length using integer arithmetic.
        by_overlap = len(words) >= 3 and overlap * 10 >= len(words) * 7
        if by_id or by_text or by_overlap:
            matches.append(review)

    # A generic question like "Ai viết review này?" can still refer to the only review available.
    candidates = matches or list(reviews.values())
    name = clean_label(candidates[0].author_name or "") if len(candidates) == 1 else ""
    return (
        f"Review này do {name} viết."
        if name
        else "Mình không thể xác định ai viết review này từ thông tin bạn được phép xem."
    )

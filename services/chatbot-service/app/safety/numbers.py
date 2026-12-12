"""Safety · numeric grounding · verify claims and rebuild answers from visible place facts."""

import re
from decimal import Decimal

from app.safety.links import BARE_URL, clean_label, place_name_pattern, place_reference
from app.safety.number_words import spoken_numbers
from app.safety.text import line_body_start, remove_empty_sections, sentences, visible_prose
from app.tools.base import PlaceFacts

# Match grouped thousands before ordinary decimals, with an optional decimal part in the other style.
_NUMBER = re.compile(
    r"[+\-\N{MINUS SIGN}]?(?:"
    r"(?P<dot_grouped>\d{1,3}(?:\.\d{3})+(?:,\d+)?)(?!\d)|"
    r"(?P<comma_grouped>\d{1,3}(?:,\d{3})+(?:\.\d+)?)(?!\d)|"
    r"\d+(?:[.,]\d+)?)"
)
# Matches "sao" or "reviews". Skips "km".
_SCORE_UNIT = r"(?:điểm|sao|lượt|rating|score|stars?|reviews?)"
# Matches "24/7" and "rating 4/5". Skips "4/5 stars" so it stays a numeric claim.
_SLASH_NOTATION = re.compile(
    rf"(?P<score>\b{_SCORE_UNIT}\b[: \t]+)?\b\d+/\d+\b(?![ \t]*{_SCORE_UNIT}\b)",
    re.IGNORECASE,
)
# Matches "Quận 1", "tầng 2" and "đường số 5". Skips "4,3 sao" and "Quận 1,5" (a decimal is still a claim).
# An identifier such as a district or floor number is an address label, not a rating or review count (BR-09).
_LOCATION_NUMBER = re.compile(
    r"\b(?:quận|district|phường|ward|tầng|floor|lầu|tòa|block|hẻm|alley|đường số)[ \t]*\d+\b(?![.,]\d)",
    re.IGNORECASE,
)


def _numbers(text: str) -> set[Decimal]:
    numbers = set()
    for match in _NUMBER.finditer(text):
        token = match[0].replace("\N{MINUS SIGN}", "-")
        if match["dot_grouped"]:
            token = token.replace(".", "")
        elif match["comma_grouped"]:
            token = token.replace(",", "")
        numbers.add(Decimal(token.replace(",", ".")))
    return numbers


def _filter_numbered_sentences(line: str, allowed: set[Decimal], place_names: re.Pattern[str]) -> str:
    body_start = line_body_start(line)
    kept = []
    for sentence in sentences(line[body_start:]):
        # Navigation, returned names (a cafe may be called "Năm Sao" or "Cafe 22") and ordinary slash notation
        # do not make numeric claims.
        prose = place_names.sub(" ", " ".join(BARE_URL.sub(" ", sentence).split()))
        prose = _SLASH_NOTATION.sub(lambda token: token[0] if token["score"] else " ", prose)
        prose = _LOCATION_NUMBER.sub(" ", prose)
        # "bốn phẩy chín sao" claims 4,9 exactly like the digits would.
        claimed = _numbers(prose) | spoken_numbers(prose)
        if claimed <= allowed:
            kept.append(sentence)
    content = "".join(kept).strip()
    if not content.strip(" \t*_~`#:"):
        return ""
    return line[:body_start] + content


def _format_average(score: float) -> str:
    return f"{score:.1f}".removesuffix(".0").replace(".", ",")


def grounded_answer(places: list[PlaceFacts]) -> str:
    if not places:
        return "Mình chưa có dữ liệu địa điểm để xác nhận. Bạn muốn tìm theo tên hay khu vực nào?"
    rows = []
    for place in places:
        rating = f"{place.rating:g} sao".replace(".", ",") if place.rating is not None else "chưa có điểm"
        facts = [f"{rating}, {place.review_count} lượt đánh giá"]
        address = ", ".join(
            part for segment in clean_label(place.address or "").split(",") if (part := segment.strip())
        )
        if address:
            facts.append(address)
        averages = [
            f"{name} {_format_average(item.average_score)}"
            for item in place.attributes
            if (name := clean_label(item.name))
        ]
        if averages:
            facts.append(", ".join(averages))
        labels = [label for item in place.aspects if (label := clean_label(item.label))]
        if labels:
            facts.append("Chủ đề review: " + ", ".join(labels))
        rows.append(place_reference(place.link, clean_label(place.name)) + " · " + " · ".join(facts))
    return "\n".join(rows)


def _allowed_numbers(question: str, places: list[PlaceFacts]) -> set[Decimal]:
    # A number the user wrote, in digits or words ("quán năm sao"), may be echoed back.
    allowed = _numbers(question) | spoken_numbers(question)
    for place in places:
        allowed.add(Decimal(place.review_count))
        if place.rating is not None:
            allowed.add(Decimal(str(place.rating)))
        allowed.update(_numbers(place.price_level or ""))
        # Catalog house numbers and districts are verified facts too.
        allowed.update(_numbers(place.name))
        allowed.update(_numbers(place.address or ""))
        if place.area is not None:
            allowed.update(_numbers(place.area.name or ""))
        for attribute in place.attributes:
            allowed.update(_numbers(_format_average(attribute.average_score)))
    return allowed


def verify_numbers(question: str, original_answer: str, places: list[PlaceFacts]) -> tuple[str, bool]:
    allowed = _allowed_numbers(question, places)
    names = place_name_pattern([clean_label(place.name) for place in places])
    lines = [_filter_numbered_sentences(line, allowed, names) for line in original_answer.splitlines()]
    answer = remove_empty_sections(lines)
    original_prose = visible_prose(original_answer)
    kept_prose = visible_prose(answer)
    # A surviving invitation cannot stand in for the place facts removed by numeric filtering.
    lost_context = len(kept_prose) < len(original_prose) and (
        len(kept_prose) * 2 < len(original_prose) or (bool(places) and not names.search(kept_prose))
    )
    return answer, lost_context

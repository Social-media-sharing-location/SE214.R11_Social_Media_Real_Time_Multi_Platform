"""Shared phrases for overlapping location and taste intents (matched against folded questions)."""

import re

_NEAR = (
    r"\b(?:gan (?:day|toi|minh|em|cho minh|vi tri)|quanh (?:day|minh|toi|cho)|sat cho (?:minh|toi|em)|"
    r"(?:quan|cho|shop|ca phe|cafe|nha hang|cua hang) gan nhat|"
    r"(?:lay|xem|check|ktra) vi tri(?! (?:cua (?!minh\b|toi\b|em\b)|quan\b|nha hang\b))|"
    r"(?:dung|ngoi|o) (?:ngay )?(?:o )?(?:day|cho nay)|(?:dinh vi|gps)(?! cua quan\b)|"
    r"vi tri (?:hien tai|cua (?:minh|toi|em))|near(?:by| me)|around (?:me|here)|(?:my|current) location)\b"
)
_PLACES = (
    r"\b(?:goi y|tim|kiem|quan|dia diem|cho nao|ca phe|cafe|coffee|nha hang|cua hang|"
    r"find|suggest|recommend|eat|restaurants?|places?|cafes?|shops?|malls?)\b"
)
_TASTE = (
    r"\b(?:(?:hop|dung|theo) (?:voi )?(?:gu|so thich)|gu (?:cua )?(?:minh|toi|em)|so thich cua (?:minh|toi)|"
    r"hop (?:voi )?(?:minh|toi|em)|dua (?:vao|tren|theo) (?:\w+ ){0,2}(?:review|danh gia) (?:cua )?(?:minh|toi|em)|"
    r"my (?:taste|preferences|reviews)|for my taste)\b"
)
_RECOMMEND = r"\b(?:goi y|de xuat|tim|kiem|cho nao|quan (?:\w+ )?nao|shop nao|suggest|recommend|find|new places?)\b"
_PLAN = r"\b(?:lich trinh|lich di choi|itinerary|outing|day out)\b"


# "quán gần đây" is a place. "dạo gần đây mình bận" and "review gần đây nhất" are times.
_RECENTLY = re.compile(r"\b(?:dao|moi) gan day|gan day,? (?:nhat|minh|toi|em)\b|(?:review|danh gia) gan day\b")


def mentions_surroundings(folded_question: str) -> bool:
    """Let the server switch on nearMe when the user said so and the model left it out."""
    return re.search(_NEAR, _RECENTLY.sub(" ", folded_question)) is not None


def nearby_search_intent() -> re.Pattern[str]:
    # “quán gần tôi hợp gu” goes to personalized recommendations; “lịch trình gần tôi” goes to the planner.
    return re.compile(rf"^(?!.*(?:{_TASTE}|{_PLAN}))(?=.*{_NEAR}).*{_PLACES}")


def taste_recommendation_intent() -> re.Pattern[str]:
    # “recommend based on my reviews” is a request for new places, even though it mentions own reviews.
    return re.compile(rf"^(?!.*{_PLAN})(?=.*{_TASTE}).*{_RECOMMEND}")


def asks_for_places(folded_question: str) -> bool:
    return re.search(_RECOMMEND, folded_question) is not None


def current_location_intent() -> re.Pattern[str]:
    # “vị trí của quán X” lacks a personal anchor. A location plus a search belongs to the search tool.
    return re.compile(
        rf"^(?!.*(?:{_PLAN}|{_RECOMMEND}.*(?:quan|dia diem|places?|cafes?|shops?))).*\b(?:"
        r"(?:minh|toi|em|tao) (?:dang )?(?:dung |ngoi )?o (?:dau|quan nao|khu nao|khu vuc nao)|"
        r"(?:lay|xem|kiem tra|ktra|xac dinh|check) (?:\w+ ){0,4}vi tri(?: hien tai)?"
        r"(?: (?:cua )?(?:minh|toi|em))?(?! (?:cua|quan|nha hang|dia diem)\b)|"
        r"where am i|what (?:area|district) am i in|(?:get|check|show|find) my (?:current )?location)\b"
    )

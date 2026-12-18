"""Write the short itinerary answer from verified catalog facts."""

import re

from app.safety.links import clean_label, place_reference
from app.tools.itinerary_result import ItineraryResult, NoteCode

_NOTES: dict[NoteCode, tuple[str, str]] = {
    "UNSUPPORTED_ACTIVITY": ("Ứng dụng chưa hỗ trợ", "The app does not yet support"),
    "LEFT_OUT": ("Chưa xếp được vào lịch (tối đa bốn điểm dừng):", "Not scheduled (four stops at most):"),
    "BUDGET_NOT_MET": (
        "Chưa tìm được địa điểm có mức giá phù hợp cho",
        "No places with a matching price level were found for",
    ),
    "NO_PLACE": ("Chưa tìm được địa điểm cho", "No places were found for"),
}
# Escape Markdown punctuation in area names and activity labels inserted as plain text.
_MARKDOWN_MARKER = re.compile(r"([\\`*_\[\]<>~&])")


def _plain(value: str) -> str:
    return _MARKDOWN_MARKER.sub(r"\\\1", clean_label(value))


def itinerary_answer(result: ItineraryResult, *, vietnamese: bool) -> str:
    area = _plain(result.area_name)
    count = len(result.options)
    if result.options:
        places = {place.place_id: place for place in result.places}
        links = " → ".join(
            place_reference(places[key].link, clean_label(places[key].name))
            for key in result.options[0].place_ids
            if key is not None
        )
        available = "is 1 option" if count == 1 else f"are {count} options"
        intro = (
            f"Có {count} lựa chọn ở {area}. Lựa chọn đầu tiên gồm {links}."
            if vietnamese
            else f"There {available} in {area}. The first option includes {links}."
        )
    elif vietnamese:
        intro = f"{area} chưa có đủ địa điểm để lên lịch trình. Bạn có thể thử khu vực khác."
    else:
        intro = f"{area} does not have enough places for an itinerary yet. Try another area."

    sentences = [intro]
    for note in result.notes:
        # Without any option, the intro already says that places are missing.
        if not result.options and note.code in ("NO_PLACE", "BUDGET_NOT_MET"):
            continue
        label = _NOTES[note.code][0 if vietnamese else 1]
        sentences.append(f"{label} {', '.join(_plain(item) for item in note.items)}.")
    if not result.options:
        return " ".join(sentences)
    if any(stop.suggested for stop in result.stops):
        sentences.append(
            "Các điểm dừng gợi ý được thêm để đa dạng lịch trình và bạn có thể bỏ chúng."
            if vietnamese
            else "Suggested stops add variety, and you can remove them."
        )
    sentences.append(
        "Ứng dụng chưa có giờ mở cửa, bạn nhớ kiểm tra trước khi đi."
        if vietnamese
        else "The app does not have opening hours, so check before you go."
    )
    return " ".join(sentences)

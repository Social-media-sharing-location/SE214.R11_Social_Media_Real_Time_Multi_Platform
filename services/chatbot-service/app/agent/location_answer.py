"""Write the location answers on the server, so the model cannot claim that it has no access to the location."""

import re

from app.safety.links import clean_label, place_reference
from app.safety.text import fold
from app.tools.my_location import MyLocationResult

# Matches the folded "tim 1 vai trung tam mua sam" and "len lich". Skips "minh dang dung o quan nao".
_WANTS_PLACES = re.compile(
    r"\b(tim|goi y|len lich|lap lich|lich trinh|an|uong|mua|ca phe|cafe|coffee|nha hang|cua hang|shop|"
    r"find|search|suggest|plan|eat|drink|buy|restaurants?|stores?|malls?)\b"
)


def asks_for_more_than_location(question: str) -> bool:
    """ "lấy vị trí của mình, tìm quán" needs a search after the location. "mình đang ở đâu" does not."""
    return _WANTS_PLACES.search(fold(question)) is not None


def _distance(meters: int, *, vietnamese: bool) -> str:
    # 150 -> "150 m", 1,250 -> "1,3 km" in Vietnamese and "1.3 km" in English.
    if meters < 1000:
        return f"{meters} m"
    kilometers = f"{meters / 1000:.1f}"
    return f"{kilometers.replace('.', ',') if vietnamese else kilometers} km"


def location_answer(result: MyLocationResult, *, vietnamese: bool) -> str:
    if not result.places:
        return (
            "Mình đã lấy được vị trí của bạn, nhưng ứng dụng chưa có địa điểm nào trong vòng 30 km quanh đó."
            if vietnamese
            else "I have your location, but the app has no places within 30 km of it yet."
        )
    nearest = result.places[0]
    place = place_reference(nearest.link, clean_label(nearest.name))
    distance = _distance(nearest.distance_meters or 0, vietnamese=vietnamese)
    if result.area_name is None:
        return (
            f"Mình đã lấy được vị trí của bạn. Địa điểm gần nhất trong ứng dụng là {place}, cách bạn khoảng "
            f"{distance}, nên mình chưa xác định được bạn đang ở khu vực nào."
            if vietnamese
            else f"I have your location. The nearest place in the app is {place}, about {distance} away, "
            "so I can't tell which area you are in."
        )
    area = clean_label(result.area_name)
    return (
        f"Bạn đang ở khoảng khu vực {area}, cách {place} khoảng {distance}. Mình đoán khu vực theo địa điểm gần nhất "
        "trong ứng dụng, không phải địa chỉ chính xác. Bạn muốn tìm quán quanh đây hay lên lịch đi chơi từ chỗ này?"
        if vietnamese
        else f"You are around {area}, about {distance} from {place}. I estimate the area from the nearest place in the "
        "app, so it is not an exact address. Would you like places nearby or an outing starting from here?"
    )


def location_denied_answer(*, vietnamese: bool) -> str:
    return (
        "Mình chưa lấy được vị trí, vì trình duyệt đang chặn hoặc trả lời quá lâu. Bạn bấm biểu tượng ở đầu thanh "
        "địa chỉ, cho phép Vị trí rồi hỏi lại nhé. Hoặc bạn cho mình biết tên quận, mình tìm ở đó luôn."
        if vietnamese
        else "I couldn't get your location, because the browser blocked it or took too long. Select the icon at the "
        "start of the address bar, allow Location and ask again. Or tell me a district and I'll search there."
    )

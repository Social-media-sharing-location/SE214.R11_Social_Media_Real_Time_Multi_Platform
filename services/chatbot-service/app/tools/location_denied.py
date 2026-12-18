"""Localized permission guidance for location-dependent tools."""


def location_denied_answer(*, vietnamese: bool) -> str:
    return (
        "Mình chưa lấy được vị trí, vì trình duyệt đang chặn hoặc trả lời quá lâu. Bạn bấm biểu tượng ở đầu thanh "
        "địa chỉ, cho phép Vị trí rồi hỏi lại nhé. Hoặc bạn cho mình biết tên quận, mình tìm ở đó luôn."
        if vietnamese
        else "I couldn't get your location, because the browser blocked it or took too long. Select the icon at the "
        "start of the address bar, allow Location and ask again. Or tell me a district and I'll search there."
    )

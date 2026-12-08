"""Exercise numeric grounding and fallback place mentions."""

import asyncio

import pytest

from app.safety.output_filters import GroundedNumbers, Output, PlaceMentions
from app.tools.base import PlaceFacts, ToolResult


def test_place_mention_fallback_lists_at_most_six_returned_places():
    places = [
        PlaceFacts(place_id=f"cafe-{number}", name=f"Góc Sách {number}", rating=5, review_count=1)
        for number in range(1, 8)
    ]
    prose = "Quán có không gian cà phê sân vườn."
    output = Output("Quán nào yên tĩnh học nhóm gần Thủ Đức?", prose, [ToolResult(places=places)])
    asyncio.run(PlaceMentions().handle(output))
    assert output.answer == prose + "\n\nĐịa điểm: " + ", ".join(
        f"[Góc Sách {number}](/places/cafe-{number})" for number in range(1, 7)
    )


@pytest.mark.parametrize(
    ("prose", "expected"),
    [
        ("Xanh Garden ở Thủ Đức yên tĩnh, hợp học nhóm.", "Xanh Garden ở Thủ Đức yên tĩnh, hợp học nhóm."),
        ("Điểm 4.9. Xanh Garden có không gian yên tĩnh.", "Xanh Garden có không gian yên tĩnh."),
        ("Đây là một quán hợp để học nhóm.", "Đây là một quán hợp để học nhóm."),
        (
            "Xem Xanh Garden tại /places/demo-cafe-123. Điểm 4,9 sao! Không gian yên tĩnh.",
            "Xem Xanh Garden tại /places/demo-cafe-123. Không gian yên tĩnh.",
        ),
    ],
    ids=["natural-prose", "unsupported-decimal-point", "spelled-out-number", "decimal-comma-and-link-id"],
)
def test_grounded_numbers_only_remove_sentences_with_unverified_numbers(prose, expected):
    place = PlaceFacts(place_id="demo-cafe-123", name="Xanh Garden", rating=5, review_count=1)
    output = Output("Quán nào yên tĩnh?", prose, [ToolResult(places=[place])])
    asyncio.run(GroundedNumbers().handle(output))
    assert output.answer == expected


def test_grounded_numbers_accept_rounded_facts_and_numbers_from_question():
    place = PlaceFacts(
        place_id="xanh",
        name="Xanh Garden",
        rating=5,
        review_count=1,
        price_level="2",
        attributes=[{"attributeId": "quiet-space", "name": "Không gian yên tĩnh", "averageScore": 4.6667}],
    )
    prose = "Quán hợp nhóm 6 người. Quán có 5 sao, 1 lượt đánh giá, độ yên tĩnh 4,7 và mức giá 2."
    output = Output("Có quán nào hợp nhóm 6 người?", prose, [ToolResult(places=[place])])
    asyncio.run(GroundedNumbers().handle(output))
    assert output.answer == prose


def test_grounded_numbers_accept_house_numbers_and_district_from_the_api_address():
    # Live regression: a good Gemini comparison was replaced because "15 Lý Tự Trọng, Quận 1" looked unverified.
    place = PlaceFacts(
        place_id="demo-cafe-thu-vien",
        name="Cà phê Thư Viện",
        rating=4.5,
        review_count=2,
        address="15 Lý Tự Trọng, Quận 1, TP.HCM",
        area={"id": "hcm-quan-1", "name": "Quận 1"},
    )
    prose = (
        "[Cà phê Thư Viện](/places/demo-cafe-thu-vien): Nằm tại 15 Lý Tự Trọng, Quận 1, giá trung bình.\n"
        "Bạn có thể chọn quán ở Quận 1 nếu muốn không gian tập trung."
    )
    output = Output("So sánh giúp mình", prose, [ToolResult(places=[place])])
    asyncio.run(GroundedNumbers().handle(output))
    assert output.answer == prose


def test_grounded_fallback_when_most_prose_is_removed_even_if_a_place_is_named():
    place = PlaceFacts(place_id="xanh", name="Xanh Garden", rating=5, review_count=1)
    prose = "Xanh Garden hợp học nhóm. Cả 99 lượt đánh giá đều nói có thể ngồi học ở đây suốt cả buổi chiều."
    output = Output("Quán nào yên tĩnh?", prose, [ToolResult(places=[place])])
    asyncio.run(GroundedNumbers().handle(output))
    assert output.answer == "[Xanh Garden](/places/xanh) · 5 sao, 1 lượt đánh giá"


def test_grounded_numbers_keep_digits_in_returned_place_names_and_remove_scores_written_with_slashes():
    place = PlaceFacts(place_id="goc-sach-1989", name="Góc Sách 1989", rating=5, review_count=1)
    prose = "**[Góc Sách 1989](/places/goc-sach-1989)** có không gian học/làm việc. Điểm 99/100."
    output = Output("Quán nào yên tĩnh học nhóm gần Thủ Đức?", prose, [ToolResult(places=[place])])
    asyncio.run(GroundedNumbers().handle(output))
    assert output.answer == "**[Góc Sách 1989](/places/goc-sach-1989)** có không gian học/làm việc."


def test_grounded_fallback_formats_averages_and_cleans_address_commas():
    places = [
        PlaceFacts(
            place_id="xanh",
            name="Xanh Garden",
            rating=5,
            review_count=1,
            address="12 Kha Vạn Cân, , Thủ Đức,, ",
            attributes=[{"attributeId": "quiet-space", "name": "Không gian yên tĩnh", "averageScore": 4.6667}],
        ),
        PlaceFacts(
            place_id="lang-im",
            name="Cà phê Lặng Im",
            rating=5,
            review_count=3,
            address=", ",
            attributes=[{"attributeId": "quiet-space", "name": "Không gian yên tĩnh", "averageScore": 5}],
        ),
    ]
    output = Output("Quán nào yên tĩnh?", "99 sao.", [ToolResult(places=places)])
    asyncio.run(GroundedNumbers().handle(output))
    rows = output.answer.splitlines()
    assert len(rows) == 2
    assert rows[0].startswith("[Xanh Garden](/places/xanh) · 5 sao, 1 lượt đánh giá")
    assert "12 Kha Vạn Cân, Thủ Đức" in rows[0] and rows[0].endswith("Không gian yên tĩnh 4,7")
    assert rows[1].startswith("[Cà phê Lặng Im](/places/lang-im) · 5 sao, 3 lượt đánh giá")
    assert rows[1].endswith("Không gian yên tĩnh 5")
    assert ",," not in output.answer and all(not row.endswith(",") for row in rows)

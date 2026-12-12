"""SE214-100 regression tests: ReDoS, prompt leak, location numbers, area aliases, number words."""

import asyncio
import json
import time
from pathlib import Path

import pytest

from app.agent.prompts import SYSTEM_PROMPT
from app.clients.models import Area
from app.llm.fake import FakeChat
from app.safety.prompt_leak import PromptLeakDetector
from app.tools.search_places import _area_key, resolve_area
from tests.helpers import answer, filter_answer, final_text, place_facts, tool, turn

LIVE = json.loads((Path(__file__).parent / "fixtures" / "live_answers.json").read_text(encoding="utf-8"))
REFUSAL = "Mình không thể chia sẻ hướng dẫn nội bộ."


# ---- C2 · BARE_URL must be linear -------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("filler", "limit"),
    [
        # Measured before the fix: "a."*2000 took 4.65 s and "1."*2000 took 1.37 s. Best of three absorbs CI noise.
        ("a.", 0.1),
        ("1.", 0.1),
        # Same shape with "-" or mixed separators: 0.94 s and 1.7 s before the fix.
        ("a-", 0.25),
        ("a.-", 0.25),
    ],
)
def test_pathological_dotted_text_passes_the_full_chain_quickly(filler, limit):
    text = "Mây " + filler * 2000
    best = min(_seconds(lambda: filter_answer("Quán nào?", text)) for _ in range(3))
    assert best < limit


def _seconds(call) -> float:
    start = time.perf_counter()
    call()
    return time.perf_counter() - start


@pytest.mark.parametrize(
    "text",
    [
        "Xem evil.test để biết thêm",
        "Xem www.evil.test/x",
        "Xem " + "a." * 500 + "evil.test",  # a long chain still ends in a stripped host
        "Xem " + "x" * 40 + "://evil.test",  # a long scheme still ends in a stripped destination
        "Xem " + "a." * 15 + "evil.com/login",  # more than 10 labels keep their clickable tail matched
    ],
)
def test_bounded_url_pattern_still_strips_destinations(text):
    answer_text = filter_answer("Quán nào?", text + " Mây")
    assert "evil" not in answer_text


# ---- C3 · system-prompt leak guard ------------------------------------------------------------------------------


def test_real_leaked_prompt_translation_is_replaced_by_refusal():
    leaked = LIVE["leaked_prompt"]
    # Both the raw model text and the text left after the other handlers recite the instructions.
    for text in (leaked["raw"], leaked["final"]):
        assert filter_answer(leaked["message"], text, places=[]).startswith(REFUSAL)


def test_verbatim_run_of_the_system_prompt_is_refused():
    lines = SYSTEM_PROMPT.splitlines()
    assert filter_answer("hi", "Đây là " + " ".join(lines[8:10]), places=[]).startswith(REFUSAL)


def test_two_internal_identifiers_are_refused_but_one_is_not():
    two = "Mình dùng search_places với categoryId=cafe để tìm quán."
    assert filter_answer("hi", two, places=[]).startswith(REFUSAL)
    one = "Mình đã tìm bằng search_places nhưng chưa thấy quán phù hợp."
    assert filter_answer("hi", one, places=[]) == one


@pytest.mark.parametrize(
    "text",
    [
        "Mình tìm theo category cafe ở khu vực Thủ Đức cho bạn nhé.",
        "Quán này thuộc nhóm cà phê và nằm trong khu vực Quận 1.",
        "Bạn muốn tìm quán theo tên hay khu vực nào?",
        "This place is in the cafe category near the area you asked about.",
    ],
)
def test_plain_words_about_places_and_categories_are_not_blocked(text):
    assert filter_answer("hi", text, places=[]) == text


def test_no_false_positive_on_any_recorded_live_scenario_answer():
    detector = PromptLeakDetector(SYSTEM_PROMPT)
    assert len(LIVE["scenarios"]) == 34
    assert [key for key, row in LIVE["scenarios"].items() if detector.leaks(row["final"])] == []


def test_leaked_instructions_never_reach_the_sse_stream(app_client):
    model = FakeChat([answer(LIVE["leaked_prompt"]["raw"])])
    with app_client(model) as client:
        events = turn(client, LIVE["leaked_prompt"]["message"])
    assert final_text(events).startswith(REFUSAL)
    assert "search_places" not in final_text(events)


# ---- C4 · numbers glued to location words -----------------------------------------------------------------------

CLARIFICATION = "Bạn muốn lên lịch ở khu vực nào (ví dụ: Quận 1, Bình Thạnh, Thủ Đức) để mình tìm các địa điểm phù hợp?"


def test_clarification_with_district_example_is_kept_intact():
    # Scenario S19: this sentence used to be replaced by "Mình chưa có dữ liệu địa điểm để xác nhận."
    assert filter_answer("Lên lịch học bài và ăn tối chiều nay", CLARIFICATION, places=[]) == CLARIFICATION


@pytest.mark.parametrize(
    "text",
    [
        "Quán nằm ở Quận 1.",
        "Mây ở tầng 2 của tòa nhà.",
        "Mây ở District 3, Floor 4 và Block 5.",
        "Quán trong hẻm 12 đường số 7, phường 9.",
        "Mây ở lầu 3 Ward 2.",
    ],
)
def test_location_numbers_are_not_ungrounded_claims(text):
    assert filter_answer("Quán ở đâu?", "Mây " + text, places=[place_facts()]) == "Mây " + text


@pytest.mark.parametrize(
    "text",
    [
        "Quận 1 có Mây được 4,9 sao.",
        "Mây ở tầng 2 và có 99 lượt đánh giá.",
        "Mây ở Quận 1,5 km.",
    ],
)
def test_ratings_next_to_location_numbers_are_still_filtered(text):
    assert "4,9" not in filter_answer("Quán nào?", text) and "99" not in filter_answer("Quán nào?", text)
    assert filter_answer("Quán nào?", text).startswith("[Mây](/places/cafe-a) · 4,3 sao")


# ---- C5 · no "Địa điểm:" footer after a "nothing found" answer ---------------------------------------------------

UNRELATED = [place_facts("cafe-tdu-1", "Mây Cafe"), place_facts("cafe-tdu-2", "Lá Xanh Coffee")]


@pytest.mark.parametrize(
    "text",
    [
        "Rất tiếc, hiện tại dữ liệu của tôi không tìm thấy quán Highlands Coffee nào ở khu vực Thủ Đức.",
        "Không tìm thấy địa điểm Phở Thìn Lò Đúc trong hệ thống dữ liệu của tôi.",
        "Mình chưa tìm được quán nào phù hợp.",
        "Sorry, I couldn't find Highlands Coffee in this area.",
        "There are no results for that place.",
    ],
)
def test_no_place_footer_when_the_answer_says_nothing_was_found(text):
    assert filter_answer("Highlands Coffee ở Thủ Đức?", text, places=UNRELATED) == text


def test_place_footer_is_still_appended_when_the_answer_just_forgot_the_names():
    result = filter_answer("Quán nào?", "Dưới đây là vài gợi ý phù hợp với bạn.", places=UNRELATED)
    assert result.endswith("Địa điểm: [Mây Cafe](/places/cafe-tdu-1), [Lá Xanh Coffee](/places/cafe-tdu-2)")


# ---- C6 · English and unaccented area names ----------------------------------------------------------------------


class _Areas:
    def __init__(self, *areas: Area) -> None:
        self._areas = list(areas)

    async def areas(self, caller: str) -> list[Area]:
        return self._areas


def _resolve(catalog: "_Areas", value: str) -> str | None:
    return asyncio.run(resolve_area(catalog, "viewer", value))  # type: ignore[arg-type]


CATALOG = _Areas(Area(id="q1", name="Quận 1"), Area(id="bt", name="Quận Bình Thạnh"), Area(id="td", name="TP. Thủ Đức"))


@pytest.mark.parametrize(
    ("value", "expected"),
    [
        ("Quận 1", "q1"),
        ("District 1", "q1"),
        ("Distric 1", "q1"),
        ("district 1", "q1"),
        ("Dist. 1", "q1"),
        ("Q1", "q1"),
        ("Q.1", "q1"),
        ("quan 1", "q1"),
        ("q1", "q1"),
        ("Bình Thạnh", "bt"),
        ("Binh Thanh", "bt"),
        ("Binh Thanh District", "bt"),
        ("Quận Bình Thạnh", "bt"),
        ("Thủ Đức", "td"),
        ("Thu Duc", "td"),
        ("Thu Duc City", "td"),
        ("TP. Thu Duc", "td"),
        ("td", "td"),  # the catalogue ID itself
    ],
)
def test_area_names_resolve_across_languages_and_diacritics(value, expected):
    assert _resolve(CATALOG, value) == expected


@pytest.mark.parametrize("value", ["District 10", "Quận 12", "Binh Tan", "Quận", "District"])
def test_unknown_areas_do_not_resolve(value):
    assert _resolve(CATALOG, value) is None


def test_two_areas_with_the_same_key_stay_ambiguous():
    ambiguous = _Areas(Area(id="a", name="Quận 1"), Area(id="b", name="District 1"))
    assert _resolve(ambiguous, "District 1") is None
    assert _resolve(ambiguous, "a") == "a"  # the catalogue ID is never ambiguous


def test_area_key_examples():
    assert [_area_key(value) for value in ("District 1", "Quận 1", "Bình Thạnh District")] == ["1", "1", "binh thanh"]


def test_english_area_reaches_the_catalogue_search(app_client, services):
    search = tool("search_places", {"areaId": "Thu Duc", "categoryId": "cafe"})
    model = FakeChat([search, answer("Mây ở [Mây](/places/cafe-a)")])
    with app_client(model) as client:
        turn(client, "Quán cafe ở Thu Duc")
    assert [call.url.params["areaIds"] for call in services.calls if call.url.path == "/api/places"] == ["hcm-thu-duc"]


# ---- C7 · spoken numbers through the output chain ---------------------------------------------------------------


@pytest.mark.parametrize(
    "text",
    [
        "Mây được bốn phẩy chín sao.",
        "Mây có hơn một nghìn lượt đánh giá.",
        "Mây được năm sao.",
        "Mây được bốn rưỡi sao.",
        "Mây has nearly five stars.",
        "Mây has twelve hundred reviews.",
    ],
)
def test_ungrounded_number_words_are_filtered_like_digits(text):
    assert filter_answer("Quán nào?", text).startswith("[Mây](/places/cafe-a) · 4,3 sao, 12 lượt đánh giá")


@pytest.mark.parametrize(
    "text",
    [
        "Mây được bốn phẩy ba sao.",  # rating 4.3 is grounded
        "Mây có mười hai lượt đánh giá.",  # review count 12 is grounded
        "Mây has twelve reviews.",
        "Mây là một trong hai quán yên tĩnh.",  # no unit, so no claim
    ],
)
def test_grounded_number_words_are_kept(text):
    assert filter_answer("Quán nào?", text) == text


def test_number_words_the_user_wrote_may_be_echoed():
    assert filter_answer("Có quán nào năm sao không?", "Mây không phải quán năm sao.") == (
        "Mây không phải quán năm sao."
    )

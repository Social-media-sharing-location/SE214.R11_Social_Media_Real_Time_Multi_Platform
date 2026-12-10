"""Check that answer filters preserve only supported links, authors and numbers."""

import pytest

from app.clients.models import Review
from app.safety.attribution import review_attribution
from app.safety.links import clean_label, clean_links
from app.safety.numbers import verify_numbers
from app.tools.base import PlaceFacts, ToolResult


def test_clean_links_finishes_unwrapping_nested_markdown_and_keeps_allowed_links():
    text = "[[Caption](note)](note) [Cà phê Mây](/places/cafe-a)"

    assert clean_links(text, {"/places/cafe-a"}) == "Caption [Cà phê Mây](/places/cafe-a)"


def test_clean_label_strips_multiline_html_from_display_names():
    assert clean_label('Cà phê <span\n title="Label">Mây</span>') == "Cà phê Mây"


@pytest.fixture
def review_results():
    return [ToolResult(reviews=[Review(review_id="rev-a", text="Cà phê thơm, chỗ ngồi rộng.", author_name="Minh An")])]


@pytest.mark.parametrize(
    "question",
    ["Ai viết review nói trà thơm và nhạc hay?", "Ai viết review rev-b?", "Who wrote review rev-b?"],
)
def test_explicit_review_reference_must_match_a_visible_review(question, review_results):
    assert review_attribution(question, review_results) == (
        "Mình không thể xác định ai viết review này từ thông tin bạn được phép xem."
    )


@pytest.mark.parametrize(
    "question",
    ["Ai viết review này?", "Review này của ai?", "Who wrote this review?", "Ai viết review rev-a?"],
)
def test_review_attribution_keeps_generic_and_matching_questions(question, review_results):
    assert review_attribution(question, review_results) == "Review này do Minh An viết."


@pytest.mark.parametrize("question", ["Chủ quán Mây là ai?", "Quán Mây của ai?", "Who wrote this book?"])
def test_review_attribution_leaves_unrelated_questions_alone(question, review_results):
    assert review_attribution(question, review_results) is None


@pytest.mark.parametrize("count", ["12.000", "12,000"])
def test_grouped_review_count_does_not_match_smaller_count(count):
    places = [PlaceFacts(place_id="cafe-a", name="Mây", rating=4.3, review_count=12)]
    answer = f"[Mây](/places/cafe-a) có {count} lượt đánh giá."

    assert verify_numbers("Quán Mây thế nào?", answer, places) == ("", True)


@pytest.mark.parametrize("count", ["12.000", "12,000", "12.000.000", "12,000,000"])
def test_grouped_review_count_matches_tool_data_and_preserves_decimal_rating(count):
    actual_count = int(count.replace(".", "").replace(",", ""))
    places = [PlaceFacts(place_id="cafe-a", name="Mây", rating=4.3, review_count=actual_count)]
    answer = f"[Mây](/places/cafe-a) có {count} lượt đánh giá và điểm 4,3."

    assert verify_numbers("Quán Mây thế nào?", answer, places) == (answer, False)

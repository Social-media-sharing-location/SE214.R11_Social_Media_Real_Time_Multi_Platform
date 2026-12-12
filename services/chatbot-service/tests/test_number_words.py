"""Unit tests for spoken numbers: number words next to score or review units read as numeric claims (C7)."""

from decimal import Decimal

import pytest

from app.safety.number_words import spoken_numbers


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ("Mây được bốn phẩy chín sao.", {Decimal("4.9")}),
        ("Mây được năm sao.", {Decimal(5)}),
        ("Mây được bốn rưỡi sao", {Decimal("4.5")}),
        ("hơn một nghìn lượt đánh giá", {Decimal(1000)}),
        ("một nghìn rưỡi lượt", {Decimal(1500)}),
        ("hai mươi lăm lượt", {Decimal(25)}),
        ("mười một sao", {Decimal(11)}),
        ("một trăm lẻ năm đánh giá", {Decimal(105)}),
        ("Mây has nearly five stars", {Decimal(5)}),
        ("Mây has twelve hundred reviews", {Decimal(1200)}),
        ("four point five stars", {Decimal("4.5")}),
        ("twenty-five reviews", {Decimal(25)}),
        ("one hundred and five stars", {Decimal(105)}),
        ("Mây có năm sao và hai trăm lượt", {Decimal(5), Decimal(200)}),
    ],
)
def test_number_words_before_a_unit_are_numeric_claims(text, expected):
    assert spoken_numbers(text) == expected


@pytest.mark.parametrize(
    "text",
    [
        "Mây có một số quán gần đó",  # "một" is "some", no unit follows
        "Mình thử hai quán này",  # "quán" is not a score or review unit
        "Sau đó năm ngoái mình đi",  # "sau" (after) is not "sáu" (six), "năm" (year) has no unit
        "Mây hai điểm mạnh",  # "điểm" is deliberately not a unit
        "three is a crowd",
        "đánh giá tốt",  # a unit with no number
        "Mây được 5 sao",  # digits belong to numbers.py
    ],
)
def test_words_without_a_unit_make_no_claim(text):
    assert spoken_numbers(text) == set()


def test_malformed_runs_are_ignored_instead_of_guessed():
    # Two decimal points, a magnitude after the point, and a point with nothing after it.
    assert spoken_numbers("bốn phẩy chín phẩy hai sao") == set()
    assert spoken_numbers("four point hundred stars") == set()
    assert spoken_numbers("bốn phẩy sao") == set()

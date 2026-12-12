"""Safety · spoken numbers · read "bốn phẩy chín sao" or "five stars" as the numeric claim 4,9 or 5.

Digits are checked everywhere by numbers.py. This module closes the loophole where the model spells a score or a
review count out in words. To stay precise it reports only a number WORD run that is directly followed by a score or
review unit, so "một số quán" (some places) and "hai quán" (two places) make no claim.

Limits (documented, not hidden):
  * Vietnamese words are matched with diacritics, because "sau" (after) is not "sáu" (six); undiacritised text such as
    "nam sao" is not read.
  * Only whole numbers up to the millions and a decimal part of single digits are read ("bốn phẩy chín", "four point
    five"). Fractions, ordinals and vague amounts ("hàng chục", "dozens") are ignored.
  * "điểm" is not a unit here: "hai điểm mạnh" means two strengths, not a score. Digits still catch "4,9 điểm".
"""

import re
import unicodedata
from decimal import Decimal

# Matches "sao" in "năm sao", "đánh" (giá) in "hai đánh giá" or "stars" in "five stars". Skips "quán" in "hai quán".
_UNITS = frozenset({"sao", "lượt", "đánh", "review", "reviews", "star", "stars", "rating", "ratings"})
# Matches only letters, so "4,9" and "1.000" never split a number word. Skips digits and "_".
_WORD = re.compile(r"[^\W\d_]+")
# Allowed gap between two words of one number: spaces or the hyphen in "twenty-five".
_GAP = re.compile(r"[\s-]+")

_DIGITS = {
    "không": 0, "một": 1, "mốt": 1, "hai": 2, "ba": 3, "bốn": 4, "tư": 4, "năm": 5, "lăm": 5, "sáu": 6, "bảy": 7,
    "tám": 8, "chín": 9, "mười": 10,
    "zero": 0, "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
    "ten": 10, "eleven": 11, "twelve": 12, "thirteen": 13, "fourteen": 14, "fifteen": 15, "sixteen": 16,
    "seventeen": 17, "eighteen": 18, "nineteen": 19,
    "twenty": 20, "thirty": 30, "forty": 40, "fifty": 50, "sixty": 60, "seventy": 70, "eighty": 80, "ninety": 90,
}  # fmt: skip
_TENS_MULTIPLIER = "mươi"  # "hai mươi" = 2 * 10
_HUNDRED = frozenset({"trăm", "hundred"})
_THOUSAND = frozenset({"nghìn", "ngàn", "thousand"})
_DECIMAL_POINT = frozenset({"phẩy", "point"})
_HALF = "rưỡi"  # "bốn rưỡi" = 4,5 and "một nghìn rưỡi" = 1500
_FILLER = frozenset({"and", "lẻ", "linh"})  # "one hundred and five", "một trăm lẻ năm"
_VOCABULARY = set(_DIGITS) | {_TENS_MULTIPLIER, _HALF} | _HUNDRED | _THOUSAND | _DECIMAL_POINT | _FILLER


def _whole_number(words: list[str]) -> int | None:
    """Worked example: ["twelve", "hundred"] -> 1200; ["một", "nghìn", "hai", "trăm"] -> 1200."""
    total = current = 0
    seen = False
    for word in words:
        if word in _DIGITS:
            current += _DIGITS[word]
        elif word == _TENS_MULTIPLIER:
            current = max(current, 1) * 10
        elif word in _HUNDRED:
            current = max(current, 1) * 100
        elif word in _THOUSAND:
            total += max(current, 1) * 1000
            current = 0
        elif word not in _FILLER:
            return None
        seen = seen or word not in _FILLER
    return total + current if seen else None


def _value(words: list[str]) -> Decimal | None:
    """Worked example: ["bốn", "phẩy", "chín"] -> 4.9; ["bốn", "rưỡi"] -> 4.5."""
    half = bool(words) and words[-1] == _HALF
    if half:
        words = words[:-1]
    whole_words, point, fraction_words = [], False, []
    for word in words:
        if word in _DECIMAL_POINT:
            if point:
                return None
            point = True
        else:
            (fraction_words if point else whole_words).append(word)
    whole = _whole_number(whole_words)
    if whole is None:
        return None
    value = Decimal(whole)
    if point:
        # After "phẩy" or "point" each word is one digit: "hai lăm" = .25.
        if not fraction_words or any(_DIGITS.get(word, 10) > 9 for word in fraction_words):
            return None
        value += Decimal("0." + "".join(str(_DIGITS[word]) for word in fraction_words))
    if half:
        # Half of the last unit: "bốn rưỡi" = 4.5, "một nghìn rưỡi" = 1500, "hai trăm rưỡi" = 250.
        last = words[-1] if words else ""
        value += Decimal(500) if last in _THOUSAND else Decimal(50) if last in _HUNDRED else Decimal("0.5")
    return value


def spoken_numbers(text: str) -> set[Decimal]:
    """Return the values of number-word runs that sit right before a score or review unit.

    Flow: split the text into letter words, grow a run of consecutive number words, and keep the run only when the
    next word is a unit. Example: "hơn một nghìn lượt đánh giá" -> {1000}; "nearly five stars" -> {5}.
    """
    text = unicodedata.normalize("NFC", text.casefold())
    words = list(_WORD.finditer(text))
    found: set[Decimal] = set()
    start = 0
    while start < len(words):
        end = start
        while (
            end < len(words)
            and words[end][0] in _VOCABULARY
            and (end == start or _GAP.fullmatch(text[words[end - 1].end() : words[end].start()]))
        ):
            end += 1
        unit_follows = (
            end > start
            and end < len(words)
            and words[end][0] in _UNITS
            and _GAP.fullmatch(text[words[end - 1].end() : words[end].start()]) is not None
        )
        if unit_follows and (value := _value([word[0] for word in words[start:end]])) is not None:
            found.add(value)
        start = max(end, start + 1)
    return found

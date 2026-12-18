"""Safety · numeric grounding · verify claims and rebuild answers from visible place facts."""

import re
from decimal import Decimal, DecimalException

from app.safety.links import BARE_URL, clean_label, place_name_pattern, place_reference
from app.safety.text import fold, line_body_start, remove_empty_sections, sentences, visible_prose
from app.tools.base import PlaceFacts

# Match grouped thousands before ordinary decimals, with an optional decimal part in the other style.
_NUMBER = re.compile(
    r"[+\-\N{MINUS SIGN}]?(?:"
    r"(?P<dot_grouped>\d{1,3}(?:\.\d{3})+(?:,\d+)?)(?!\d)|"
    r"(?P<comma_grouped>\d{1,3}(?:,\d{3})+(?:\.\d+)?)(?!\d)|"
    r"\d+(?:[.,]\d+)?)"
)
_DISTANCE_TOLERANCE_METERS = 50
# Matches "1,2 km" or "300m". Skips non-distance units.
_DISTANCE = re.compile(rf"(?P<amount>{_NUMBER.pattern})\s*(?P<unit>km|m)\b", re.IGNORECASE)
# Matches "sao" or "reviews". Skips "km".
_SCORE_UNIT = r"(?:điểm|sao|lượt|rating|score|stars?|reviews?)"
# Matches "24/7" and "rating 4/5". Skips "4/5 stars" so it stays a numeric claim.
_SLASH_NOTATION = re.compile(
    rf"(?P<score>\b{_SCORE_UNIT}\b[: \t]+)?\b\d+/\d+\b(?![ \t]*{_SCORE_UNIT}\b)",
    re.IGNORECASE,
)
_OPERAND = (
    r"(?:"
    r"\d{1,3}(?:\.\d{3})+(?:,\d+)?(?!\d)|"
    r"\d{1,3}(?:,\d{3})+(?:\.\d+)?(?!\d)|"
    r"\d+(?:[.,]\d+)?)k?"
)
_SIGNED_OPERAND = rf"[+\-\N{{MINUS SIGN}}]?{_OPERAND}"
_OP_TIGHT = r"\s*(?:[+*xX\u00d7\u00f7])\s*"
_OP_SPACED = r"\s+(?:[\-\N{MINUS SIGN}/])\s+"
_OP_ANY = r"\s*(?:[+*xX\u00d7\u00f7\-\N{MINUS SIGN}/])\s*"
# Matches arithmetic with unambiguous operators or spaced - / (skips "24/7" and "4/5" in prose),
# plus tight - / for explicit math prompts ("100/4 = ?", "10-3?") or a currency split ("350k/4").
_ARITHMETIC_CHAIN = re.compile(
    rf"(?<![A-Za-z0-9_])"
    rf"(?:"
    rf"(?P<tight>{_SIGNED_OPERAND}(?:{_OP_ANY}{_OPERAND}){{1,3}})(?=\s*(?:=|\?|bang\b))"
    rf"|(?P<currency>{_SIGNED_OPERAND}(?<=k)\s*/\s*{_OPERAND})"
    rf"|(?P<general>{_SIGNED_OPERAND}(?:(?:{_OP_TIGHT}|{_OP_SPACED}){_OPERAND}){{1,3}})"
    rf")"
    rf"(?![A-Za-z0-9_])",
    re.IGNORECASE,
)
_ARITHMETIC_TOKEN = re.compile(rf"{_OPERAND}|[+*x\u00d7\u00f7\-\N{{MINUS SIGN}}/]", re.IGNORECASE)
_SHARE_QUESTION = re.compile(rf"\bchia (?:deu )?(?P<amount>{_OPERAND}) cho (?P<people>[1-9]\d*)\b")
_ARITHMETIC_MAX_ABS = Decimal("1000000000")
_PLACE_METRIC = re.compile(
    r"\b(?:diem|sao|luot|danh gia|ratings?|scores?|stars?|reviews?|distance|(?:kilo)?met(?:er|re)s?|miles?|feet|ft)\b"
)


def _parse_decimal(raw: str) -> Decimal:
    token = raw.replace("\N{MINUS SIGN}", "-")
    if re.fullmatch(r"[+\-]?\d{1,3}(?:\.\d{3})+(?:,\d+)?", token):
        token = token.replace(".", "")
    elif re.fullmatch(r"[+\-]?\d{1,3}(?:,\d{3})+(?:\.\d+)?", token):
        token = token.replace(",", "")
    return Decimal(token.replace(",", "."))


def _parse_operand(raw: str) -> Decimal:
    return _parse_decimal(raw[:-1]) * 1000 if raw.lower().endswith("k") else _parse_decimal(raw)


def _eval_arithmetic_chain(expr: str) -> Decimal | None:
    tokens = _ARITHMETIC_TOKEN.findall(expr)
    if not tokens:
        return None
    sign = Decimal(1)
    idx = 0
    if tokens[0] in ("+", "-", "\N{MINUS SIGN}"):
        sign = Decimal(-1) if tokens[0] != "+" else Decimal(1)
        idx = 1
    if idx >= len(tokens):
        return None
    first = sign * _parse_operand(tokens[idx])
    if abs(first) > _ARITHMETIC_MAX_ABS:
        return None
    values: list[Decimal] = [first]
    ops: list[str] = []
    idx += 1
    while idx + 1 < len(tokens):
        op = tokens[idx].replace("\N{MINUS SIGN}", "-")
        right = _parse_operand(tokens[idx + 1])
        if abs(right) > _ARITHMETIC_MAX_ABS:
            return None
        if op in ("*", "x", "X", "\u00d7"):
            values[-1] = values[-1] * right
        elif op in ("/", "\u00f7"):
            if right == 0:
                return None
            values[-1] = values[-1] / right
        elif op in ("+", "-"):
            ops.append(op)
            values.append(right)
        else:
            return None
        if abs(values[-1]) > _ARITHMETIC_MAX_ABS:
            return None
        idx += 2
    result = values[0]
    for op, value in zip(ops, values[1:], strict=True):
        result = result + value if op == "+" else result - value
        if abs(result) > _ARITHMETIC_MAX_ABS:
            return None
    return result


def question_arithmetic_results(question: str) -> list[Decimal]:
    """Safely evaluate short arithmetic expressions stated in the question (e.g. '5 X 5 = ?')."""
    question = " ".join(fold(question).split())
    expressions = [match[0] for match in _ARITHMETIC_CHAIN.finditer(question)]
    expressions.extend(f"{match['amount']} / {match['people']}" for match in _SHARE_QUESTION.finditer(question))
    results = []
    for expr in expressions:
        try:
            value = _eval_arithmetic_chain(expr)
        except DecimalException:
            continue
        if value is not None and value not in results:
            results.append(value)
    return results


def _derived_from_question(question: str) -> set[Decimal]:
    """Results of one operation on two numbers of the question, for sums asked in words ("3 người hết 420k")."""
    operands = [_parse_operand(match[0]) for match in re.finditer(_OPERAND, fold(question))]
    if not 2 <= len(operands) <= 3:
        return set()
    results = set()
    for i, left in enumerate(operands):
        for right in operands[:i] + operands[i + 1 :]:
            results.update((left + right, left - right, left * right))
            if right:
                results.add(left / right)
    if re.search(r"\dk\b", fold(question)):
        # The answer may use the same shorthand: 420k / 3 = 140k.
        results.update([value / 1000 for value in results])
    return _rounded_results([value for value in results if abs(value) <= _ARITHMETIC_MAX_ABS])


def _rounded_results(results: list[Decimal]) -> set[Decimal]:
    return {rounded for value in results for rounded in (value, round(value, 2), round(value, 1))}


def _arithmetic_prose(text: str) -> bool:
    # A calculation can ground ordinary prose, but cannot supply a rating, review count or distance.
    return not (_PLACE_METRIC.search(fold(text)) or _DISTANCE.search(text))


def missing_calculations(answer: str, places: list[PlaceFacts], results: list[Decimal], *, vietnamese: bool) -> str:
    if not results:
        return ""
    mentions = [_mention_pattern(place) for place in places]
    shown = set()
    for line in answer.splitlines():
        for sentence in sentences(line[line_body_start(line) :]):
            if _arithmetic_prose(sentence) and not any(pattern.search(sentence) for pattern in mentions):
                shown.update(_numbers(visible_prose(sentence)))
    missing = [
        f"{round(value, 2):,.2f}".rstrip("0").rstrip(".")
        for value in results
        if not shown.intersection(_rounded_results([value]))
    ]
    if not missing:
        return ""
    if vietnamese:
        return "Kết quả: " + "; ".join(number.translate(str.maketrans(",.", ".,")) for number in missing) + "."
    return "Result: " + "; ".join(missing) + "."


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


def _check_prose(text: str, allowed: set[Decimal], place_names: re.Pattern[str], distances: set[int] | None) -> bool:
    # Navigation, returned names and ordinary slash notation do not make numeric claims.
    prose = place_names.sub(" ", " ".join(BARE_URL.sub(" ", text).split()))
    prose = _SLASH_NOTATION.sub(lambda token: token[0] if token["score"] else " ", prose)
    if distances is not None:
        for match in _DISTANCE.finditer(prose):
            meters = _parse_decimal(match["amount"]) * (1000 if match["unit"].lower() == "km" else 1)
            # Payload distances are rounded to 50 m, so accept prose such as "1,3 km" for 1350 m.
            if all(abs(meters - known) > _DISTANCE_TOLERANCE_METERS for known in distances):
                return False
        prose = _DISTANCE.sub(" ", prose)
    return _numbers(prose) <= allowed


def _segments(sentence: str, mentions: list[re.Pattern[str]]) -> list[tuple[int | None, str]]:
    """Split a sentence at place mentions; each piece belongs to the place mentioned at its start.

    Text before the first mention belongs to that first place, because Vietnamese often puts the facts first:
    "Với 4,6 sao và 24 review, quán Mây..." states Mây's rating. A sentence with no mention has no owner (None).
    The rule errs on the safe side: a correct sentence that names its facts before a second place
    ("Mây yên tĩnh, còn với 4,6 sao Lá...") is dropped and the grounded answer takes over.
    """
    found: list[tuple[int, int, int]] = []  # (start, end, place index)
    for index, pattern in enumerate(mentions):
        found.extend((match.start(), match.end(), index) for match in pattern.finditer(sentence))
    # Earlier and longer matches win, so "Cafe" inside "Cafe Xanh" does not open a second segment.
    found.sort(key=lambda item: (item[0], -(item[1] - item[0])))
    owners: list[tuple[int, int]] = []  # (start, place index), same-place neighbours merged
    last_end = 0
    for start, end, index in found:
        if start < last_end:
            continue
        last_end = end
        if not owners or owners[-1][1] != index:
            owners.append((start, index))

    if not owners:
        return [(None, sentence)]
    segments: list[tuple[int | None, str]] = [(owners[0][1], sentence[: owners[0][0]])]
    for position, (start, index) in enumerate(owners):
        stop = owners[position + 1][0] if position + 1 < len(owners) else len(sentence)
        segments.append((index, sentence[start:stop]))
    return segments


def _filter_numbered_sentences(
    line: str,
    allowed: set[Decimal],
    place_names: re.Pattern[str],
    mentions: list[re.Pattern[str]],
    allowed_for_place: list[set[Decimal]],
    distances: dict[int | None, set[int]],
    arithmetic: set[Decimal],
) -> str:
    body_start = line_body_start(line)
    kept = []
    for sentence in sentences(line[body_start:]):
        # Every segment must pass; one swapped fact drops the whole sentence, like any unverified number.
        unowned = allowed | arithmetic if arithmetic and _arithmetic_prose(sentence) else allowed
        if all(
            _check_prose(
                text,
                unowned if index is None else allowed_for_place[index],
                place_names,
                distances.get(index),
            )
            for index, text in _segments(sentence, mentions)
        ):
            kept.append(sentence)
    content = "".join(kept).strip()
    if not content.strip(" \t*_~`#:"):
        return ""
    return line[:body_start] + content


def _format_average(score: float, *, vietnamese: bool = True) -> str:
    average = f"{score:.1f}".removesuffix(".0")
    return average.replace(".", ",") if vietnamese else average


def grounded_answer(places: list[PlaceFacts], *, vietnamese: bool) -> str:
    if not places:
        if vietnamese:
            return "Mình chưa có dữ liệu địa điểm để xác nhận. Bạn muốn tìm theo tên hay khu vực nào?"
        return "I don't have enough place data to confirm. Would you like to search by name or area?"
    rows = []
    for place in places:
        if vietnamese:
            rating = f"{place.rating:g} sao".replace(".", ",") if place.rating is not None else "chưa có điểm"
            count = f"{place.review_count} lượt đánh giá"
        else:
            rating = f"{place.rating:g} stars" if place.rating is not None else "unrated"
            count = f"{place.review_count} {'review' if place.review_count == 1 else 'reviews'}"
        facts = [f"{rating}, {count}"]
        address = ", ".join(
            part for segment in clean_label(place.address or "").split(",") if (part := segment.strip())
        )
        if address:
            facts.append(address)
        averages = [
            f"{name} {_format_average(item.average_score, vietnamese=vietnamese)}"
            for item in place.attributes
            if (name := clean_label(item.name))
        ]
        if averages:
            facts.append(", ".join(averages))
        labels = [label for item in place.aspects if (label := clean_label(item.label))]
        if labels:
            facts.append(("Chủ đề review: " if vietnamese else "Review topics: ") + ", ".join(labels))
        name = clean_label(place.name) or ("Địa điểm" if vietnamese else "Place")
        rows.append(place_reference(place.link, name) + " · " + " · ".join(facts))
    return "\n".join(rows)


def _place_facts(place: PlaceFacts) -> set[Decimal]:
    """Official ratings, visible friend review statistics and attribute averages for one place."""
    facts = {Decimal(place.review_count)}
    if place.rating is not None:
        facts.add(Decimal(str(place.rating)))
    if place.friend_reviews is not None:
        facts.update((Decimal(place.friend_reviews.count), Decimal(str(place.friend_reviews.average_rating))))
    for attribute in place.attributes:
        facts.update(_numbers(_format_average(attribute.average_score)))
    return facts


def _shared_numbers(question: str, places: list[PlaceFacts]) -> set[Decimal]:
    """Numbers any place may be next to: the question, prices, house numbers and districts."""
    allowed = _numbers(question)
    for place in places:
        allowed.update(_numbers(place.price_level or ""))
        # Catalog house numbers and districts are verified facts too.
        allowed.update(_numbers(place.name))
        allowed.update(_numbers(place.address or ""))
        if place.area is not None:
            allowed.update(_numbers(place.area.name or ""))
    return allowed


def _mention_pattern(place: PlaceFacts) -> re.Pattern[str]:
    # A place is mentioned by its name (word-boundary rule shared with place_name_pattern) or by its link.
    name = place_name_pattern([clean_label(place.name)]).pattern
    link = rf"(?<![\w/-]){re.escape(place.link)}(?![\w-])"
    return re.compile(f"{name}|{link}", re.IGNORECASE)


def verify_numbers(
    question: str, original_answer: str, places: list[PlaceFacts], arithmetic: list[Decimal] | None = None
) -> tuple[str, bool]:
    shared = _shared_numbers(question, places)
    calculated = _rounded_results(question_arithmetic_results(question) if arithmetic is None else arithmetic)
    if not places:
        # Without places a number cannot be taken for a place fact, so a sum from the question is safe.
        calculated |= _derived_from_question(question)
    facts = [_place_facts(place) for place in places]
    allowed = shared.union(*facts)
    # Reviewer case: "A 4 sao, 20 lượt" with A=4,5/10 and B=4/20 uses only numbers that exist, but B's. Inside the
    # text that follows a mention of place X, another place's facts are not allowed unless X has them too or they
    # are shared numbers (question numbers stay allowed on purpose: the user said them).
    allowed_for_place = [
        allowed - (set().union(*facts[:i], *facts[i + 1 :]) - own - shared) for i, own in enumerate(facts)
    ]
    mentions = [_mention_pattern(place) for place in places]
    nearby_distances = {place.distance_meters for place in places if place.distance_meters is not None}
    distances: dict[int | None, set[int]] = {}
    if nearby_distances:
        distances[None] = nearby_distances
        for index, place in enumerate(places):
            distances[index] = {place.distance_meters} if place.distance_meters is not None else set()
    numbered_names = [clean_label(place.name) for place in places if _NUMBER.search(place.name)]
    place_names = place_name_pattern(numbered_names)
    lines = [
        _filter_numbered_sentences(line, allowed, place_names, mentions, allowed_for_place, distances, calculated)
        for line in original_answer.splitlines()
    ]
    answer = remove_empty_sections(lines)
    original_prose = visible_prose(original_answer)
    kept_prose = visible_prose(answer)
    names = place_name_pattern([clean_label(place.name) for place in places])
    # A surviving invitation cannot stand in for the place facts removed by numeric filtering.
    lost_context = len(kept_prose) < len(original_prose) and (
        len(kept_prose) * 2 < len(original_prose) or (bool(places) and not names.search(kept_prose))
    )
    return answer, lost_context

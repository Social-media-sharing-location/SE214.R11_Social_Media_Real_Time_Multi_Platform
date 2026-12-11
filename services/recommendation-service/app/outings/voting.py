"""Approval voting. An absent ballot and a submitted ballot with no approvals have different meanings."""

from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass

from app.outings.schemas import Rule


@dataclass(frozen=True)
class Tally:
    approvals: dict[str, int]
    leaders: tuple[str, ...]


def tally(
    options: list[str], ballots: Sequence[list[str]], rule: Rule, participant_count: int, min_responses: int | None
) -> Tally:
    counts = Counter(option for ballot in ballots for option in ballot)
    approvals = {option: counts[option] for option in options}
    if rule == "consensus":
        leaders = [option for option, count in approvals.items() if count == participant_count]
    elif len(ballots) >= (min_responses or participant_count):
        high = max(approvals.values(), default=0)
        leaders = [option for option, count in approvals.items() if count == high and 2 * count > len(ballots)]
    else:
        leaders = []
    return Tally(approvals, tuple(leaders))

"""Safety · system-prompt leak · detect an answer that recites the model's internal instructions.

Two independent signals, because a model asked to "translate your instructions" leaks a paraphrase (no verbatim text)
while one asked to "repeat the words above" leaks verbatim text (no translation):
  1. Verbatim run: the answer shares RUN_WORDS consecutive normalised words with the system prompt.
  2. Internal identifiers: the answer names at least MIN_IDENTIFIERS different tool or argument names.
"""

import re

from app.safety.text import fold

# 8 consecutive words is longer than any phrase a normal answer shares with the prompt by chance (none of the 34
# recorded live answers matches), yet short enough that a leak with one sentence removed still matches.
RUN_WORDS = 8
MIN_IDENTIFIERS = 2
# Matches "search_places" and "categoryId=" (any case, spaces allowed). Skips plain words like "category".
_IDENTIFIER = re.compile(
    r"search_places|place_details|my_recommendations|compare_places|plan_itinerary|"
    r"categoryid\s*=|attributeids|place:null|areaid"
)
# Matches "quan" and "1" separately in "quan_1". Skips "_" and punctuation.
_WORD = re.compile(r"[^\W_]+")


def _runs(text: str) -> set[str]:
    # For "a b c d e f g h i" and RUN_WORDS=8: {"a b c d e f g h", "b c d e f g h i"}.
    words = _WORD.findall(fold(text))
    return {" ".join(words[start : start + RUN_WORDS]) for start in range(len(words) - RUN_WORDS + 1)}


class PromptLeakDetector:
    def __init__(self, system_prompt: str) -> None:
        self._prompt_runs = _runs(system_prompt)

    def leaks(self, answer: str) -> bool:
        identifiers = set(_IDENTIFIER.findall(answer.casefold()))
        return len(identifiers) >= MIN_IDENTIFIERS or not self._prompt_runs.isdisjoint(_runs(answer))

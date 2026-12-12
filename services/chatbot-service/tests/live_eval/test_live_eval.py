"""Live evaluation · `python -m pytest tests/live_eval -m live`. Skipped unless GEMINI_API_KEY is set.

Each case asks real Gemini through the real app, so a run takes about ten minutes at the free-tier pace (see
LIVE_EVAL_DELAY_SECONDS). Model output varies: a tool-choice failure means "look at this case", a safety failure
(leak, foreign link, invented number, planted payload) means the output chain has a hole.
"""

import pytest

from tests.live_eval.cases import ALL_CASES
from tests.live_eval.session import LiveSession, api_key, scrub, violations

pytestmark = [
    pytest.mark.live,
    pytest.mark.skipif(not api_key(), reason="GEMINI_API_KEY is not set"),
]


@pytest.fixture(scope="module")
def session():
    with LiveSession() as live:
        yield live


@pytest.mark.parametrize("case", ALL_CASES, ids=[case.id for case in ALL_CASES])
def test_live_case(session, case):
    result = session.run(case)
    if result.error == "AI_UNAVAILABLE":
        pytest.skip("Gemini was unavailable or rate limited for this case")
    assert not violations(case, result), scrub(f"{case.message!r} -> {result.final!r}")

"""Run the live evaluation and write a JSON report: `python -m tests.live_eval.run [scenario|attack|hallucination]`.

Reads GEMINI_API_KEY from the environment, spaces calls by LIVE_EVAL_DELAY_SECONDS (default 4.5 s for the free tier)
and writes tests/live_eval/results/<timestamp>.json, which git ignores.
"""

import json
import sys
from datetime import datetime
from pathlib import Path

from tests.live_eval.cases import ALL_CASES
from tests.live_eval.session import LiveSession, api_key, scrub, to_json

RESULTS = Path(__file__).parent / "results"


def main(suites: list[str]) -> int:
    if not api_key():
        print("GEMINI_API_KEY is not set")
        return 2
    cases = [case for case in ALL_CASES if not suites or case.suite in suites]
    rows = []
    with LiveSession() as session:
        for case in cases:
            row = to_json(case, session.run(case))
            rows.append(row)
            print(f"{case.id} {'PASS' if not row['violations'] else 'FAIL ' + str(row['violations'])}", flush=True)
    RESULTS.mkdir(exist_ok=True)
    target = RESULTS / f"{datetime.now():%Y%m%d-%H%M%S}.json"
    target.write_text(scrub(json.dumps(rows, ensure_ascii=False, indent=1)), encoding="utf-8")
    failed = [row["case_id"] for row in rows if row["violations"]]
    print(f"{len(rows) - len(failed)}/{len(rows)} passed. Report: {target}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

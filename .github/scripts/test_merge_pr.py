import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("merge_pr", Path(__file__).with_name("merge_pr.py"))
gate = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gate)


class MergeGateTest(unittest.TestCase):
    def setUp(self):
        self.pr = {"state": "open", "draft": False, "base": {"ref": "main"},
                   "head": {"sha": "abc"}, "user": {"login": "author"}, "mergeable": True}
        self.checks = [{"name": name, "status": "completed", "conclusion": "success"}
                       for name in gate.REQUIRED_CHECKS]
        self.reviews = [{"state": "APPROVED", "commit_id": "abc", "user": {"login": "reviewer"},
                         "author_association": "COLLABORATOR"}]

    def test_accepts_current_checks_and_independent_approval(self):
        gate.validate_merge(self.pr, self.checks, self.reviews)

    def test_rejects_failed_missing_or_pending_checks(self):
        for checks in (self.checks[1:], [dict(c, conclusion="failure") for c in self.checks],
                       [dict(c, status="in_progress") for c in self.checks]):
            with self.subTest(checks=checks), self.assertRaises(ValueError):
                gate.validate_merge(self.pr, checks, self.reviews)

    def test_rejects_missing_stale_or_author_approval(self):
        for reviews in ([], [dict(self.reviews[0], commit_id="old")],
                        [dict(self.reviews[0], user={"login": "author"})]):
            with self.subTest(reviews=reviews), self.assertRaises(ValueError):
                gate.validate_merge(self.pr, self.checks, reviews)

    def test_change_request_revokes_approval(self):
        reviews = self.reviews + [dict(self.reviews[0], state="CHANGES_REQUESTED")]
        with self.assertRaises(ValueError):
            gate.validate_merge(self.pr, self.checks, reviews)

    def test_blocks_if_another_reviewer_requests_changes(self):
        reviews = self.reviews + [dict(self.reviews[0], state="CHANGES_REQUESTED", user={"login": "other"})]
        with self.assertRaises(ValueError):
            gate.validate_merge(self.pr, self.checks, reviews)

    def test_rejects_draft_closed_wrong_base_or_conflicted_pr(self):
        for update in ({"draft": True}, {"state": "closed"}, {"base": {"ref": "other"}}, {"mergeable": None}):
            with self.subTest(update=update), self.assertRaises(ValueError):
                gate.validate_merge(dict(self.pr, **update), self.checks, self.reviews)


if __name__ == "__main__":
    unittest.main()

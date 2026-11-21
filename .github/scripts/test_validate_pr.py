import importlib.util
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location("validate_pr", Path(__file__).with_name("validate_pr.py"))
validator = importlib.util.module_from_spec(spec)
spec.loader.exec_module(validator)


class PullRequestRulesTest(unittest.TestCase):
    def test_valid_branch_title_and_issue(self):
        self.assertEqual(validator.validate_metadata("chore/7-ci-validation", "build: configure checks", "Closes #7"), 7)

    def test_jira_branch_requires_matching_jira_link(self):
        self.assertEqual(validator.validate_metadata("SE214-22", "feat: tạo đề xuất địa điểm", "https://edison001002019.atlassian.net/browse/SE214-22"), "SE214-22")
        for body in ("SE214-22", "https://edison001002019.atlassian.net/browse/SE214-23", "https://edison001002019.atlassian.net/browse/SE214-220"):
            with self.subTest(body=body), self.assertRaises(ValueError):
                validator.validate_metadata("SE214-22", "feat: tạo đề xuất", body)

    def test_rejects_bad_branch_title_and_missing_issue(self):
        for branch, title, body in [
            ("work/7-ci", "build: configure checks", "Closes #7"),
            ("chore/7-ci", "build: configure checks", "Closes #8"),
            ("chore/7-ci", "build: configure checks.", "Closes #7"),
            ("chore/7-ci", "update checks", "Closes #7"),
            ("chore/7-ci", "build: configure checks", "SE214-28"),
        ]:
            with self.subTest(branch=branch, title=title, body=body), self.assertRaises(ValueError):
                validator.validate_metadata(branch, title, body)

    def test_supports_breaking_change_and_scopes(self):
        validator.validate_message("feat(post)!: migrate schema")
        validator.validate_message("fix: retain session\n\nCloses #5")

    def test_rejects_invalid_commit_types(self):
        for message in ("update schema", "Feat(post): migrate", "docs: update docs."):
            with self.subTest(message=message), self.assertRaises(ValueError):
                validator.validate_message(message)


if __name__ == "__main__":
    unittest.main()


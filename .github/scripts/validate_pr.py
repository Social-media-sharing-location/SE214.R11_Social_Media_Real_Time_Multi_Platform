"""Validate the repository's branch, Conventional Commit and issue-link rules."""

import json
import os
import re
import subprocess
import urllib.request
from pathlib import Path


BRANCH = re.compile(r"(?:feature|fix|refactor|chore|docs|test)/([1-9][0-9]*)-[a-z0-9]+(?:-[a-z0-9]+)*")
MESSAGE = re.compile(r"(?:feat|fix|refactor|chore|docs|test|perf|build)(?:\([a-z0-9][a-z0-9_-]*\))?!?: \S.*")


def validate_message(message):
    subject = message.splitlines()[0] if message.splitlines() else ""
    if not MESSAGE.fullmatch(subject) or subject.endswith("."):
        raise ValueError(f"Invalid Conventional Commit subject: {subject!r}")


def validate_metadata(branch, title, body):
    if re.fullmatch(r"SE214-[1-9][0-9]*", branch):
        validate_message(title)
        if not re.search(r"https://edison001002019\.atlassian\.net/browse/" + re.escape(branch) + r"(?![A-Za-z0-9_-])", body):
            raise ValueError("PR body must link the matching Jira issue")
        return branch
    match = BRANCH.fullmatch(branch)
    if not match:
        raise ValueError("Branch must be <feature|fix|refactor|chore|docs|test>/<issue>-<description>")
    validate_message(title)
    issue = int(match[1])
    if not re.search(rf"\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\s+#{issue}\b", body, re.IGNORECASE):
        raise ValueError(f"PR body must link the branch's GitHub issue, for example Closes #{issue}")
    return issue


def main():
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
    pr = event["pull_request"]
    issue = validate_metadata(pr["head"]["ref"], pr["title"], pr.get("body") or "")
    repository = os.environ["GITHUB_REPOSITORY"]
    if isinstance(issue, int):
        request = urllib.request.Request(
            f"{os.environ['GITHUB_API_URL']}/repos/{repository}/issues/{issue}",
            headers={"Authorization": f"Bearer {os.environ['GH_TOKEN']}", "Accept": "application/vnd.github+json"},
        )
        with urllib.request.urlopen(request, timeout=20) as response:
            linked = json.load(response)
        if "pull_request" in linked:
            raise ValueError(f"#{issue} is a pull request; link a GitHub issue")
    # Ignore merge commits from updating the branch with main.
    subjects = subprocess.check_output(
        ["git", "log", "--no-merges", "--format=%s", f"{pr['base']['sha']}..{pr['head']['sha']}"],
        text=True, encoding="utf-8",
    ).splitlines()
    for subject in subjects:
        validate_message(subject)
    print(f"Validated branch, PR title, issue #{issue} and {len(subjects)} commit subjects")


if __name__ == "__main__":
    main()

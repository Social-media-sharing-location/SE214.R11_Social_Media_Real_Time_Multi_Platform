"""Cổng kiểm tra CI và review trước khi maintainer Squash Merge."""

import argparse
import json
import os
import re
import urllib.request


REQUIRED_CHECKS = (
    "Validate PR workflow",
    "Test and build native Next.js UI",
    "Build and test (19 services plus common library)",
)


def validate_merge(pr, checks, reviews):
    if pr["state"] != "open" or pr["draft"] or pr["base"]["ref"] != "main" or pr["mergeable"] is not True:
        raise ValueError("PR phải mở, sẵn sàng review, vào main và không xung đột")
    latest_checks = {check["name"]: check for check in checks}
    for name in REQUIRED_CHECKS:
        check = latest_checks.get(name, {})
        if check.get("status") != "completed" or check.get("conclusion") != "success":
            raise ValueError(f"Check bắt buộc chưa đạt: {name}")
    decisions = {}
    for review in reviews:
        if review["state"] in ("APPROVED", "CHANGES_REQUESTED", "DISMISSED"):
            decisions[review["user"]["login"].lower()] = review
    if any(review["state"] == "CHANGES_REQUESTED" for review in decisions.values()):
        raise ValueError("Reviewer còn yêu cầu chỉnh sửa")
    approvals = [review for login, review in decisions.items()
                 if login != pr["user"]["login"].lower()
                 and review["state"] == "APPROVED" and review["commit_id"] == pr["head"]["sha"]
                 and review.get("author_association") in ("OWNER", "MEMBER", "COLLABORATOR")]
    if not approvals:
        raise ValueError("Cần một thành viên khác tác giả approve đúng SHA hiện tại")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True)
    parser.add_argument("--pr", type=int, required=True)
    parser.add_argument("--execute", action="store_true", help="Thực hiện Squash Merge sau khi đạt kiểm tra")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", args.repo) or args.pr < 1:
        parser.error("Repo hoặc số PR không hợp lệ")
    base = f"https://api.github.com/repos/{args.repo}"

    def api(path, method="GET", data=None):
        request = urllib.request.Request(
            base + path, method=method,
            data=json.dumps(data).encode() if data is not None else None,
            headers={"Authorization": f"Bearer {os.environ['GH_TOKEN']}",
                     "Accept": "application/vnd.github+json", "Content-Type": "application/json"},
        )
        with urllib.request.urlopen(request, timeout=30) as response:
            return json.load(response)

    def pages(path, key=None):
        result = []
        page = 1
        while True:
            data = api(f"{path}?per_page=100&page={page}")
            items = data[key] if key else data
            result.extend(items)
            if len(items) < 100:
                return result
            page += 1

    pr = api(f"/pulls/{args.pr}")
    head = pr["head"]["sha"]
    checks = pages(f"/commits/{head}/check-runs", "check_runs")
    # API trả check mới trước; giữ lần chạy mới nhất theo tên.
    checks = sorted(checks, key=lambda check: check["id"])
    reviews = pages(f"/pulls/{args.pr}/reviews")
    validate_merge(pr, checks, reviews)
    current = api(f"/pulls/{args.pr}")
    if current["head"]["sha"] != head or current["base"]["sha"] != pr["base"]["sha"]:
        raise ValueError("PR hoặc main đã đổi; chạy lại kiểm tra")
    print(f"CI và approval đạt cho PR #{args.pr}, SHA {head}")
    if args.execute:
        result = api(f"/pulls/{args.pr}/merge", "PUT", {"merge_method": "squash", "sha": head})
        if not result.get("merged"):
            raise ValueError(result.get("message", "GitHub chưa merge PR"))
        print(f"Đã Squash Merge: {result['sha']}")
    else:
        print("Đã kiểm tra điều kiện. Thêm --execute khi maintainer quyết định merge.")


if __name__ == "__main__":
    main()

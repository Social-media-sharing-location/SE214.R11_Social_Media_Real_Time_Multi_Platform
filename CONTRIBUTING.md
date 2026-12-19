# Quy trình đóng góp SE214

Tạo GitHub Issue, mở branch theo số issue, tạo PR vào `main`, chờ CI và một thành viên khác review, rồi dùng Squash and Merge.

## Branch và commit

Branch dùng `<type>/<github-issue-number>-<short-description>`. Type gồm `feature`, `fix`, `refactor`, `chore`, `docs`, `test`. Ví dụ `chore/7-ci-validation`. Dùng số GitHub Issue được tạo trong repo.

PR title và từng commit tự viết dùng Conventional Commits với `feat`, `fix`, `refactor`, `chore`, `docs`, `test`, `perf`, `build`. Scope viết thường, có thể bỏ qua. Mô tả ngắn gọn, không kết thúc bằng dấu chấm. Ví dụ `build(ci): thiết lập kiểm tra pull request`. Commit merge khi đồng bộ `main` được bỏ qua ở bước kiểm tra subject.

PR body phải dẫn GitHub Issue khớp số trong branch bằng `Closes #7`, `Fixes #7` hoặc `Resolves #7`. Nêu thay đổi và kết quả kiểm tra, thêm mã Jira liên quan. Ví dụ cho Issue #7

```text
Closes #7
Jira SE214-28

Enable branch/title/commit checks and run native PostgreSQL migration tests.
Validation: PR validation tests, frontend checks and backend test reports.
```

Với công việc theo Jira, branch có thể dùng đúng mã `SE214-<số>`; PR body phải dẫn URL Jira khớp mã trên `edison001002019.atlassian.net`. Nhánh kiểu cũ vẫn giữ yêu cầu GitHub Issue.

## CI trên PR

- `Validate PR workflow` kiểm tên branch, title, commit subjects và GitHub Issue tồn tại.
- `Test and build native Next.js UI` chạy lint, unit test, typecheck, production build và browser fixture.
- `Build and test (19 services plus common library)` chạy Maven Java 17 và PostgreSQL native trên runner. Database `post_migration_test` chỉ dành cho kiểm thử. Khi PR SE214-13 đã có trong branch, hai test migration phải chạy với số skip bằng 0.

Kết quả lưu trong tab Actions, mục artifacts `surefire-reports` và `nextjs-fixture-results`. Mở log job lỗi, sửa trên cùng branch rồi push để CI chạy lại. Dữ liệu fixture của frontend dùng kiểm tra UI/contract. Test PostgreSQL xác nhận migration và Post legacy trong database tạm.

Các URL và mật khẩu PostgreSQL trong workflow là dữ liệu kiểm thử của runner. Các test CI chạy với token đọc repo và issue, không cần credential môi trường triển khai.

## Bảo vệ main và nghiệm thu quy trình

Repo Admin bật required pull request, tối thiểu một approval, và ba required status checks ở trên trong Rulesets hoặc Branch protection. Kiểm tra theo quyền và gói GitHub của repo. PR review CI chỉ trở thành ràng buộc chặn merge khi các quy tắc này được bật. Tác giả không tự duyệt PR của mình.

Sau khi ba check đạt, reviewer duyệt và nhóm dùng Squash and Merge. Squash commit giữ PR title hợp lệ. Minh tiếp quản cấu hình staging và deploy theo SE214-28-STAGING, GitHub Issue #9.

## SE214-78 và cổng kiểm tra merge

GitHub Issue #17, phụ trách Jandz01, reviewer Tú. Task CI được tách sang SE214-78, độc lập với phần S3/CD staging của Minh tại SE214-28. Với công việc này, branch là `chore/17-ci-pr-validation` và PR body dùng `Closes #17`.

Ngày 20/11/2026, API bảo vệ main trả HTTP 403 do gói của repository private. Nhóm thống nhất maintainer thực hiện merge qua cổng kiểm tra dưới đây. Lệnh cần token GitHub của maintainer trong biến môi trường `GH_TOKEN`, được cấp qua cơ chế quản lý credential của máy. Trước tiên kiểm tra điều kiện

```sh
python .github/scripts/merge_pr.py --repo Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform --pr 18
```

Thay số PR bằng PR cần xét. Lệnh từ chối khi một check thiếu/fail/pending, PR xung đột/draft, hoặc thiếu approval cho SHA hiện tại từ một thành viên khác tác giả. Reviewer yêu cầu chỉnh sửa cũng chặn thao tác. Sau khi lệnh đạt, maintainer thêm `--execute` để Squash Merge bằng đúng SHA đã kiểm tra.

Đây là cổng thực thi của quy trình nhóm. GitHub vẫn cho tài khoản có quyền ghi dùng nút merge hoặc push trực tiếp khi repository chưa có branch protection. Repo Admin cần quản lý quyền ghi và yêu cầu mọi maintainer dùng cổng này, hoặc bật protection khi gói hỗ trợ. Chỉ bật CI chưa tạo được ràng buộc cứng phía GitHub.

### Phạm vi workflow hiện hành

Đề tài hiện tại là mạng xã hội khám phá địa điểm. CI giữ kiểm tra PR, Next.js và backend microservices, bao gồm migration Place/Review của `post-service`. Toàn bộ production (backend + Next.js frontend) đã chuyển sang đóng gói và triển khai all-in-one trên Azure VM qua workflow `Publish backend release`; luồng deploy Cloudflare Workers đã được gỡ bỏ.

Đã gỡ preview trỏ tới nhánh không còn tồn tại `codex/ui-backend-integration` và job đóng gói Windows tùy chọn. Script chạy local được giữ cho phát triển. Workflow chỉ tự chạy khi push vào `main` hoặc khi có PR vào `main`; có thể chạy CI thủ công bằng `workflow_dispatch`. Check `Validate PR workflow` chỉ chạy cho PR nên hiển thị `Skipped` khi push là đúng. Khi có cập nhật mới cùng ref, lượt cũ bị hủy để ưu tiên mã mới.

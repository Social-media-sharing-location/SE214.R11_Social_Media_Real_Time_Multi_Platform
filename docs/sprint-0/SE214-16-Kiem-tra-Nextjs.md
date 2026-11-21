# SE214-16 — Kiểm tra Next.js sau merge


Bản kiểm tra dùng mã tại `af4b3aa795b572fec868a1230e67a6be6e71bdf7` với `next` và `eslint-config-next` cập nhật lên **16.4.6**. Mã `frontend-web` trước bản vá khớp cây mã sau hai lần merge UI + Hạ tầng. [PR #1](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/1) · [PR #2](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/2) · [Bản vá upstream](https://github.com/vercel/next.js/releases/tag/v16.4.6)

| Kiểm tra | Kết quả |
| --- | --- |
| Lint và typecheck | Exit 0 cho cả hai lệnh. |
| Unit test | 21/21 đạt. |
| Production build Webpack | Exit 0. Sinh 7/7 trang tĩnh. |
| Chrome headless | 3/3 nhóm fixture đạt. Posts 8,27 giây, screens 5,61 giây, chat 9,27 giây. |
| Login và Post với Java API | Hồ sơ live ngày 25/10 có đăng nhập, đăng bài riêng tư và reload. [Bản ghi](https://github.com/Social-media-sharing-location/SE214.R11_Social_Media_Real_Time_Multi_Platform/blob/af4b3aa795b572fec868a1230e67a6be6e71bdf7/docs/verification/2026-10-25-ui-backend-integration.json) |
| Place với API thật | Chờ hợp đồng và migration. [SE214-12](https://edison001002019.atlassian.net/browse/SE214-12) · [SE214-13](https://edison001002019.atlassian.net/browse/SE214-13) |

Kết quả Chrome sử dụng fixture. Nghiệm thu API thật hiện có bằng chứng Login/Post từ 25/10. Ghi kết quả kiểm tra lại Place và liên kết issue tương thích UI/API khi bản tích hợp có thể chạy.

**SHA-256 của lockfile đã chạy** `c4a4696b34339e257c661cd795ca7477c3404cc4220b947597d0ad891601b8f4`

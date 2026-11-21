# Đối chiếu bộ tài liệu Sprint 0 ngày 21 tháng 11 năm 2026

## Kết luận về bộ tài liệu

Bộ thư mục đủ 12 tệp tài liệu tương ứng 11 task thuộc Sprint 0 (JQL `project = SE214 AND sprint = 3`). Cả 11 task đang Done khi tra cứu. Có thể lưu bộ này lên GitHub để làm hồ sơ Sprint 0 khi đọc cùng phần đối chiếu dưới đây; kết luận này là về độ đầy đủ của bộ tài liệu, không xác nhận thay các bước nghiệm thu runtime còn mở.

Đã kiểm tra năm DOCX mở được dưới dạng OOXML/ZIP và trích xuất được nội dung; PDF đọc được 90 trang. SRS và ma trận đều có 23 mã FR, 45 mã BR, 7 mã D và AT-01–50. Checklist có AT-01–50, bao gồm Given/When/Then và các trường hợp nghiệp vụ; việc có mã truy vết không đồng nghĩa ca kiểm thử đã PASS. Không chỉnh sửa nội dung hoặc bố cục PDF/DOCX gốc.

OpenAPI parse JSON thành công: 15 path, 18 operation; toàn bộ tham chiếu nội bộ phân giải được, 18 ca `x-schema-test-cases` cho kết quả hợp lệ/không hợp lệ đúng kỳ vọng. Đây là kiểm tra cấu trúc/schema, không phải gọi API triển khai.

## Các điểm đã sửa khi đóng gói

- README cũ ghi thiếu bốn file dù đã có: hồ sơ native, smoke G0, Next.js và báo cáo PDF. Mục lục mới liên kết đủ các file.
- Biên bản API gọi tên gốc `SE214-12-OpenAPI.json`; đã thêm liên kết đến tên đóng gói `PB-02_OpenAPI.json`, giữ tên gốc để truy vết.
- Giữ nguyên các tài liệu ngày 15–19/11 và các kết quả kiểm thử lịch sử. Phân công hiện tại nằm trong phụ lục này, không ghi đè biên bản lịch sử.

## Phạm vi bằng chứng của các task

| Jira | Tài liệu và nội dung hiện có | Điểm cần đọc đúng khi sử dụng |
| --- | --- | --- |
| SE214-11 | Sơ đồ, ownership, transaction/event, migration/rollback | D-06 là mở rộng post-service; tệp là hồ sơ thiết kế theo phiên bản. |
| SE214-12 | OpenAPI, request/response, enum, phân quyền, lỗi, ví dụ và tương thích Post legacy | Giữ phân biệt hợp đồng thiết kế với tính năng đã triển khai; xác nhận FE/BE theo Jira/PR. |
| SE214-14 | Hướng dẫn/mẫu cấu hình và liên kết kiểm tra Kafka/datastore/Gateway native | Bằng chứng từ các lượt lịch sử 06/10, 25/10, 02/11; không phải lượt kiểm thử mới ngày 21/11. |
| SE214-15 | Login/Post/reload Java thật và truy vết hồ sơ | Tài liệu ghi chưa có truy vấn DB trực tiếp, SHA binary chính xác, log runtime thô và Chat live; không xác nhận đủ mọi AC runtime. |
| SE214-16 | Lint/typecheck/unit/build, browser fixture và Login/Post Java | Place với API thật còn chờ trong hồ sơ; fixture không thay nghiệm thu backend. Hợp đồng/migration đã có tiến triển sau ngày tạo tài liệu, cần kiểm tra tích hợp riêng. |
| SE214-17 | Báo cáo tiến độ PDF 90 trang | Gói chưa có biên nhận/đường dẫn nộp đúng kênh và ngày nộp; PDF không tự chứng minh việc nộp. |
| SE214-18 | SRS v1.4 baseline khóa nội dung 19/11 | FR/BR/D/AT và phân công phải đọc cùng Jira hiện hành. |
| SE214-67 | Biên bản sáu vai trò và bàn giao | Bản lịch sử 15/11; comment vai trò tại Jira là nguồn xác nhận. Assignee hiện tại ưu tiên theo bảng dưới. |
| SE214-68 | Gate/Sprint, 56 issue, SP, phụ thuộc, WIP/quá tải | Bản lịch sử chưa có CI SE214-78; SE214-49/55/66 hiện đã có assignee. Không dùng tổng 52/102/155 SP cũ như tổng đã tái ước lượng hiện tại. |
| SE214-71 | Ma trận FR/BR/D/UC/AT và các điểm xử lý | Nhãn “CHƯA NGHIỆM THU” trong bản gốc là trạng thái tài liệu lúc tạo; Jira hiện Done không tự là bằng chứng test phần mềm PASS. |
| SE214-72 | Checklist AC, Given/When/Then, fixture số liệu và truy vết P0 | Hoàn thành biên soạn AC khác với thực thi test; giữ các trạng thái nguyên bản. |

## Phân công và Sprint hiện hành

Nguồn là Assignee, trạng thái và Sprint tra cứu trực tiếp từ Jira ngày 21/11/2026. Tên tài khoản giữ nguyên theo Jira để tránh gán nhầm người dựa trên nhãn vai trò lịch sử. Vai trò sáu thành viên được ghi trong comment SE214-67 ngày 15/11; phụ lục này không thay quyết định vai trò hoặc tự thay assignee.

| Jira | Người trong Sprint Plan cũ | Assignee hiện tại trên Jira | Trạng thái | Sprint hiện tại |
| --- | --- | --- | --- | --- |
| [SE214-22](https://edison001002019.atlassian.net/browse/SE214-22) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 1 | 16–22/11 |
| [SE214-26](https://edison001002019.atlassian.net/browse/SE214-26) | Hoàng | Minh Hoàng | In Progress | SE214 | Sprint 1 | 16–22/11 |
| [SE214-21](https://edison001002019.atlassian.net/browse/SE214-21) | Hoàng | Minh Hoàng | Done | SE214 | Sprint 1 | 16–22/11 |
| [SE214-28](https://edison001002019.atlassian.net/browse/SE214-28) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 1 | 16–22/11 |
| [SE214-19](https://edison001002019.atlassian.net/browse/SE214-19) | Hoàng | Minh Hoàng | Done | SE214 | Sprint 1 | 16–22/11 |
| [SE214-13](https://edison001002019.atlassian.net/browse/SE214-13) | Hoàng | Minh Hoàng | Done | SE214 | Sprint 1 | 16–22/11 |
| [SE214-23](https://edison001002019.atlassian.net/browse/SE214-23) | Thiên Sơn | 24521534 | In Progress | SE214 | Sprint 1 | 16–22/11 |
| [SE214-20](https://edison001002019.atlassian.net/browse/SE214-20) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 1 | 16–22/11 |
| [SE214-61](https://edison001002019.atlassian.net/browse/SE214-61) | Tú | nguyenanhtum10 | In Progress | SE214 | Sprint 1 | 16–22/11 |
| [SE214-29](https://edison001002019.atlassian.net/browse/SE214-29) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-37](https://edison001002019.atlassian.net/browse/SE214-37) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-31](https://edison001002019.atlassian.net/browse/SE214-31) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-41](https://edison001002019.atlassian.net/browse/SE214-41) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-35](https://edison001002019.atlassian.net/browse/SE214-35) | Trường Sơn | Robinson andrew28 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-32](https://edison001002019.atlassian.net/browse/SE214-32) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-27](https://edison001002019.atlassian.net/browse/SE214-27) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-25](https://edison001002019.atlassian.net/browse/SE214-25) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-24](https://edison001002019.atlassian.net/browse/SE214-24) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-62](https://edison001002019.atlassian.net/browse/SE214-62) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-60](https://edison001002019.atlassian.net/browse/SE214-60) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-39](https://edison001002019.atlassian.net/browse/SE214-39) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-74](https://edison001002019.atlassian.net/browse/SE214-74) | Trường Sơn | Robinson andrew28 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-73](https://edison001002019.atlassian.net/browse/SE214-73) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-65](https://edison001002019.atlassian.net/browse/SE214-65) | Trường Sơn | Robinson andrew28 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-64](https://edison001002019.atlassian.net/browse/SE214-64) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-63](https://edison001002019.atlassian.net/browse/SE214-63) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-38](https://edison001002019.atlassian.net/browse/SE214-38) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-30](https://edison001002019.atlassian.net/browse/SE214-30) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 2 | 23–29/11 |
| [SE214-40](https://edison001002019.atlassian.net/browse/SE214-40) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-54](https://edison001002019.atlassian.net/browse/SE214-54) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-47](https://edison001002019.atlassian.net/browse/SE214-47) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-70](https://edison001002019.atlassian.net/browse/SE214-70) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-69](https://edison001002019.atlassian.net/browse/SE214-69) | Tiến Sơn | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-49](https://edison001002019.atlassian.net/browse/SE214-49) | Chưa gán | 24521533 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-50](https://edison001002019.atlassian.net/browse/SE214-50) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-52](https://edison001002019.atlassian.net/browse/SE214-52) | Minh | Minh Nguyễn Quang | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-53](https://edison001002019.atlassian.net/browse/SE214-53) | Trường Sơn | Robinson andrew28 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-51](https://edison001002019.atlassian.net/browse/SE214-51) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-48](https://edison001002019.atlassian.net/browse/SE214-48) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-44](https://edison001002019.atlassian.net/browse/SE214-44) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-42](https://edison001002019.atlassian.net/browse/SE214-42) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-33](https://edison001002019.atlassian.net/browse/SE214-33) | Tú | nguyenanhtum10 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-66](https://edison001002019.atlassian.net/browse/SE214-66) | Chưa gán | Robinson andrew28 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-55](https://edison001002019.atlassian.net/browse/SE214-55) | Chưa gán | Robinson andrew28 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-77](https://edison001002019.atlassian.net/browse/SE214-77) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-76](https://edison001002019.atlassian.net/browse/SE214-76) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-75](https://edison001002019.atlassian.net/browse/SE214-75) | Trường Sơn | Robinson andrew28 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-46](https://edison001002019.atlassian.net/browse/SE214-46) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-45](https://edison001002019.atlassian.net/browse/SE214-45) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-43](https://edison001002019.atlassian.net/browse/SE214-43) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-36](https://edison001002019.atlassian.net/browse/SE214-36) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-34](https://edison001002019.atlassian.net/browse/SE214-34) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-59](https://edison001002019.atlassian.net/browse/SE214-59) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-58](https://edison001002019.atlassian.net/browse/SE214-58) | Thiên Sơn | 24521534 | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-57](https://edison001002019.atlassian.net/browse/SE214-57) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-56](https://edison001002019.atlassian.net/browse/SE214-56) | Hoàng | Minh Hoàng | To Do | SE214 | Sprint 3 | 30/11–07/12 |
| [SE214-78](https://edison001002019.atlassian.net/browse/SE214-78) | Chưa có trong bản cũ | 24521533 | Done | SE214 | Sprint 1 | 16–22/11 |

SE214-78 đã tách CI kiểm tra PR khỏi phạm vi DevOps của SE214-28; cấu hình deploy Cloudflare Workers/Azure vẫn theo workflow và ticket hạ tầng. Không suy rằng việc thêm CI đã nghiệm thu staging hoặc deploy mới.

## Nguồn và giới hạn rà soát

- Thư mục nguồn do người dùng chỉ định: `SE214_Sprint0_Docs_De_Push_GitHub/sprint-0`.
- Jira: danh sách 11 issue Sprint 0, attachments và AC; Assignee/Sprint của dự án; comment SE214-67/68 và SE214-15/16/17.
- Việc rà soát tập trung tính đầy đủ tệp, nội dung truy vết, schema và khác biệt phân công. Không chạy lại môi trường native, DB, Chat hoặc Place API trong lượt đóng gói tài liệu. Không thay trạng thái issue hoặc tạo xác nhận review thay thành viên.

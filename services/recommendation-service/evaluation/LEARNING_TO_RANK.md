# Learning to rank · Dữ liệu MÔ PHỎNG (SIMULATED)

Seed `21481`. 24 persona, mỗi persona nhận 12 quán mỗi tuần trong 8 tuần, với bốn nhóm sở thích ẩn.
Ở kịch bản Taste-driven, sở thích ẩn ảnh hưởng xác suất click và save. Kịch bản Random feedback
gán tương tác độc lập với các tín hiệu xếp hạng. Cả hai có dismiss và impression không phản hồi.
Script chạy cùng bộ gán nhãn, logistic regression, time split, scorer, MMR và quy tắc kích hoạt của dịch vụ.

Kích hoạt cần ít nhất 200 mẫu có nhãn, 25 mẫu dương, mức tăng NDCG@10 từ 0,005 và cận dưới 95% dương.
Bootstrap ghép cặp theo người dùng, lấy mẫu có hoàn lại 2.000 lần với seed `21486`.
Mỗi lần lấy trung bình chênh lệch đã ghép cặp. Cận dưới là phân vị 2,5% của các trung bình đó.
Ví dụ hai người có chênh lệch +0,10 và -0,02 cho mức tăng trung bình +0,04 và cận dưới -0,02.

Trọng số ứng viên là `alpha * trọng số học được + (1 - alpha) * trọng số mặc định`, với
`alpha = 0.8 * n_train / (n_train + 500)`. Mỗi tín hiệu giữ tối thiểu 20% trọng số mặc định.
Với 500 mẫu train và quality học được bằng 0, quality của ứng viên là `0.6 * 0.24 = 0.144`.

| Kịch bản | Mẫu có nhãn | Dương | Train | Holdout | NDCG@10 mặc định | NDCG@10 ứng viên | Chênh lệch | Cận dưới 95% | Kích hoạt |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| Taste-driven | 2304 | 566 | 1548 | 468 | 0.7297 | 0.7724 | +0.0426 | +0.0079 | Có |
| Random feedback | 2304 | 553 | 1548 | 468 | 0.5344 | 0.5725 | +0.0381 | -0.0013 | Không (`uncertain_ndcg_improvement`) |

## Taste-driven (SIMULATED)

| Tín hiệu | Mặc định | Ứng viên |
| --- | ---: | ---: |
| semantic | 0.2200 | 0.0870 |
| aspect | 0.3000 | 0.7170 |
| quality | 0.2400 | 0.0949 |
| distance | 0.1200 | 0.0474 |
| friends | 0.0900 | 0.0419 |
| novelty | 0.0300 | 0.0119 |

## Random feedback (SIMULATED)

| Tín hiệu | Mặc định | Ứng viên |
| --- | ---: | ---: |
| semantic | 0.2200 | 0.6917 |
| aspect | 0.3000 | 0.1186 |
| quality | 0.2400 | 0.0949 |
| distance | 0.1200 | 0.0474 |
| friends | 0.0900 | 0.0356 |
| novelty | 0.0300 | 0.0119 |

Các chỉ số đo lại thứ tự trong từng danh sách đã hiển thị. Kết quả phản ánh quy tắc sinh dữ liệu
và seed trên, chưa đo chất lượng với người dùng thật. Một seed chỉ là một lần rút ngẫu nhiên.

## Nhiều seed (SIMULATED)

20 seed, từ `21481` cách nhau 1000. Mỗi seed sinh lại toàn bộ log phản hồi rồi chạy lại
đúng quy trình huấn luyện và quy tắc kích hoạt. Mức tăng là NDCG@10 holdout của ứng viên
trừ NDCG@10 holdout của trọng số mặc định.

| Kịch bản | Kích hoạt | Tăng TB | Std | Nhỏ nhất | Lớn nhất | Cận dưới 95% TB | Lý do từ chối |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| Taste-driven | 9/20 (45%) | +0.0181 | 0.0217 | -0.0187 | +0.0578 | -0.0144 | `uncertain_ndcg_improvement` 6, `no_ndcg_improvement` 5 |
| Random feedback | 1/20 (5%) | +0.0080 | 0.0211 | -0.0392 | +0.0381 | -0.0332 | `uncertain_ndcg_improvement` 10, `no_ndcg_improvement` 9 |

Ở kịch bản Random feedback, phản hồi không liên quan đến tín hiệu xếp hạng, nên mỗi lần kích hoạt là
một kích hoạt sai. Tỷ lệ kích hoạt sai đo được là 5% số seed. Quy tắc kích hoạt (cận dưới
bootstrap dương) giảm nhưng không loại bỏ hoàn toàn khả năng này, vì holdout chỉ có tối đa 24 người dùng.
Mức tăng trung bình ở Random feedback là +0.0080: đó là dao động nền của
phép đo, không phải tín hiệu học được. Ở Taste-driven, tỷ lệ kích hoạt dưới 100% cho thấy quy tắc
cũng bỏ lỡ một phần cải thiện thật.

Tỷ lệ và mức tăng ở trên mô tả dao động của phép mô phỏng, không phải xác suất trên người dùng thật.

![Trọng số và NDCG@10 trên dữ liệu mô phỏng](learning-to-rank.png)

Chạy lại từ thư mục `services/recommendation-service`.

```bash
python -m pip install -r evaluation/requirements.txt
python -m evaluation.learning_to_rank              # 20 seed mặc định, dưới hai phút
python -m evaluation.learning_to_rank --seeds 50
```

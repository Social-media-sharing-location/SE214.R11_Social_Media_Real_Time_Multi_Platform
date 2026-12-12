# SE214-81 · Đánh giá trên dữ liệu MÔ PHỎNG (SIMULATED)

Mọi con số dưới đây đến từ dữ liệu **mô phỏng** do script tự sinh, không phải người dùng thật.

## Một seed

Seed `21481`. Bộ dữ liệu trong bộ nhớ có 80 người dùng thuộc bốn nhóm sở thích,
90 địa điểm thuộc ba danh mục và 1230 lượt thích giữ lại từ các lượt ghé giả lập.
Điểm thuộc tính quan sát và hồ sơ đánh giá được tạo trước. Nhãn lượt thích sau này dùng luồng
ngẫu nhiên riêng, nằm ngoài dữ liệu chấm điểm. Cấu hình xếp hạng lấy trực tiếp từ ứng dụng.

| Ranker | NDCG@10 | Recall@10 |
| --- | ---: | ---: |
| Popular | 0.3791 | 0.2207 |
| Statistics-only | 0.4274 | 0.2762 |
| AI | 0.5878 | 0.3659 |

Popular sắp theo R rồi số lượt đánh giá. Statistics-only dùng điểm thuộc tính chính thức.
AI dùng thêm cảm xúc theo khía cạnh và embedding tổng hợp. Hai ranker cá nhân hóa dùng
cùng hàm chấm điểm và MMR. Cảm xúc và embedding trong phép thử này là tín hiệu tổng hợp
có nhiễu. Vị trí, bạn bè và lượt bỏ qua đều vắng mặt trong dữ liệu mô phỏng.

AI đạt kết quả cao nhất ở cả NDCG@10 và Recall@10.
So với Statistics-only, AI chênh +0.1604 NDCG@10 và
+0.0897 Recall@10. Một seed chỉ là một lần rút ngẫu nhiên,
nên mục dưới đây lặp lại cả thí nghiệm với nhiều seed.

![NDCG@10 và Recall@10 của ba ranker trên dữ liệu mô phỏng](ranking-metrics.png)

## Nhiều seed (SIMULATED)

20 seed, từ `21481` cách nhau 1000. Mỗi seed sinh lại địa điểm, người dùng và lượt thích.
Cột trung bình ± độ lệch chuẩn mẫu, nhỏ nhất và lớn nhất tính trên các seed.

| Ranker | NDCG@10 TB ± std | NDCG@10 min | NDCG@10 max | Recall@10 TB ± std | Recall@10 min | Recall@10 max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Popular | 0.4341 ± 0.0745 | 0.2999 | 0.5798 | 0.2519 ± 0.0308 | 0.1894 | 0.3208 |
| Statistics-only | 0.4483 ± 0.0573 | 0.3569 | 0.5535 | 0.2693 ± 0.0256 | 0.2181 | 0.3418 |
| AI | 0.5951 ± 0.0434 | 0.5047 | 0.6820 | 0.3588 ± 0.0235 | 0.3212 | 0.4144 |

AI cao hơn Statistics-only ở 20/20 seed. Chênh lệch NDCG@10 ghép theo seed có trung bình
+0.1468, nhỏ nhất +0.0935, lớn nhất +0.2274. Statistics-only không vượt Popular ở mọi seed (9/20 seed thua hoặc hòa), nên lợi thế của nó so với Popular chưa ổn định.

## Bỏ từng tín hiệu (SIMULATED)

Ranker AI đầy đủ có NDCG@10 0.5951 ± 0.0434 trên 20 seed. Mỗi dòng đặt trọng số của một tín hiệu
về 0 và giữ nguyên các trọng số còn lại, rồi chấm lại trên cùng các seed.

| Bỏ tín hiệu | NDCG@10 TB ± std | Chênh so với AI đầy đủ |
| --- | ---: | ---: |
| semantic | 0.4794 ± 0.0442 | -0.1157 |
| aspect | 0.5301 ± 0.0429 | -0.0650 |
| quality | 0.5833 ± 0.0407 | -0.0119 |
| distance | 0.5951 ± 0.0434 | +0.0000 |
| friends | 0.5951 ± 0.0434 | +0.0000 |
| novelty | 0.5967 ± 0.0448 | +0.0015 |

Chênh âm nghĩa là bỏ tín hiệu làm kết quả xấu đi trong mô phỏng. `distance` và `friends` luôn bằng 0 trong
mô phỏng (khoảng cách trống, không có bạn bè), nên bỏ chúng không đổi gì. Đó chỉ xác nhận công tắc hoạt động,
không nói gì về giá trị thật của hai tín hiệu này. Bỏ một tín hiệu cũng thu nhỏ tổng điểm nên MMR phạt trùng lặp
nặng hơn một chút, một phần chênh lệch có thể đến từ đó.

## Giới hạn

- Hồ sơ AI và embedding được sinh từ chính các thuộc tính ẩn mà nhãn thích dựa vào, cộng nhiễu. Ranker AI
  vì thế được thiết kế để có lợi thế. Kết quả cho biết thứ tự giữa các ranker **trong giả định này**,
  không cho biết mức cải thiện với người dùng thật.
- Độ lệch chuẩn giữa các seed đo mức dao động của phép mô phỏng, không phải độ bất định của thế giới thực.
- Khoảng cách và bạn bè không có trong dữ liệu mô phỏng, nên phép thử không nói gì về hai tín hiệu này.
- Cần kiểm chứng bằng lượt ghé hoặc lượt thích thực tế trước khi kết luận về chất lượng.

Từ `services/recommendation-service`, cài thư viện và chạy lại (dưới hai phút với 20 seed trên máy phát triển):

```bash
python -m pip install -r evaluation/requirements.txt
python -m evaluation.run              # 20 seed mặc định
python -m evaluation.run --seeds 50   # nhiều seed hơn
```

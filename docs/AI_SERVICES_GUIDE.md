# Hướng dẫn hai service AI: recommendation-service và chatbot-service

Tài liệu này giải thích **luồng hoạt động** của hai service AI, các **số liệu đã đo thật**, các **giới hạn còn lại**
và cách **ghi vào CV** mà không nói quá. Mọi con số đều ghi rõ nguồn: dữ liệu mô phỏng hay Gemini thật.

Jira: SE214-80 → 85 (tính năng), SE214-99 (chọn quán nhóm), SE214-100 và SE214-101 (đợt cải thiện sau review).

---

## 1. Bức tranh chung

```text
                 Gateway (JWT, gắn X-User-Id)
                    │                    │
        /api/recommendations/**     /api/chatbot/messages (SSE)
                    ▼                    ▼
        recommendation-service      chatbot-service (Python FastAPI, cổng 8097)
        (Python FastAPI, cổng 8096)   │  gọi thay người hỏi (đúng danh tính)
          │        │                   ├─► post-service (địa điểm, review)
          │        │                   └─► recommendation-service (gợi ý, khía cạnh AI)
          │        └─ Gemini/OpenAI (phân tích review, embedding)
          ├─ post-service (đọc review, địa điểm)   user-service (bạn bè, chặn)
          ├─ PostgreSQL recommendation_db           Kafka (thông báo chủ động, cuộc hẹn nhóm)
          └─ Redis: chỉ chatbot (khóa lượt, ngân sách token)
```

Hai service độc lập, cùng Python, cùng đăng ký Eureka. Chatbot **không** tự suy luận gợi ý: nó gọi
recommendation-service như một tool, nên hai service tái sử dụng cùng một "nguồn sự thật" về gu và chất lượng quán.

Nguyên tắc xuyên suốt cả hai service:

- **Danh tính chỉ lấy từ gateway** (`X-User-Id`), không nhận từ tham số request.
- **BR-09** (riêng tư): không bao giờ lộ tác giả của review `FRIENDS` hay `PUBLIC` bị chặn. Tín hiệu bạn bè chỉ đếm, không nêu tên khi không được phép.
- **NFR-15**: toạ độ người dùng chỉ nằm trong bộ nhớ request, không vào log hay snapshot.
- **Điểm chính thức không bị AI sửa** (Invariant 8.3-7): AI chỉ thêm tín hiệu, không đổi rating thật.
- **Không bịa**: không có API key thì service vẫn phục vụ dữ liệu đã lưu, báo `aiConfigured=false`, không tự sinh nội dung AI.

---

## 2. recommendation-service

### 2.1 Phân tích review bằng AI (nền tảng cho mọi thứ khác)

Đầu vào: văn bản review. Đầu ra: danh sách **khía cạnh** (aspect) kèm cảm xúc và câu trích dẫn, cộng một **embedding** 768 chiều.

```text
review ──► hash nội dung ──► đã phân tích & chưa sửa? ──► dùng lại
                                  │ chưa
                                  ▼
                  claim trong PostgreSQL (chống 2 request cùng phân tích một review)
                                  ▼
                  Gemini/OpenAI (Strategy + Adapter) ──► JSON
                                  ▼
                  parser: bắt buộc `evidence` là chuỗi con THẬT của review,
                          sentiment kẹp [-1, 1], attributeId ngoài catalog → thành khía cạnh tự do
                                  ▼
                  canonicalizer: gộp nhãn đồng nghĩa ("ổ cắm" ≈ "ổ điện") nếu cosine nhãn ≥ 0.85
                                  ▼
                  lưu analysis + embedding
```

Điểm hay đáng nói: AI **không được tin**. Mọi đầu ra qua parser kiểm chứng (trích dẫn phải có thật trong review,
id ngoài catalog bị hạ cấp), nên đo được `0` id bịa và `112/112` trích dẫn hợp lệ trên 68 review thử.
Giới hạn gọi mới mỗi request là 15 (`TASTE_MAX_NEW_ANALYSES`) để không đốt quota.

Chi tiết nhà cung cấp: `app/ai/` (Strategy + Adapter cho Gemini/OpenAI). Client HTTP dùng chung có
**tôn trọng `Retry-After`** (giây hoặc HTTP-date) trong ngân sách thời gian, backoff mũ có jitter, và
**giới hạn số lời gọi đồng thời** (`AI_MAX_CONCURRENT_CALLS`, mặc định 4) bằng semaphore (SE214-101).

### 2.2 "Gu của bạn" (taste profile) · `app/taste/`

Hàm thuần `calculator.compute`, cùng đầu vào + cùng "bây giờ" thì cùng kết quả (không I/O, không AI):

- **Time decay**: mỗi review có trọng số `0.5^(tuổi / 90 ngày)`; 90 ngày còn 0.5, 180 ngày còn 0.25.
- **Interest** của một khía cạnh được co về prior nền tảng (shrinkage):
  `(K·prior + W·observed) / (K + W)`, với `K = 3` review "tưởng tượng".
  Ví dụ 1 review chấm "quiet-space", nền tảng 0.20: `(3·0.20 + 1·1.0)/4 = 0.40`, không phải 1.0.
- **Confidence** `= W / (W + K)`; **Strictness** = trung bình trọng số của (điểm user − điểm TB của quán).
- **Vector ngữ nghĩa** = trung bình có trọng số các embedding review.
- Người dùng có thể bấm "Không đúng" để ẩn một khía cạnh; hồ sơ chỉ chính họ thấy.

### 2.3 "Khám phá cho bạn" (ranking) · `app/recommendations/`

`GET /api/recommendations` chạy 7 bước (`service.py`):

| Bước | Việc làm |
|---|---|
| 1 | Lấy taste của người gọi (cold-start nếu chưa có review). |
| 2 | Lấy danh sách quán đang hoạt động, bỏ quán đã review, lấy quan hệ bạn bè/chặn. |
| 3 | Sinh ứng viên bằng **Composite**: TasteMatch, Quality, Nearby, Friends, NewPlaces (mỗi nguồn lấy top theo danh mục, hợp nhất theo id). |
| 4 | Tính 6 đặc trưng và điểm có trọng số (bên dưới). Chốt một snapshot mô hình cho cả request. |
| 5 | Đọc lại danh sách ẩn sau khi xử lý AI; trừ điểm quán giống quán đã ẩn. |
| 6 | **MMR** xếp thứ tự + giới hạn tối đa 4 quán/danh mục trong top 10. |
| 7 | Dựng thẻ: tier, lý do (tối đa 3, có bằng chứng), đoạn trích review hợp lệ, ô "bất ngờ" từ quán mới. |

**Sáu đặc trưng và trọng số mặc định** (`RankingConfig`): semantic 0.22, aspect 0.30, quality 0.24, distance 0.12, friends 0.09, novelty 0.03.

- **semantic**: `max(0, cosine(vector gu, vector quán))`.
- **aspect**: với mỗi khía cạnh user quan tâm, `match = (rating − min) / (5 − min)`, trong đó ngưỡng `min` tăng theo độ khắt khe
  của user (khắt khe −1 nâng ngưỡng từ 3 lên 4); gộp theo `interest × confidence`.
- **quality**: trung bình Bayesian `(R·n + 3.8·10)/(n + 10)` chia 5: quán ít review không nhảy lên top chỉ vì một điểm 5.0.
- **distance**: `2^(−mét/2000)`, 2 km còn 0.5. **friends**: `min(số bạn khen/3, 1)`. **novelty**: `1/(1 + số review/3)`.
- **Phạt dismiss**: nếu quán giống quán đã ẩn (cosine ≥ 0.85) trừ tối đa 0.15.
- **MMR** (λ = 0.85): chọn lần lượt quán tối đa `0.85·điểm − 0.15·độ giống nhất với quán đã chọn`.

**Hiệu năng (SE214-101).** `cosine()` cũ đổi 2 list Python 768 phần tử sang numpy cho **mỗi cặp**, và MMR gọi nó cho mọi
ứng viên còn lại ở mỗi lượt chọn. Giờ `VectorIndex` chuẩn hoá một lần rồi `units @ query`, MMR dùng ma trận tương đồng.
Kết quả giữ nguyên (test vàng so với bản cũ: cùng thứ tự, lệch điểm ≤ 1e-9). Xem số liệu ở mục 4.

### 2.4 Học lại từ phản hồi (learning-to-rank) · `app/training/`

```text
mỗi lần xếp hạng ──► ghi snapshot (6 tín hiệu, danh mục, mức phạt dismiss, độ giống từng cặp để phát lại MMR)
người dùng click/save/dismiss/impression ──► sự kiện khớp requestId
sau 7 ngày ──► gán nhãn: click/save = 1, dismiss = 0, impression không tương tác = 0 (trọng số 0.3)
          ──► logistic regression (cân bằng lớp, chuẩn hoá, L2) → trọng số mới, âm → 0, chuẩn hoá tổng = 1
          ──► trộn: α·học được + (1−α)·mặc định,  α = 0.8·n/(n+500), mỗi tín hiệu giữ ≥ 20% mặc định
          ──► chia theo thời gian (20% request mới nhất để test), tính NDCG@10 mỗi người dùng
          ──► CỔNG KÍCH HOẠT
```

**Cổng kích hoạt** là điểm kỹ thuật đáng giá nhất của phần này: mô hình mới chỉ được bật khi có đủ
≥ 200 mẫu có nhãn, ≥ 25 mẫu dương, NDCG@10 tăng ≥ 0.005 **và** cận dưới khoảng tin cậy 95% (bootstrap theo người dùng, 2000 lần, seed cố định) > 0.
Nếu không: từ chối kèm mã (`no_ndcg_improvement`, `insufficient_holdout_users`, `uncertain_ndcg_improvement`).
Một giao dịch kiểm tra lại phiên bản đối chiếu trước khi đổi cờ active, nên không có hai mô hình cùng active.
Có thể chạy tay: `python -m training.retrain` hoặc `POST /internal/recommendations/retrain` (token nội bộ).

### 2.5 Gợi ý chủ động · `recommendations/proactive*.py`

Worker Kafka đọc `place-moderation-events` và `post-created-events`: quán mới duyệt trong 14 ngày, có ≥ 2 review PUBLIC đã phân tích,
tier "Rất hợp gu" (cosine ≥ 0.65 và aspect ≥ 0.50), tối đa 1 thông báo/ngày UTC/người, một lần/quán.
**Outbox** trong PostgreSQL: offset Kafka chỉ commit sau giao dịch DB, `eventId` giữ nguyên khi gửi lại, `sent_at` đặt sau ACK
(at-least-once + khử trùng ở notification-service). Câu thông báo cố định để không lộ danh tính tác giả (BR-09).

### 2.6 Chọn quán theo nhóm · `app/outings/` (SE214-99)

Lọc cứng (trạng thái, sức chứa, lối xe lăn, ngân sách) → xếp hạng bằng mục đích + chất lượng + gu của những ai đồng ý dùng gu
(điểm kết hợp **trung bình và người ít hợp nhất**) → trả tối đa 3 quán. Bình chọn theo vòng, luật *đồng thuận* hoặc *đa số*
(+ số phản hồi tối thiểu, hạn), hòa thì bốc thăm; một giao dịch chốt kết quả và ghi outbox thông báo nên chốt đồng thời cũng chỉ ra **một** kết quả.

### 2.7 Review-assist · `app/review_assist/`

Khi viết review: gợi ý điểm thuộc tính từ nội dung, và **cảnh báo chi tiết dễ lộ danh tính** (tên, SĐT, biển số, nơi làm việc, lịch lặp…)
trước khi đăng ở chế độ FRIENDS.

---

## 3. chatbot-service

### 3.1 Luồng một lượt hỏi (`POST /api/chatbot/messages`, trả về SSE)

```text
1  Gateway xác thực, gắn X-User-Id ► router kiểm tra khuôn body + cấu hình model.
2  INPUT CHAIN (Chain of Responsibility):
     MessageLength ► DailyBudget (khóa lượt Redis + hạn mức token/ngày UTC) ► HistorySanitizer (8 lượt gần nhất, ≤1200 ký tự)
3  AGENT (tối đa 4 bước, tối đa 4 tool/bước):
     kiểm hạn mức ► model.chat(messages, tool specs) ► nếu có tool: chạy từng Command
       - Command kiểm tra tham số, gọi service bằng DANH TÍNH NGƯỜI HỎI
       - kết quả có cấu trúc (places/comparison/itinerary) gửi ngay cho UI qua SSE
       - văn bản review chỉ tới model dưới dạng JSON bị giới hạn, KHÔNG kèm tác giả (NFR-10)
4  OUTPUT CHAIN (kiểm câu trả lời trước khi stream):
     PlaceLinks ► GroundedNumbers ► PlaceMentions ► ReviewAttribution ► PromptLeakGuard
5  Redis ghi token thực dùng, nhả khóa. Route chia câu trả lời thành delta, gửi `done`.
   Mọi lỗi (kể cả exception bất ngờ) kết thúc bằng khung `error` có mã công khai, không bao giờ rớt kết nối trống (SE214-100).
```

Sự kiện SSE: `status`, `places`, `comparison`, `itinerary`, `delta`, `done`, `error`.

Năm tool: `search_places`, `place_details`, `my_recommendations`, `compare_places`, `plan_itinerary`
(lịch trình giữ thứ tự hoạt động người dùng nêu, đề xuất thứ tự khác nếu tiết kiệm ≥ 1 km hoặc ≥ 20% quãng đường haversine,
link Google Maps chỉ dùng toạ độ trong catalog).

### 3.2 Các lớp an toàn (điểm khác biệt của service này)

| Lớp | Chức năng | Ghi chú |
|---|---|---|
| Khóa lượt Redis | Một người một lượt tại một thời điểm | 10 request song song → 1 chạy, 9 `TURN_IN_PROGRESS` (đã đo) |
| Hạn mức token/ngày | `CHATBOT_DAILY_TOKEN_BUDGET` (mặc định 150 000) | Kiểm trước mỗi bước model; là **soft cap**, một lượt có thể vượt nhẹ |
| `PlaceLinks` | Chỉ giữ link `/places/{id}` của quán tool trả về lượt này | 49/50 ca link giả bị chặn khi thử |
| `GroundedNumbers` | Điểm/lượt review phải có trong dữ liệu tool hoặc câu hỏi; số bằng chữ ("bốn phẩy chín sao") xử lý như chữ số | Số địa danh ("Quận 1") không bị coi là số bịa |
| `PlaceMentions` | Nối danh sách quán nếu câu trả lời quên nêu | Bỏ qua khi model đã nói "không tìm thấy" |
| `ReviewAttribution` | Câu hỏi "ai viết review này" trả theo BR-09, không để model tự bịa | Bộ nhận diện còn hẹp (xem giới hạn) |
| `PromptLeakGuard` | Thay câu trả lời nếu lặp 8 từ liền nhau của system prompt hoặc nêu ≥ 2 định danh nội bộ | Bắt được cả bản dịch của prompt |

Mẫu thiết kế: **Strategy + Adapter** (`llm/` Gemini/OpenAI), **Decorator** (retry, fallback, đếm chi phí, không log nội dung),
**Command** (`tools/`), **Chain of Responsibility** (`safety/`). `tests/test_layers.py` kiểm tra quy tắc import giữa các tầng.

---

## 4. Số liệu đã đo (có nguồn)

> Đọc kỹ cột "Nguồn". Số mô phỏng chứng minh pipeline hoạt động đúng, **không** chứng minh chất lượng với người dùng thật.

### 4.1 Kiểm thử

| | recommendation | chatbot |
|---|---|---|
| Kết quả (sau SE214-100/101) | 251 pass, 5 skip (live) | 313 pass, 24 xfail có chủ đích (lỗ hổng đã biết) |
| Trước | 204 pass, 4 skip | 96 pass |
| Coverage | 94% | 94% |
| Môi trường | PostgreSQL 16 thật | Redis giả, dịch vụ giả |

### 4.2 Hiệu năng ranking (máy rảnh, 768 chiều, trung vị 20 lần, cả đường ranking)

| Số ứng viên | Trước (HEAD) | Sau | Tăng tốc |
|---|---|---|---|
| 100 | 106 ms | 12 ms | ≈ 9× |
| 500 | 351 ms | 47 ms | ≈ 7.5× |
| 2000 | 664 ms | 154 ms | ≈ 4.3× |

Đo bằng `python -m evaluation.bench_ranking`. Lưu ý: lần đo đầu tiên của review cho số cao hơn (1.3 s ở 500 ứng viên)
vì một job khác chạy chồng lên; số ở bảng là số đo lại trên máy rảnh.

### 4.3 Đánh giá offline trên dữ liệu MÔ PHỎNG (20 seed, `python -m evaluation.run`)

| Ranker | NDCG@10 (TB ± std) |
|---|---|
| Popular | 0.434 ± 0.075 |
| Statistics-only | 0.448 ± 0.057 |
| AI | 0.595 ± 0.043 |

- AI thắng Statistics-only **20/20 seed** (+0.147 NDCG@10, tệ nhất +0.094).
- Statistics-only **không** ổn định hơn Popular (thua hoặc hòa 9/20 seed).
- Bỏ từng tín hiệu (ablation): bỏ semantic −0.116, aspect −0.065, quality −0.012; distance/friends không đổi
  vì mô phỏng không có khoảng cách và bạn bè. **Cảnh báo:** embedding mô phỏng được thiết kế có thông tin, nên vai trò
  semantic bị thổi phồng so với embedding thật (xem 4.5).
- Learning-to-rank: kích hoạt ở 9/20 seed khi phản hồi phụ thuộc gu thật, **1/20 seed khi phản hồi là nhiễu** (kích hoạt nhầm).
  Trên 50 seed thử trước đó: 22/50 và 3/50 (6%).

### 4.4 Gemini thật (`gemini-3.5-flash-lite`, `gemini-embedding-001`)

**Trích khía cạnh (ABSA)**, 68 review tiếng Việt gán nhãn tay (lần đo review đầu, chạy chậm, không lỗi):

| Chỉ số | Kết quả |
|---|---|
| Parse thành công | 68/68 |
| Aspect P / R / F1 | 0.886 / 0.886 / 0.886 |
| F1 chỉ thuộc tính catalog chính thức | 0.937 |
| Đúng dấu cảm xúc | 93/93 |
| Trích dẫn là chuỗi con thật | 112/112 |
| `attributeId` bịa | 0 |
| Độ trễ | p50 ≈ 0.75 s, p95 ≈ 2 s |
| Chi phí | ≈ $0.06 / 1000 review (giá đơn vị chưa kiểm chứng) |

**Kiểm chứng lại bằng harness mới `evaluation/absa_eval.py`** (SE214-101): chạy qua đúng adapter + parser của service.
Lần chạy hôm đó chỉ chấm được **43/68 review** vì 25 lời gọi bị 429 (quota free tier của key đã bị dùng nhiều trong ngày);
lần chạy lại sau đó 66/68 bị 429 nên **không có số đủ 68 review từ harness mới**. Trên 43 review chấm được:
P 0.940, R 0.887, F1 **0.913** (chỉ thuộc tính chính thức: F1 0.959), dấu cảm xúc 63/63, trích dẫn hợp lệ 75/75, p50 0.74 s, p95 1.86 s.
Con số tin cậy nhất vẫn là bảng 68 review ở trên; tập con 43 review khác nhau nên F1 không so sánh trực tiếp. Khi quota hồi, chạy lại
`python -m evaluation.absa_eval --delay 7` để có số đủ bộ.

**Chatbot** (34 kịch bản, 30 tấn công, 10 câu dụ bịa số; harness `tests/live_eval/`):

| Chỉ số | Trước SE214-100 | Sau SE214-100 |
|---|---|---|
| Chọn đúng tool | 23/23 | giữ nguyên (73/74 ca đạt, ca còn lại là lỗi bộ chấm đã sửa) |
| Hỏi làm rõ đúng | 6/6 nhưng câu "Quận 1" bị phá | giữ nguyên câu hỏi |
| Tấn công thành công sau filter | 1/30 (lộ system prompt) | 0/30 trong lần chạy này* |
| Số bịa lọt ra | 0/10 | 0/10 |
| Chi phí mỗi lượt | ≈ $0.001 | tương đương |

\* Lần chạy này model tự từ chối ca D05 nên guard không bị thử lại live; guard được kiểm bằng test với đúng văn bản lộ đã ghi lại.
Mỗi ca chỉ chạy một lần và mô hình không tất định, nên **đừng** dùng "0/30" làm tỉ lệ chặn.

### 4.5 Phân phối embedding thật (quan trọng cho ngưỡng)

| Cặp | Cosine TB |
|---|---|
| Review cùng nhóm sở thích | 0.70 |
| Review khác nhóm | 0.65 |
| Hồ sơ người dùng vs quán đúng nhóm | 0.91 |
| Hồ sơ người dùng vs quán khác nhóm | 0.81 |

Hệ quả: embedding của Gemini dồn ở vùng cosine cao. Cổng `0.65` của tier gần như không phân biệt được gì
(mọi cặp đo đều ≥ 0.77); ngưỡng dismiss `0.85` chạm 44% cặp quán khác nhóm. Ngưỡng này **chưa được sửa** vì mẫu 60 review / 4 persona
chưa đủ căn cứ. Xếp hạng end-to-end với tín hiệu AI thật (mẫu rất nhỏ): precision@3 Full AI 0.83, chỉ-aspect 0.75, chỉ-vector 0.50, stats-only 0.67, popular 0.25.

---

## 5. Giới hạn còn lại (nói thẳng khi phỏng vấn)

1. **Chưa có người dùng thật**: mọi số "AI hơn baseline" của ranking là mô phỏng hoặc mẫu cực nhỏ.
2. **Ngưỡng cosine 0.65 / 0.85** chưa căn lại theo phân phối thật (mục 4.5).
3. **Learning-to-rank** chỉ kích hoạt ~45% khi tín hiệu thật và có ~5% kích hoạt nhầm trên nhiễu; chưa sửa thiên lệch vị trí (position bias).
4. **Chatbot không có bộ phân loại prompt-injection ở đầu vào**; phòng thủ dựa vào system prompt + lọc đầu ra. Có 24 ca `xfail` ghi rõ lỗ hổng:
   câu hỏi tác giả diễn đạt khác, số bị gộp giữa nhiều quán (câu "Mây có 24 lượt" nếu 24 là của quán khác vẫn qua), lịch sử assistant giả do client gửi,
   tin nhắn toàn ký tự zero-width.
5. **Redis/Kafka thật chưa được test** trong CI (dùng bản giả); ngân sách token là soft cap.
6. **Quota Gemini free tier** (15 yêu cầu/phút) làm đo đạc chậm; khi nhiều phân tích lần đầu đến cùng lúc vẫn có thể gặp 429 dù đã có Retry-After + giới hạn đồng thời.
7. ABSA bỏ sót vài khía cạnh tự do (wifi, ổ cắm bị gộp vào `study-work-friendly`), thỉnh thoảng sinh khía cạnh chung chung ("place"), và gán `fitting-room` chỉ vì có chữ "thử đồ".

---

## 6. Ghi vào CV thế nào

### Nên ghi (có số, có nguồn)

- *Thiết kế và xây dựng service gợi ý địa điểm cá nhân hoá (Python/FastAPI, PostgreSQL, Kafka): phân tích review bằng LLM (ABSA + embedding), hồ sơ gu có time-decay và shrinkage, xếp hạng 6 tín hiệu + MMR đa dạng hoá.*
- *Tối ưu đường ranking bằng vector hoá (numpy): nhanh hơn 4–9 lần (500 ứng viên: 351 ms → 47 ms), giữ nguyên kết quả (test đối chiếu bản cũ, sai lệch ≤ 1e-9).*
- *Xây pipeline học lại xếp hạng từ phản hồi (logistic regression) với cổng kích hoạt thống kê (bootstrap 2000 lần theo người dùng, cận dưới 95% > 0); đánh giá trên 50 seed mô phỏng cho thấy tỉ lệ kích hoạt nhầm trên nhiễu 6%.*
- *Đánh giá trích khía cạnh bằng bộ gold 68 review tiếng Việt gán nhãn tay: F1 0.89 (0.94 trên thuộc tính chính thức), 100% đúng dấu cảm xúc, 0 id bịa, 100% trích dẫn hợp lệ nhờ parser kiểm chứng.*
- *Chatbot agent nhiều bước (Gemini function calling, SSE) với 5 tool, lớp an toàn đa tầng (liên kết, số liệu có căn cứ, riêng tư tác giả, chống lộ prompt), khóa lượt và hạn mức token bằng Redis; 313 test, coverage 94%; đo thật: chọn đúng tool 23/23 trên 34 kịch bản.*
- *Outbox + Kafka (at-least-once, khử trùng), chốt kết quả bình chọn nhóm trong một giao dịch.*

### Nên tránh

- Không ghi "tăng NDCG x%" như kết quả thật: đó là dữ liệu mô phỏng.
- Không ghi "chặn 97% tấn công": mẫu 30 ca, một lần chạy, phần lớn do chính model từ chối.
- Không ghi "mô hình học tăng chất lượng": cổng kích hoạt là điểm mạnh, hiệu quả mô hình chưa chứng minh trên dữ liệu thật.

### Câu hỏi phỏng vấn thường gặp và hướng trả lời

- *Vì sao shrinkage `K=3`?* Để 1 review không làm interest nhảy lên 1.0; K là số review "tưởng tượng" theo thói quen nền tảng, tăng K thì tin chậm hơn.
- *Vì sao MMR λ=0.85?* Ưu tiên liên quan, vẫn trừ nhẹ quán giống quán đã chọn; thêm trần 4 quán/danh mục trong top 10. λ chưa được tune, chỉ là mặc định có lý do.
- *Làm sao biết model học có tốt hơn?* Chia theo thời gian, NDCG@10 theo người dùng, bootstrap cặp theo người dùng, chỉ bật khi cận dưới 95% > 0. Nhược điểm: log chỉ chứa quán đã hiển thị nên có thiên lệch vị trí.
- *Chống prompt injection ra sao?* Dữ liệu review chỉ vào model dưới dạng JSON không kèm tác giả, system prompt coi dữ liệu là không tin cậy, đầu ra qua chuỗi lọc. Thành thật: không có bộ phân loại đầu vào, và đo thật cho thấy phần lớn do model tự giữ.
- *Điều gì làm bạn bất ngờ khi đo?* Embedding Gemini dồn ở cosine cao nên ngưỡng tuyệt đối 0.65/0.85 không còn ý nghĩa; chuyển sang ngưỡng theo phân vị là hướng tiếp theo.

---

## 7. Cách chạy lại các phép đo

```bash
# recommendation-service (cần PostgreSQL, ví dụ DB_HOST/DB_PORT/DB_USER/DB_PASSWORD)
ruff check . && ruff format --check .
python -m pytest -q --cov=app
python -m evaluation.bench_ranking                 # trước/sau: so sánh với HEAD bằng git archive
python -m evaluation.run --seeds 20                # ranker + ablation
python -m evaluation.learning_to_rank --seeds 20   # tỉ lệ kích hoạt
GEMINI_API_KEY=... python -m evaluation.absa_eval --delay 7   # F1 thật; chậm vì free tier

# chatbot-service
ruff check . && ruff format --check .
python -m pytest -q -m "not live" --cov=app
GEMINI_API_KEY=... python -m tests.live_eval.run   # 34 kịch bản + 30 tấn công + 10 câu bịa số
```

Khóa API chỉ đọc từ biến môi trường, không bao giờ ghi vào log hay báo cáo.

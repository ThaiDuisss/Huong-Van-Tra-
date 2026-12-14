# HVTRA — Recommendation Demo Readiness & Benchmark 60% Target V1

Ngày audit: **08/12/2026, Asia/Bangkok (UTC+07:00)**. Source tại `e047dd177dc40ec20c2149cc63025d348ab9cbf9`, nhánh `feature/order-service`, cộng working tree hiện hành.

**Chưa đạt mục tiêu Precision@5 ≥ 60% cho cả năm luồng và chưa nghiệm thu demo live.** Đã tạo bộ công cụ audit READ-ONLY, baseline có nguồn dữ liệu, bộ demo cô lập, benchmark dùng lại source phục vụ thực tế và kế hoạch cải thiện. Không thay đổi thuật toán/trọng số production, không nạp fixture vào shared DB, không chạy Flyway hay khởi động service.

Xem [Workbench](WORKBENCH.md) để đối chiếu đúng sáu metric; [baseline JSON](evidence/baseline_workbench.json), [demo JSON](evidence/demo_workbench.json) và [kiểm tra tính đúng đắn](evidence/validation.json) là bằng chứng máy đọc được.

## 1. Phạm vi và mức xác minh

Phạm vi gồm Taste Level 1, EXPLORE, FAMILIAR, Personalized Ingredient và Ingredient Combination. Personalized BOM là endpoint riêng, không được dùng thay cho Ingredient Combination.

[Source index](evidence/source_index.json) kiểm kê, hash và phân tích AST toàn bộ **218 file Python / 26.186 dòng** trong `app/` và `offline_benchmark/`. Đã đọc và truy vết các đường API, scoring, dữ liệu, ingestion, eligibility, filters, cấu hình và evaluation liên quan; đối chiếu thêm Catalog taste snapshot và Inventory custom bundle availability. Đây là kiểm kê toàn bộ và review tập trung các đường thực thi, không phải tuyên bố đã review thủ công từng dòng của toàn bộ sáu microservice. Source index giữ tên symbol và số dòng để tiếp tục kiểm tra.

Audit DB dùng PyMySQL trực tiếp, `SET SESSION TRANSACTION READ ONLY`, `START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY`, rồi rollback. Không import `app.main`, không chạy ứng dụng Java; Flyway, SQL initialization và storage initialization không được kích hoạt trong đường audit. Không có SQL ghi hoặc thao tác storage/Kafka của phiên audit. Các ứng dụng khác vẫn có thể đang ghi DB. Mỗi database có snapshot riêng; không có snapshot nguyên tử xuyên sáu service.

Các endpoint recommendation chung có thể tạo snapshot, endpoint Ingredient có thể ghi log và taste refresh có thể publish projection. Vì vậy không gọi chúng lên shared DB để lấy baseline. Probe runtime chỉ GET health ở loopback; cả bốn endpoint Catalog, Customer, Inventory, Recommendation đều timeout tại thời điểm kiểm tra. Điều này chỉ chứng minh chưa truy cập được từ phiên audit, không chứng minh các service đã dừng ở mọi host. Xem [runtime health](evidence/runtime_health.json).

## 2. Phase 1 — Thuật toán và cấu hình đã đối chiếu

### 2.1 Taste Level 1

Đường phục vụ: [taste preview](../app/service/taste_recommendation_service.py), [taste rules](../app/recommendation/taste_rules.py), [projection](../app/service/taste_catalog_sync_service.py).

- Dùng luật matching xác định, `TASTE_RULES_V1`, không dùng LightFM hay logistic model cho preview này.
- Mỗi hard group cần ít nhất một giá trị giao nhau với sensory đã quan sát; một group không khớp loại candidate. `UNKNOWN` không phải bằng chứng khớp.
- Soft points = tổng trọng số lớn nhất khớp trong từng attribute. Mẫu số = tổng trọng số lớn nhất được yêu cầu ở từng soft attribute. Không có soft thì điểm hợp lệ là 1. Thứ tự dùng integer points; điểm hiển thị làm tròn bốn chữ số.
- Tie-break theo product UUID rồi variant UUID. Gom variant tương thích theo product và trả tối đa năm product.
- Đầu vào là taxonomy được hỗ trợ, preparation phù hợp và projection chứa approved profile đúng composition revision/digest. Catalog kiểm tra basis, preparation và profile digest trước khi publish. Kiểm tra stock độc lập. TTL mặc định 300 giây; stale projection không trở thành profile hợp lệ.

### 2.2 EXPLORE và FAMILIAR

Đường phục vụ: [API routes](../app/api/recommendations.py), [personalized service](../app/service/explore_recommendation_service.py), [features](../app/recommendation/taste_ranking_features.py), [history](../app/repositories/explore_history_repository.py), [shared inputs](../app/service/level2_serving_inputs.py).

Eligibility hiện tại là **ít nhất 5 đơn còn bằng chứng mua giữ lại**, không phải số event hay số dòng hàng. Một đơn có nhiều dòng không được đếm thành nhiều đơn. Trừ return theo đúng order item/variant; full return loại tín hiệu retained nhưng sản phẩm đã mua vẫn không trở thành hàng mới cho EXPLORE. Cả occurred-at và observed-at cần không vượt cutoff. Signed/legacy return được đối chiếu để tránh đếm trùng. FAMILIAR chỉ lấy sản phẩm có retained history; EXPLORE loại toàn bộ purchased IDs.

Candidate live cần commercial product/variant active, sellable, giá hữu hạn không âm, không phải customer bundle và có Inventory availability. Nếu Inventory không xác minh được, trả trạng thái unavailable; không tự coi mọi candidate là có hàng. Có fallback đọc mirror khi Catalog thất bại, cần phân biệt nhánh này với Catalog live.

V1 component dùng TF-IDF trên từ trong tên, category code và ingredient codes type=1 của active BOM. IDF là `1 + ln((1+N)/(1+df))`, vector product chuẩn hóa L2. Content score lấy tích vô hướng với profile mua; CF là cosine giữa các cột product trong ma trận purchase counts, bỏ self similarity. Hybrid = `0.60 × minmax(Content) + 0.40 × minmax(CF)` trên candidate sau filtering; component phẳng chuẩn hóa thành 0. Nguồn: [v1_model.py](../app/recommendation/v1_model.py).

Không được suy ra mọi response Level 2 đều dùng hybrid 60/40 làm điểm cuối:

- EXPLORE baseline tạo token affinity từ net quantity, cộng `0.25 × operational return count`, trừ `0.75 × CHANGE_OF_MIND count`; category token có hệ số 2. Affinity candidate cộng `0.35 × hybrid`, rồi min-max. Có taste: `0.45 × taste + 0.40 × affinity + 0.15 × popularity`. Thiếu taste: `0.75 × affinity + 0.25 × popularity`.
- FAMILIAR behavioral = `(0.45 × minmax(log1p(frequency)) + 0.30 × minmax(log1p(net quantity)) + 0.25 × recency) × return factor`. Recency = `1/(1+days/30)`; return factor = `max(0, 1 − 0.35 × change_mind/purchased_lines − 0.05 × operational_returns/purchased_lines)`. Có taste: `0.65 × behavioral + 0.35 × taste`; thiếu taste dùng behavioral.
- Taste compatibility dùng `0.65 × hard mean + 0.35 × soft mean` nếu có cả hai; chỉ có một nhóm thì dùng nhóm đó; thiếu thông tin dùng prior 0,5. Các variant khác preparation không được gộp tùy ý.
- Logistic taste reranker chỉ được dùng khi activation manifest, provenance/approval, taxonomy, artifact/catalog fingerprint và behavioral signal thỏa điều kiện. Nhánh demo model riêng cũng cần manifest và cờ bật riêng. Không có bằng chứng môi trường của tiến trình đang chạy để khẳng định một trong hai nhánh này đang active.

Endpoint V1 chung còn có routing threshold **2 đơn** và có thể fallback popularity. Nó khác eligibility 5 đơn của EXPLORE/FAMILIAR; không dùng benchmark endpoint chung làm kết quả Level 2.

### 2.3 Personalized Ingredient

Nguồn: [Ingredient service](../app/service/ingredient_recommendation_service.py), [retained ingredient evidence](../app/repositories/ingredient_history_repository.py), [Catalog BOM normalization](../app/clients/bom_catalog_client.py), [retail/warehouse filtering](../app/clients/ingredient_availability_client.py).

Chỉ đọc retained lines từ receipt có signed/APPLIED gate theo source. Có ít nhất 5 đơn hợp lệ, tính cả custom bundle có components. Product dùng **BOM hiện hành** làm `PRODUCT_BOM_PROXY`; custom bundle dùng component snapshot trực tiếp. Proxy hiện hành không phải lịch sử công thức tại ngày bán.

Với dòng hàng `l`, đóng góp cho nguyên liệu `i`:

`w(l,i) = source_weight × log1p(min(retained_quantity,5)) × 2^(−age_days/60) × grams(i)/total_recipe_grams`.

`B(i) = tổng w(l,i) / max_j tổng w(l,j)`. Proxy weight mặc định 1, direct custom bundle 1,5. Đơn vị phải quy đổi khối lượng hợp lệ; không nhận một phần denominator khi một component không quy đổi được.

Catalog prior `C(i) = số recipe chứa i / tần suất lớn nhất`. Pair `P(i,j) = cooccurrence(i,j)/sqrt(freq(i)×freq(j))` khi support ít nhất 2 BOM. Khi đã chọn nhiều nguyên liệu, pair score của một gợi ý là **max** liên kết với thành viên đã chọn.

Điểm ban đầu: `min(1, 0.85B + 0.15C)`. Có selection: `min(1, 0.65B + 0.25P + 0.10C)`. Candidate cần nguyên liệu retail type=1, active, giá dương, đơn vị đúng Catalog↔Inventory, stock WAREHOUSE đủ probe 0,001 theo đơn vị kho; loại nguyên liệu đã chọn. Đây chỉ là probe availability, không xác minh đủ số lượng cho một công thức sẽ đóng gói sau đó.

### 2.4 Ingredient Combination

Nguồn: [ingredient_combination.py](../app/service/ingredient_combination.py).

Sinh tập không thứ tự từ pool giới hạn mặc định 12, giữ selection cố định, kích thước 2–4 và cần thêm ít nhất một thành viên mới. Ưu tiên size từ BOM liên quan; tối thiểu 3 BOM liên quan, ngưỡng plausibility 0,60 so với size mạnh nhất; thiếu bằng chứng thì dùng global BOM hoặc default size 2/3 khi khả thi.

Điểm = `min(1, 0.65 × mean(B members) + 0.25 × mean(all unordered pair scores) + 0.10 × mean(C members))`. Có kiểm tra bằng chứng cho từng thành viên mới; reserve best result cho mỗi size rồi điền theo thứ tự điểm; tối đa năm tổ hợp. ID tổ hợp là UUID xác định từ tập ingredient IDs. Pair support trong code đếm **recipe/variant**, chưa tự loại những variant cùng tập thành viên. Tổ hợp ở đây chưa có tỷ lệ gram để đánh giá khẩu vị hoặc định lượng thành phẩm.

### 2.5 Defaults và runtime overrides

[reconciliation.json](evidence/reconciliation.json) ghi allowlist cấu hình hiệu lực trong chính tiến trình audit, không chứa secrets. `Settings` đọc biến môi trường và file được chọn. `recommend.env` trỏ `recommend_app`, bật auto refresh, có Inventory/Customer URLs, stock timeout 10 giây; `.env` trỏ `recommendation_db`, thiếu Inventory/Customer URLs và auto refresh tắt. Cần chọn rõ env file khi tái chạy.

Không có override Ingredient weights trong hai file đã kiểm tra; các giá trị trên là default được resolve trong audit. Cả taste reranker manifest và Level 2 demo manifest đều null trong cấu hình audit. **Môi trường tiến trình live, container overrides và artifact đang được load: `UNVERIFIED`.** Sự hiện diện của đường dẫn `lightfm_model.pkl` không chứng minh LightFM đang phục vụ; source route hiện tại dùng các nhánh nêu trên.

## 3. Phase 1 — Database thực tế

[database_audit.json](evidence/database_audit.json) lưu database identity, read-only flag, toàn bộ table/column/type/key và FK đã truy vấn từ `information_schema`; [input manifest](evidence/input_manifest.json) pin byte hash của snapshot. Không suy schema từ entity rồi gọi đó là schema live.

| Database | Các bảng và số lượng có ý nghĩa cho scope |
| --- | --- |
| catalog_db | products 132; product_variants 198; ingredients 84; bom_items 303; 192 variant có BOM chưa deleted; variant_taste_profiles 113 gồm 63 APPROVED/50 DRAFT; projection nhận 62 profile |
| customer_db | customers 120; customer_taste_surveys 12 SUBMITTED |
| order_db | orders 767, trong đó 585 COMPLETED; order_items 1.563 gồm 7 CUSTOM_BUNDLE; order_item_components 28; order_returns 91 gồm 20 COMPLETED |
| inventory_db | inventory_items 281; balances 382; locations 11; batches 314 gồm 1 EXPIRED/1 QUARANTINED |
| payment_db | payments 699; PAID 606, REFUNDED 15, PARTIALLY_REFUNDED 6; trạng thái thanh toán không thay thế order completion |
| recommend_app | products 67/64 ACTIVE; variants 127; ingredients 61; interactions 19.710 = PURCHASE 19.159 + RETURN 551; report_purchase_orders 20; order_return_lines 6; logs Ingredient 131 |

Các trường thực tế quan trọng gồm `bom_items.product_variant_id/ingredient_id/quantity/unit_id`, `variant_taste_profiles.composition_revision/composition_sha256/values_json/status`, `customer_taste_surveys.criteria_json/submitted_at`, `report_purchase_orders.occurred_at/observed_at/evidence_hash/lines`, `order_return_lines.purchase_type/quantity/reason/observed_at`, `inventory_balances.quantity_on_hand/quantity_reserved/quantity_blocked`, `payments.amount_paid/amount_refunded`. Phần lớn owning-service IDs là `binary(16)`; Recommendation dùng UUID dạng char/varchar. Công cụ export chuyển binary UUID thành canonical UUID trước khi đối chiếu.

FK live không được giả định: Catalog có 7 FK-column references (trong đó profile→variant/taxonomy và product.base_unit→unit), Customer có 3, Order có 4, Inventory có 2, Payment có 0, Recommendation có 77 chủ yếu trong miền PoC và inbox. **Không có FK live cho `bom_items` hay quan hệ `order_items.order_id` trong snapshot này**; logical relationship phải đối chiếu riêng. Không tạo cross-database SQL join trong ứng dụng.

Các phát hiện từ [reconciliation](evidence/reconciliation.json):

- Customer IDs trong interaction projection: 984, chỉ 4 khớp customer_db; 980 còn lại chưa xác minh nguồn gốc. Các staging table `lfm_seed_*` tồn tại, nhưng không tự gán toàn bộ lịch sử là dữ liệu thật hoặc tự xóa seed.
- Product IDs khớp 64/67; variant IDs khớp 124/127; ingredient IDs khớp 0/61. Điều này cần phân biệt projection cũ/seed với Catalog hiện tại. Ingredient live đọc Catalog trực tiếp; chênh ID không tự động chứng minh mọi luồng Ingredient dùng mirror sai.
- 20/20 durable receipts khớp Order IDs và có inbox gate APPLIED/key_id hiện hữu. Đây là xác minh metadata theo eligibility source, không phải xác minh lại chữ ký HMAC của raw event. Product valid-order counts sau return là **0, 5, 6, 6**: chỉ 3 khách đang đủ eligibility Level 2. Một inbox return còn PENDING_PURCHASE.
- Có 54 order-item rows tham chiếu variant không có trong snapshot Catalog, 46 payment rows tham chiếu order không có trong snapshot Order, 1 order customer không có owner record và 1 Inventory ingredient reference không có Catalog record. Đây là chênh lệch cần điều tra nguồn và lifecycle, chưa phải kết luận được phép xóa hoặc sửa.
- 192 BOM member sets theo variant có 108 size=1, 57 size=2, 27 size=3; chỉ 91 tập thành viên khác nhau. Có 38 cặp đạt support ≥2 variant nhưng chỉ 6 cặp đạt support ≥2 tập thành viên khác nhau. Đây là thống kê raw DB trước kiểm tra basis/digest/normalization của API.
- Catalog Flyway history hiện vẫn 37 dòng, có DELETE markers rank 31 và 37. Báo cáo IDE trước đó chỉ nhấn mạnh rank 31; audit mới không coi phục hồi Catalog đã hoàn tất. Không sửa history, không chạy validate/repair/migrate và không tái sử dụng approval phục hồi cho tác vụ này.

## 4. Phase 2 — Baseline và hợp đồng metric

[Workbench](WORKBENCH.md) chỉ trình bày Precision@5, Recall@5, NDCG@5, MAP@5, HitRate@5, Coverage. Precision dùng mẫu số cố định 5, Recall dùng số entity relevant duy nhất, NDCG dùng binary gains và IDCG của min(5, số relevant), AP dùng mẫu số min(5, số relevant), MAP là trung bình AP. Không có relevant ground truth thì `INSUFFICIENT_DATA` và metric null; không gán điểm giả.

Năm luồng requested đều có **0 cơ hội đánh giá đã xác minh đủ điều kiện lịch sử** trên shared snapshot: thiếu independent relevance judgements và historical catalog/stock/profile observations ở cutoff thích hợp. Không biến current profile thành feature của một cutoff cũ. Eligibility hiện tại của 3 khách không đồng nghĩa có 3 benchmark cases hợp lệ.

Đã chạy lại evaluator V1 hiện có trên snapshot mới: **586 khách, 64 product, 6.680 TRAIN orders, 1.953 TEST orders, 586 opportunities**; Precision@5 **38,7372%**. Dùng chronological whole-order split, dựng global state từ TRAIN trước cutoff rồi freeze prediction. Đây là diagnostic của endpoint V1 chung, không thay thế Taste/EXPLORE/FAMILIAR/Ingredient. Snapshot vẫn là retrospective catalog, không tái dựng observed-at của interaction và còn nguồn seed chưa xác minh. Do đó không dùng nó chứng minh chất lượng live hay mục tiêu 60% của năm luồng.

Runner cũ `run_controlled_simulation.py` sinh hit mask theo target precision, không gọi thuật toán recommendation để tạo ranking. Không chạy hoặc dùng các kết quả đó làm bằng chứng đạt 60%. `app/training/taste_ranking_evaluation.py` lại có baseline/reranker contract riêng, không hoàn toàn đồng nhất với live baseline và chưa trả đủ MAP trong summary đó; không trộn các bảng thành một cohort.

Với Combination, relevance chính của demo được chốt trước prediction: exact unordered ingredient-ID set, phải có tea base, mọi thành viên được latent customer chấp nhận, không có ingredient bị tránh và mọi cặp thuộc compatibility whitelist của thiết kế recipe. Không dùng average member relevance làm relevance của cả tập. Relevance này là mô phỏng, chưa có panel người thật đánh giá và chưa xét tỷ lệ gram. Protocol phụ dùng exact set từ BOM của những đơn mua tương lai còn giữ lại. Một future bundle duy nhất chỉ tạo tối đa một relevant combination, nên Precision@5 không thể vượt 20% nếu chỉ xét đúng một cơ hội đó.

## 5. Phase 3 — Bộ demo đã tạo

[Dataset manifest](dataset/manifest.json), [features](dataset/features.json), [labels](dataset/labels.json), [protocol](dataset/protocol.json) và [service fixtures](dataset/service_fixtures.json) tách riêng dữ liệu inference, tương lai và mapping service.

- 72 customer mô phỏng, 6 nhóm: xanh nhẹ/hương hoa, ô long, hồng trà đậm/cam gia vị, bạch trà, phổ nhĩ và rooibos/thảo mộc. Có survey thiếu tiêu chí, khai nhầm sở thích, mua thử lệch nhóm, CHANGE_OF_MIND, DAMAGED và aversion cá nhân không tiết lộ cho scorer.
- 60 commercial products/BOM khác tập thành viên, 60 commercial variants và 1 packaging variant CUSTOM-BUNDLE; 26 ingredient dùng lại tên/mã nguồn Catalog làm provenance. Product blend được thiết kế mới và ghi rõ inspiration, không khẳng định BOM của nó là công thức thật của source product.
- 864 TRAIN orders gồm 720 product orders và 144 direct custom-bundle orders; 36 TRAIN returns. Có 432 future orders và 12 future returns. Logical package tổng cộng 1.296 orders và 1.296 payments, amount/refund nhất quán theo order item.
- TRAIN dừng 31/10/2026; validation cutoff 01/11 với 36 customer, test cutoff 15/11 với 36 customer khác. Cả hai chỉ dùng TRAIN tháng 10. Mốc thời gian là mô phỏng, không phải khẳng định đã có các record đó trong hệ thống vào tháng 10/11.
- UUID namespace/code DEMO riêng. Source customer/product/ingredient IDs chỉ là provenance; không tạo bản sao trong shared services. Logical service fixtures có records tương lai nên **không được dùng làm input inference**.
- Stock fixture là active WAREHOUSE, đúng đơn vị g, available quantity dương và batch chưa hết hạn. Không dùng số tồn global để đại diện tự động cho branch khác.

`service_fixtures.json` là thiết kế liên service, **chưa phải SQL import hay signed transport có thể đưa vào runtime**. Các field auditing/IAM, digest/basis hợp lệ và HMAC/ingestion cần được tạo bởi service sở hữu trong môi trường cô lập khi triển khai bước tiếp theo. Không giả tạo chữ ký hoặc gán approval thật cho sensory mô phỏng.

Prediction chạy trong tiến trình chỉ đọc `features.json` và roster rút gọn, dùng lại `preview_taste`, matching/features thực tế, `build_history`, `_products`, `_retain`, `behavioral_profile`, `build_catalog_signals`, `_rank_with_combinations`. Giữ default weights. Adapter in-memory thay transport/repository/stock; không kiểm thử HTTP/HMAC/Kafka/Flyway/UI. Scorer không đọc latent customer cohort, aversion hay future labels. File prediction được freeze bằng SHA-256 trước khi evaluator mở labels.

Test mô phỏng theo rubric sở thích: **4/5 luồng đạt 60%; Ingredient ban đầu 42,7778% chưa đạt**. EXPLORE 60,5556% chỉ nhỉnh hơn mục tiêu trên 36 cơ hội, không phải bằng chứng ổn định ngoài fixture. Theo future purchases, cả năm test results đều dưới 60%; xem bảng riêng trong Workbench. Không gộp hoặc thay thế protocol sau khi thấy điểm. Test cohort này đã được xem và không còn là tập test chưa chạm cho các quyết định cải thiện sau đó.

## 6. Phase 4 — Kế hoạch cải thiện theo thứ tự yêu cầu

| Ưu tiên | Hành động cụ thể | Điều kiện kiểm chứng |
| --- | --- | --- |
| 1. Dữ liệu/đồng bộ | Pin đúng `recommend_app`/server identity/launch env; phân loại owner records, seed và legacy projection; reconcile 980 customer IDs và các orphan logical references; kiểm tra order completion→signed/APPLIED inbox→durable receipt→retained history | Không thay ID theo phỏng đoán; lập mapping/provenance được kiểm tra, đối chiếu tiền/quantity/return, xác minh runtime profile và xử lý Catalog Flyway trong tác vụ được phép riêng |
| 2. Bổ sung demo | Dùng namespace DEMO và bộ fixture đã tạo; thêm cohort tự nhiên với direct ingredient choices đa dạng, survey trước cutoff, completed/retained orders đủ eligibility và BOM support không chỉ từ pack-size duplicates | Không sao chép future outcomes vào TRAIN; freeze seed/spec trước chạy; thêm tập test mới chưa xem thay vì chỉnh V1 để đạt điểm |
| 3. Candidate filtering | Ingredient ban đầu: review policy ưu tiên bằng chứng retained khi có đủ history; giữ pair-supported candidates khi selected mode có cơ sở; fallback prior phải được nhận diện rõ. Taste/L2: kiểm tra profile/basis/stock/preparation và product identity trước scoring | Đánh giá trade-off trên validation, giữ mọi failure/empty response trong audit; không lọc bỏ case chỉ vì relevance không đạt; không đổi ground truth theo candidate vừa đề xuất |
| 4. Chuẩn hóa feature | Kiểm tra gram ratios, role base/adjunct, normalize-by-max và sự cạnh tranh với global prior; kiểm tra log quantity/recency, flat min-max và feature thiếu trong từng nhánh | Dùng trace component và validation mới; xác minh đơn vị trước khi bàn công thức. Không coi nguyên liệu ít gram là không được ưa thích một cách mặc định |
| 5. Công thức hiện tại | Chạy parity giữa offline adapter và đúng nhánh runtime được xác minh; đối chiếu event count/order frequency/net quantity, return penalties và Pair support theo định nghĩa được chốt | Phân biệt baseline, reranker, isolated demo, generic V1; không đưa một mô hình khác vào nhãn của luồng đang bảo vệ |
| 6. Trọng số | Chưa có cơ sở đổi weights production trong V1. Chỉ lập thí nghiệm nhỏ có hypothesis sau khi các mục trên được xử lý | Chọn trên validation riêng, freeze rồi kiểm tra holdout mới; không chọn tham số theo test V1 đã đọc |

Chẩn đoán Ingredient chỉ dùng **validation**: 180 Top-5 slots có 100 irrelevant, trong đó **96 slot là prior-only với B=0**. Ví dụ khách nhóm xanh nhận các base ingredient bạch trà/hồng trà/ô long ở điểm 0,15 dù không có behavioral evidence. Trong BOM 8g base + 2g adjunct, đóng góp của adjunct bị pha loãng khi base xuất hiện lặp lại. Nguồn trace: [ingredient_diagnosis.json](evidence/ingredient_diagnosis.json). Đây là lý do ưu tiên candidate policy và kiểm tra normalization; chưa áp dụng policy mới hoặc đổi khối lượng recipe để nâng điểm test.

Theo luồng: Taste cần judged sensory và survey đúng nhóm/thời điểm; EXPLORE cần đủ unseen candidates và historical availability, không đánh giá chỉ bằng một future line; FAMILIAR cần lịch sử giữ lại đủ đa dạng, đúng repeat intent và return reason; Ingredient cần xử lý prior-only lấn tín hiệu cá nhân; Combination cần relevance cấp tập được duyệt độc lập và BOM support đủ đa dạng. Với sparse future purchases, không mua không đồng nghĩa không thích, nên luôn trình bày riêng cả relevance protocol lẫn giới hạn quan sát.

## 7. Kiểm tra đã chạy và giới hạn còn lại

- **117/117** test liên quan Ingredient, Combination, taste ranking pipeline, cache, strict receipts, signed inbox và Level 2 data contract: PASS.
- Offline benchmark suite: **138 test, 137 PASS, 1 ERROR**. `test_exact_tfidf.ExactScoringTests.test_current_policy_ranking_matches_real_service` dùng fixture `SimpleNamespace` thiếu `serving_catalog`; chưa thay fixture hoặc production source trong tác vụ audit này. Không ghi nhận suite này là PASS.
- **15/15** offline validation probes: deterministic replay, input permutation invariance, chặn future purchase/return/survey/product/BOM/stock, chặn label injection, whole-order separation, customer holdout separation, distinct BOM sets, identity và Order/Payment consistency.
- Migration naming: **165 historical migrations, 0 new migrations, PASS**; migration checker tests **12/12 PASS**. Không tạo migration, không thay lịch sử migration.
- `graphify update .` đã hoàn tất sau bổ sung code audit/benchmark. AST updater báo thiếu parser SQL cho 25 file; schema live trong báo cáo được truy vấn trực tiếp từ information_schema nên không phụ thuộc parser này. Không sửa các file `.pyc` đã dirty trước khi bắt đầu.
- Đối chiếu cuối: 156 ô metric trong Workbench khớp JSON, byte hash input khớp manifest, 218 source file Recommendation/benchmark ban đầu giữ nguyên hash. Prediction replay giữ nguyên SHA-256 sau khi bổ sung guard env/stock/source fingerprint cho adapter.

**Acceptance còn thiếu:** một cohort đánh giá thực đủ bằng chứng; precision target cho Ingredient ban đầu và future-purchase protocol; runtime overrides/model branch được xác minh; fixtures được nạp bằng flow sở hữu dữ liệu trong môi trường riêng; API/stock/HMAC/receipt lifecycle và POS browser demo. Chưa được phép kết luận `DEMO_READY` hoặc `ALL_RECOMMENDATIONS_PRECISION_60_PASS`.

## 8. Tái chạy

Từ `E:/Huong-Van-Tra-/services/Recommendation-Service`, dùng Python/venv đã có trong workspace. Audit DB cần network tới sáu database và các env file hiện hữu; scripts không in secrets.

```powershell
python -B demo_readiness_v1/audit_databases.py
python -B demo_readiness_v1/collect_inputs.py
python -B demo_readiness_v1/collect_inputs.py --signed-only
.venv/Scripts/python.exe -B demo_readiness_v1/source_audit.py
.venv/Scripts/python.exe -B demo_readiness_v1/run_baseline.py
.venv/Scripts/python.exe -B demo_readiness_v1/analyze_live.py
python -B demo_readiness_v1/design_dataset.py
.venv/Scripts/python.exe -B demo_readiness_v1/predict_demo.py
.venv/Scripts/python.exe -B demo_readiness_v1/evaluate_demo.py
python -B demo_readiness_v1/materialize_design.py
.venv/Scripts/python.exe -B demo_readiness_v1/validate_demo.py
.venv/Scripts/python.exe -B demo_readiness_v1/diagnose_ingredient.py
```

Các lệnh kiểm tra đã dùng:

```powershell
.venv/Scripts/python.exe -B -m unittest tests.test_ingredient_combination tests.test_ingredient_recommendation tests.test_taste_ranking_pipeline tests.test_recommendation_cache tests.test_strict_receipts tests.test_signed_order_inbox tests.test_level2_data_contract
.venv/Scripts/python.exe -B -m unittest discover -s offline_benchmark/tests -p 'test_*.py'
```

Từ repository root:

```powershell
python -B scripts/migrations/check_migration_naming.py
python -B -m unittest discover -s scripts/migrations -p 'test_*.py'
graphify update .
```

Để giữ nguyên run V1 đã báo cáo, sao chép toàn bộ thư mục run sang một thư mục mới trước khi thay dataset/source và tái chạy; giữ manifest, prediction freeze, protocol và raw input local để tái hiện. Các `.local.json` chứa snapshot/identifier được gitignore; mất chúng thì không thể tái hiện baseline live một cách chính xác chỉ từ tổng số.

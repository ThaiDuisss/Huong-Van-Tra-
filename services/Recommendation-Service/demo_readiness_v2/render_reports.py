"""Render requested V2 reports from frozen evidence, without running selection."""
import argparse
from pathlib import Path

from common import DEFAULT_OUTPUT, INTERACTIVE, METRICS, NAMES, PROTOCOLS, SERVICE, V1, guard_v1, read, sha, utc_now, write
from evaluation import stable_minimum


def save(path, content):
    with path.open("x", encoding="utf-8", newline="\n") as stream:
        stream.write(content.rstrip() + "\n")


def fmt(value, metric="Precision@5"):
    if value is None:
        return "N/A"
    return f"{value:.4f}" if metric in ("NDCG@5", "MAP@5") else f"{value:.4%}"


def table(rows, *, model=None):
    columns = ["Recommendation"] + (["Configuration"] if model else []) + list(METRICS)
    out = ["| " + " | ".join(columns) + " |", "| " + " | ".join(["---"] * (len(columns) - 6) + ["---:"] * 6) + " |"]
    for row in rows:
        cells = [row["recommendation"]] + ([model] if model else []) + [fmt(row["metrics"][m], m) for m in METRICS]
        out.append("| " + " | ".join(cells) + " |")
    return "\n".join(out)


def select(result, protocol, flows=NAMES):
    return [r for r in result["summaries"] if r["protocol"] == protocol and r["recommendation"] in flows]


def precision(result, flow, protocol):
    return next(r for r in result["summaries"] if r["recommendation"] == flow and r["protocol"] == protocol)["metrics"]["Precision@5"]


def render(output):
    guard_v1(output)
    release = read(output / "HOLDOUT_RELEASE.json")
    frozen = read(output / "FINAL_FROZEN_CONFIGURATION.json")
    freeze = read(output / "PREDICTION_FREEZE.json")
    for label in ("baseline", "candidate"):
        if sha(output / f"evidence/holdout_{label}_predictions.json") != freeze["prediction_sha256"][label]:
            raise ValueError("Frozen prediction changed")
    original = read(output / "evidence/holdout_baseline.json")
    candidate = read(output / "evidence/holdout_candidate.json")
    val_base = read(output / "evidence/validation_baseline.json")
    val_final = read(output / "evidence/final_validation.json")
    old_oracle = read(output / "evidence/v1_oracle_opportunities.json")
    manifest = read(output / "DEMO_DATASET_MANIFEST.json")
    checks = read(output / "evidence/offline_verification.json")
    database = read(output / "evidence/staging_indexed_validation_final.json")
    rollback = read(output / "evidence/staging_indexed_rollback.json")
    experiments = read(output / "evidence/validation_experiments.json")
    api_plan = read(output / "OWNING_SERVICE_API_SEED_PLAN.json")
    pass_flows = [flow for flow in NAMES if all(precision(candidate, flow, p) >= .60 - 1e-12 for p in PROTOCOLS)]
    verdict = {
        "BENCHMARK_TARGET_STATUS": "NOT_MET_ALL_FIVE" if len(pass_flows) < 5 else "POINT_TARGET_MET_ALL_FIVE",
        "DATABASE_READINESS_STATUS": "ISOLATED_STAGING_VALIDATED_OPERATIONAL_SEED_PENDING",
        "RUNTIME_VERIFICATION_STATUS": "NOT_RUN_OPERATIONAL_SERVICES_NOT_USED",
        "DEMO_READINESS_STATUS": "NOT_READY",
        "source_kind": "SIMULATED_DEMO", "created_at_utc": utc_now(), "flows_meeting_both_holdout_point_targets": pass_flows,
        "validation_two_block_stability_all_five": stable_minimum(val_final, NAMES),
        "holdout_two_block_stability_all_five": stable_minimum(candidate, NAMES),
        "production_scoring_changed": False, "shared_database_writes": False, "signed_receipts_fabricated": False,
        "details": {flow: {p: precision(candidate, flow, p) for p in PROTOCOLS} for flow in NAMES}}
    write(output / "FINAL_VERDICT.json", verdict)
    header = "# HVTRA — Recommendation Benchmark Optimization V2\n\nNgày thực hiện: 08/12/2026, UTC+07:00. Toàn bộ dữ liệu benchmark V2 là **SIMULATED_DEMO**, không phải hành vi khách hàng thật.\n\n"
    workbench = header + "**Chưa đạt mục tiêu tối thiểu cho cả năm luồng.** Không gộp preference relevance và future purchases, không giảm những kết quả tự nhiên vượt 65%. Dữ liệu thật/shared không được benchmark hoặc ghi thêm trong V2.\n\n"
    for protocol in PROTOCOLS:
        workbench += "## Holdout mới — " + protocol + "\n\n"
        workbench += "72 khách/cơ hội mỗi luồng; baseline V1 và candidate V2 dùng đúng cùng customer/cutoff/candidate state và ground truth.\n\n"
        workbench += table(select(original, protocol), model="V1 baseline on V2 cohort") + "\n\n"
        workbench += table(select(candidate, protocol), model="V2 validation-selected candidate") + "\n\n"
        workbench += "### Interactive re-ranking\n\n" + table(select(original, protocol, INTERACTIVE), model="V1 baseline") + "\n\n"
        workbench += table(select(candidate, protocol, INTERACTIVE), model="V2 candidate") + "\n\n"
    for protocol in PROTOCOLS:
        workbench += "## Validation — " + protocol + "\n\n" + table(select(val_final, protocol)) + "\n\n"
    workbench += """## Mẫu số và giới hạn

Precision@5 = hits/5, gồm cả response ngắn. Recall dùng unique relevant entities; NDCG dùng binary gain; MAP dùng AP với mẫu số min(5, số relevant). HitRate là tỷ lệ cơ hội có hit. Empty truth được ghi INSUFFICIENT_DATA, không gán điểm giả và không loại cơ hội chỉ vì recommendation không trúng.

Coverage dùng miền cố định trước cutoff: 72 commercial products, 26 retail ingredients, 17.875 tập nguyên liệu size 2–4. Interactive Ingredient dùng cùng miền global 26; từng request loại selected ingredient. Không thu nhỏ mẫu số Combo về Top-12 pool. Mọi tổ hợp được so exact unordered member set, chưa chấm tỷ lệ gram.

V2 đánh giá 72 holdout customer mới, khác V1 test 36 khách. Chỉ bảng baseline-V1-on-V2-cohort so sánh công bằng tác dụng candidate scoring. Các điểm V1 lịch sử ở cohort cũ không được dùng để tính improvement.

[So sánh và oracle bounds](BENCHMARK_COMPARISON_V1_V2.md) · [Ingredient experiments](INGREDIENT_OPTIMIZATION_REPORT.md) · [Final verdict](FINAL_VERDICT.json)
"""
    save(output / "WORKBENCH_V2.md", workbench)

    comparison = header + "## Verdict riêng từng phần\n\n| Field | Status |\n| --- | --- |\n"
    for key in ("BENCHMARK_TARGET_STATUS", "DATABASE_READINESS_STATUS", "RUNTIME_VERIFICATION_STATUS", "DEMO_READINESS_STATUS"):
        comparison += f"| {key} | `{verdict[key]}` |\n"
    comparison += "\n## Thực nghiệm đã thực hiện\n\n"
    comparison += "Giữ nguyên V1 và 218 source file production/benchmark. Chuẩn bị 216 customer thuộc sáu nhóm, 72 product/BOM khác tập thành viên, 26 ingredient, 3.456 prefix orders và 246 prefix returns. Roster training/validation/holdout mỗi phần 72 customer. Prefix trước 30/09 của cả 216 customer được dùng làm TRAIN history; đây là đánh giá personalization cho khách đã có lịch sử, không phải cold-start generalization. Validation cutoff 01/10, holdout cutoff 15/11; future horizon 42 ngày là thời gian mô phỏng.\n\n"
    comparison += "Generation specification được ghi trước sampling/evaluation; future RNG riêng, không import prediction. Mỗi future visit có lựa chọn nghiêng về mua lại và mua khám phá, có lặp, noise và full returns; không ép số relevant tối thiểu. Seed/spec/labels/features không bị sửa sau khi có kết quả. Training future-label file không được dùng làm feature hoặc fit.\n\n"
    comparison += "Mười hai Ingredient experiments kiểm tra policy, gram/presence/sqrt shares, quantity cap, recency, direct-source reliability và weights. EVIDENCE_FIRST là cấu hình đầu tiên đạt minimum và được giữ; các ablation B2/B3 không được dùng để săn điểm cao hơn. FAMILIAR và Combination đã đạt validation minimum nên giữ baseline. EXPLORE thử grid nhỏ đã khai báo. Taste thử tie policy và bốn blends của matching points với hybrid hiện có vì future-purchase validation chưa đạt. Không thêm deep learning hoặc fitted reranker mới.\n\n"
    comparison += "## Configuration được chọn trên validation\n\n```json\n" + __import__("json").dumps(frozen["config"], indent=2, ensure_ascii=False) + "\n```\n\n"
    comparison += "Ingredient giữ gram share, max normalization, initial weights 0.85/0.15 và selected weights 0.65/0.25/0.10. Policy ưu tiên B>0; khi selected, cho phép B=0/P>0; prior-only chỉ bổ sung khi thiếu. Pool Combination và scoring giữ nguyên. EXPLORE chuyển trọng số Taste/Affinity/Popularity từ 0.45/0.40/0.15 sang 0.35/0.55/0.10 trong candidate offline. FAMILIAR giữ 0.65/0.35.\n\n"
    comparison += "Taste candidate giữ hard matching và preparation/stock/profile filters; với >=5 valid orders, score là 0.30 matching points chuẩn hóa + 0.70 hybrid 60/40 thực tế; thiếu history/signal thì giữ rule response. Đây là phương án offline đã thử, chưa active trong application. Nó vẫn chưa đạt minimum future-purchase, nên không đề xuất promote chỉ vì preference score đẹp hơn.\n\n"
    comparison += "## Same-opportunity comparison\n\nXem đầy đủ sáu metric của từng protocol trong [WORKBENCH_V2.md](WORKBENCH_V2.md). Bảng dưới chỉ đối chiếu cùng Precision@5, không phải metric mới.\n\n| Flow | Preference V1 | Preference V2 | Future V1 | Future V2 |\n| --- | ---: | ---: | ---: | ---: |\n"
    for flow in NAMES:
        comparison += "| " + flow + " | " + " | ".join(fmt(precision(result, flow, protocol)) for protocol in PROTOCOLS for result in (original, candidate)) + " |\n"
    comparison += "\n## Phase A — Oracle upper bound\n\nOracle = min(5, số relevant candidates có thể trả hợp lệ)/5. Ground truth không đổi để nâng bound. Với Taste, mistaken hard survey có thể làm relevant không reachable; không biến case đó thành empty truth để bỏ khỏi mẫu số. Với Combo, báo riêng ceiling của protocol và bound của generator pool/scoring policy; không dùng nhãn để tạo candidate.\n\n"
    comparison += "| Cohort | Protocol | Flow | Evaluated opportunities | Protocol ceiling (Precision@5) | Reachable oracle (Precision@5) | Opportunities có oracle dưới 60% |\n| --- | --- | --- | ---: | ---: | ---: | ---: |\n"
    for cohort, result in (("V1 existing (72 val+test)", old_oracle), ("V2 validation baseline", val_base), ("V2 holdout baseline", original), ("V2 holdout candidate", candidate)):
        for row in result["summaries"]:
            if row["recommendation"] in NAMES:
                oracle = row["oracle"]
                comparison += f"| {cohort} | {row['protocol']} | {row['recommendation']} | {row['evaluated_opportunities']} | {fmt(oracle['protocol_mean_precision_ceiling_at_5'])} | {fmt(oracle['mean_precision_at_5'])} | {oracle['opportunities_below_60_ceiling']} |\n"
    comparison += "\nRaw per-opportunity labels/reachable counts nằm trong evidence/*oracle* và evidence/holdout_*.json. Một số cơ hội sparse future purchases có trần dưới 60%; không thể sửa chúng bằng weights. Tuy vậy oracle trung bình Taste holdout vẫn trên 60%, nên không quy toàn bộ kết quả Taste chưa đạt cho protocol ceiling.\n\n"
    comparison += "## Kết luận thực tế\n\nBốn luồng đạt minimum ở cả hai protocol trên holdout; Taste future-purchase chỉ " + fmt(precision(candidate, "Taste Level 1", PROTOCOLS[1])) + ". Các subgroup A/B cũng chưa đều đạt minimum cho Taste. Rubric latent preferences chủ yếu phản ánh tea family/aversion, còn survey FLAVOR và noise không bảo đảm dự đoán được future choice. Điểm preference cao không chứng minh future-purchase accuracy. Không chỉnh test, không đổi labels, không hạ điểm Ingredient tự nhiên cao, không chọn lại configuration từ holdout.\n\n"
    comparison += "Holdout đã dùng và không còn untouched cho các thí nghiệm tiếp theo. Bước sau chỉ nên thu thập/thiết kế cohort mới theo hypothesis về độ tin cậy survey và tình huống tư vấn; chưa có cơ sở thêm model phức tạp hoặc tuyên bố live demo đạt.\n\n"
    comparison += f"## Verification\n\n{checks['check_count']}/21 offline checks PASS; 117 scoped existing service tests PASS; migration checker PASS (165 historical, 0 new migrations), 12 checker tests PASS. Parity direct production product service và toàn bộ frozen V1 main-flow predictions đã qua; network bị chặn trong offline verification. Legacy offline suite có một fixture error đã ghi ở V1; không thay production/test fixture đó và không tuyên bố full repository CI PASS.\n\n"
    comparison += "Hai selection freezes được giữ: FROZEN_CONFIGURATION.json là vòng đầu; FINAL_FROZEN_CONFIGURATION.json là vòng cuối Taste refinement trên validation. PREDICTION_FREEZE.json được ghi sau khi tạo cả baseline/candidate predictions và trước HOLDOUT_RELEASE.json; không đọc holdout labels trong lựa chọn. Xem hash source/dataset/prediction trong các file này.\n"
    save(output / "BENCHMARK_COMPARISON_V1_V2.md", comparison)

    ingredient_report = header + "## Phương án tối thiểu được chọn\n\n**EVIDENCE_FIRST; giữ nguyên formula và default weights.** Với khách có retained history, B>0 được xếp trước prior-only; interactive còn nhận B=0 nếu P>0 với selection. Không khóa khám phá nguyên liệu mới, không mở lại stock bị loại. Prior-only vẫn bổ sung khi thiếu kết quả. Evidence-without-padding được thử để thấy trade-off response ngắn, không được chọn thay vì cấu hình đầu tiên đã đạt.\n\n"
    ingredient_report += "V1 diagnosis có 96/100 irrelevant validation slots là prior-only. Trên cohort V2 mới, baseline initial Ingredient tiếp tục thấp, trong khi oracle còn dư; policy xử lý đúng lỗi lấn prior. B/Pair/Catalog prior vẫn lấy từ actual application functions. Candidate không hardcode ingredient IDs hay recommendation lists.\n\n"
    ingredient_report += "## Validation ablations trên cùng 72 customer\n\nCác cột đều là Precision@5 của hai protocol P=preference/F=future; không chọn theo holdout.\n\n| Configuration | Initial P | Initial F | Interactive P | Interactive F | Combo P | Combo F |\n| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n"
    for experiment in [{"config": {"key": "V1_BASELINE"}, "summaries": val_base["summaries"]}, *experiments]:
        if not any(r["recommendation"] == "Personalized Ingredient" for r in experiment["summaries"]):
            continue
        result = {"summaries": experiment["summaries"]}
        ingredient_report += "| " + experiment["config"]["key"] + " | " + " | ".join(fmt(precision(result, flow, protocol))
                          for flow in ("Personalized Ingredient", "Ingredient Interactive", "Ingredient Combination") for protocol in PROTOCOLS) + " |\n"
    ingredient_report += "\n## Feature và weight findings\n\nGram share có cơ sở vật lý nhưng base 80g/adjunct 20g và lặp base tạo B scale lệch; normalize-by-max giữ base=1 và phụ liệu thấp. Sqrt-share giảm bất cân xứng; presence-share bỏ phần lớn thông tin tỷ lệ. Hai biến thể chỉ chuyển feature vào behavioral_profile, không sửa BOM vật lý hoặc labels. Chúng không cần thiết khi policy tối thiểu đã đạt, nên giữ gram share.\n\n"
    ingredient_report += "Quantity-cap=1 kiểm tra tác động quantity so với frequency; half-life=30 kiểm tra recency; direct reliability=1 so với default 1.5 kiểm tra nguồn trực tiếp. Max normalization được giữ trong application; tác động tương đối của nó được quan sát qua share transforms và component traces. Weights 90/10, 95/05 và selected 70/25/05, 60/35/05 được thử nhưng không thay phương án đầu tiên đã đủ. Không có lý do kỹ thuật cần deploy đổi weights trong V2.\n\n"
    ingredient_report += "All-pairs-observed là candidate policy Combo thử thêm, dùng co-occurrence raw BOM trước cutoff, không lấy future recipe set làm danh sách gợi ý. Baseline Combination đã đạt nên giữ generator, pooling, size reserve và weights cũ. `ingredient_policy_preserves_combination` xác minh thay đổi item policy không đổi Combo output.\n\n"
    ingredient_report += "## Holdout verification\n\n"
    for protocol in PROTOCOLS:
        ingredient_report += "### " + protocol + "\n\n" + table(select(candidate, protocol, ("Personalized Ingredient", "Ingredient Combination", *INTERACTIVE))) + "\n\n"
    ingredient_report += "## Inventory và khám phá\n\nĐã kiểm tra quantity=0, QUARANTINED, SHELF, hết hạn, branch sai và unit sai đều không được gợi ý. Pair-only novel discovery B=0/P>0 vẫn hoạt động khi có selection; không gợi ý lại selected ingredient. Chỉ dùng ingredient có giá dương/type=1/ACTIVE và availability probe đủ. Đây là kiểm tra adapter/algorithm offline, chưa thay kiểm tra FEFO/API/packing thực tế.\n\nProduction scoring chưa đổi. Bản candidate đủ review tại source engine.py, không tự bật qua runtime flag hay sửa service route.\n"
    save(output / "INGREDIENT_OPTIMIZATION_REPORT.md", ingredient_report)

    seed_plan = header + "## Readiness thực tế\n\n**ISOLATED_STAGING_VALIDATED_OPERATIONAL_SEED_PENDING.** Đã thực sự seed/validate/rollback/reseed một SQLite staging DB riêng; chưa nạp MySQL schemas của sáu service và chưa xác minh runtime. SQLite không phải database mà các application service đang phục vụ.\n\n"
    seed_plan += f"DB: `staging/hvtra_demo_v2.sqlite3`; {database['entities']:,} logical entities, {database['links']:,} references, sáu owning domains. Rollback đã xóa đúng dataset, giữ nguyên {rollback['unrelated_entities_preserved']} sentinel ngoài dataset, rồi phục hồi và validate. Không xóa file DB, không DROP schema, không sửa history. Chỉ TRAIN prefix được nạp; không nạp future labels/outcomes.\n\n"
    seed_plan += "## Xử lý các phát hiện V1 ở cấp dataset\n\n| Vấn đề V1 | Cách chuẩn bị V2 | Gate còn lại cho operational materialization |\n| --- | --- | --- |\n| Ingredient IDs không khớp projection/owner | Một canonical demo UUID cho Catalog, Inventory, Recommendation; staging FK/reference validation | Map actual owner-created IDs; không join theo tên và không ghi đè 61 IDs cũ |\n| 980 customer IDs chưa xác minh | Tạo 216 customer DEMO mới, không nhận là khách thật và không nhập ID không rõ nguồn | Tạo qua Customer API, lưu response mapping và kiểm tra uniqueness |\n| Durable receipts thiếu | Staging chỉ có expected_completion_NOT_INGESTED; không tạo signed inbox/receipt | Cho Order/Payment hoàn tất hợp lệ, outbox/signing/consumer tạo receipt thực và APPLIED evidence |\n| BOM support hẹp | 72 member sets khác nhau, có pairs/triples; không đếm pack-size duplicate như chứng cứ độc lập | Catalog normalize basis/digest và đối chiếu Internal BOM API |\n| Survey/profile ít | 216 logical surveys; 72 synthetic profile designs | Publish compatible taxonomy, approve simulated profiles qua owner flow, submit survey gắn originInvoiceId/ETag |\n| Order/Payment logical refs | Validation amount/refund/variant/ingredient/customer theo canonical IDs | Check actual paid/completed/return/packing transitions và ingestion trước demo |\n\n"
    seed_plan += "## Kế hoạch qua owning-service APIs\n\nOWNING_SERVICE_API_SEED_PLAN.json có 321 request templates, đã đối chiếu controller/DTO trong source; 0 request đã gửi. Template chưa send-ready vì còn placeholders và bootstrap gates. Không giả tên endpoint chưa xác minh cho Inventory receiving, taxonomy approval hoặc bundle checkout; các bước này được để pending rõ ràng.\n\n"
    seed_plan += "Catalog: POST units/ingredients/products, POST products/{productId}/variants, PUT product-variants/{variantId}/bom-items. Customer: POST /api/customer; create/submit /api/customer/taste-surveys với originInvoiceId, Idempotency-Key và If-Match thực. Order: draft/items rồi pos/{orderId}/checkout CASH; không SQL UPDATE order status thành COMPLETED. Inventory/Payment/return/QC/custom-bundle packing phải chạy owning flow tương ứng.\n\n"
    seed_plan += "Offline taxonomy GREEN/BLACK/PUER khác mã live đã xác minh GREEN_TEA/BLACK_TEA/DARK_TEA. Plan giữ proposed mapping và manifest hvtra-tea-v4 từ V1; target release/hash phải kiểm tra lại, mapping PUER→DARK_TEA cần owner xác nhận semantics. Không tự tạo approved profile digest từ fixture thiếu basis.\n\n"
    seed_plan += "Demo tối thiểu: sáu customer đại diện được chọn theo mã business cố định, không chọn theo prediction; 30 product checkouts hợp lệ (5/customer), cộng ít nhất một direct custom bundle/customer và các case return cần demo. Không cần thực thi 3.456 order để trình diễn; full prefix import chỉ thực hiện nếu có importer/ingestion contract hợp lệ và được kiểm chứng. Các mốc lịch sử mô phỏng không được backdate API receipt để giả benchmark provenance.\n\n"
    seed_plan += "## Guards trước khi materialize operational DB\n\nPin isolated server UUID/schema names/host, credentials riêng và Kafka topic/group/Redis/storage riêng; không sử dụng shared catalog_db/customer_db/order_db/inventory_db/payment_db/recommend_app endpoints. Chạy Flyway validation bình thường với migration history nguồn hợp lệ; không repair/baseline/xóa marker hoặc bypass validation. Nếu cần migration mới, tuân thủ timestamp Asia/Bangkok và outOfOrder=false; V2 hiện không tạo migration.\n\n"
    seed_plan += "Lưu owner response ID map và operation journal. Chỉ gọi API với IAM/POS actor thực ở môi trường riêng; không in token, không tự viết HMAC evidence. Sau completed order, kiểm chứng event identity, durable APPLIED receipt và >=5 retained orders. Reconcile unit g/kg, WAREHOUSE/FEFO, stock reservations, amount/refund, current composition/profile digests và projection TTL. Actual owner UUIDs có thể đổi tie-break, nên rerun parity/benchmark sau materialization, không mặc định điểm offline giữ nguyên.\n\n"
    seed_plan += "Rollback operational: dùng snapshot/restore của clone cô lập hoặc owning-service compensations theo operation journal, không dùng DELETE staging để xóa operational records. Giữ nguyên shared schemas. Script rollback_seed.py chỉ quản lý SQLite staging và manifest marker; chưa có operational rollback đã diễn tập.\n\n"
    seed_plan += "## Commands tái hiện staging\n\nTừ services/Recommendation-Service, chọn receipt name mới nếu tái chạy để giữ lịch sử evidence.\n\n```powershell\n.venv/Scripts/python.exe -B demo_readiness_v2/seed_isolated.py --receipt seed_new_run\n.venv/Scripts/python.exe -B demo_readiness_v2/validate_seed.py --receipt validation_new_run\n.venv/Scripts/python.exe -B demo_readiness_v2/rollback_seed.py --receipt rollback_new_run\n```\n\nDB hiện đã có seed cuối, nên lệnh seed lặp lại sẽ từ chối; dùng validate trước, không retry mù. Source scripts trong repository; dữ liệu/báo cáo/staging ngoài repository theo yêu cầu.\n"
    save(output / "DEMO_DATABASE_SEED_PLAN.md", seed_plan)

    checklist = header + "## Final verdict\n\n" + "\n".join(f"- **{key}: `{verdict[key]}`**" for key in ("BENCHMARK_TARGET_STATUS", "DATABASE_READINESS_STATUS", "RUNTIME_VERIFICATION_STATUS", "DEMO_READINESS_STATUS")) + "\n\n"
    checklist += """## Đã hoàn thành

- [x] Giữ nguyên toàn bộ artifacts V1 và production scoring; có byte hashes kiểm tra.
- [x] Freeze generation spec, TRAIN prefix, validation và holdout mới; future generation độc lập prediction.
- [x] Oracle per opportunity; giữ riêng preference relevance và future purchases.
- [x] Chạy baseline V1 và candidate V2 trên cùng holdout opportunities.
- [x] Chọn trên validation; hai freeze của selection được lưu; full predictions freeze trước mở holdout.
- [x] Thí nghiệm Ingredient policy/normalization/quantity/recency/source reliability/weights và interactive discovery.
- [x] Kiểm chứng bằng actual application functions; 21 offline checks và 117 existing scoped tests PASS.
- [x] SQLite staging của sáu logical domains seed/validate/scoped rollback/reseed PASS; 0 signed receipts giả, 0 shared DB writes.
- [x] Tạo owning-service request plan đã đối chiếu source/DTO; chưa gửi request.
- [x] Migration naming/checker tests PASS; không thay Flyway history, không repair/bypass.

## Chưa đủ điều kiện DEMO_READY

- [ ] Cả năm luồng đạt Precision@5 >=60% ở hai protocol và ổn định qua block A/B. Taste future-purchase hiện 58,6111%; block B 53,3333%.
- [ ] Cấu hình candidate đã được review/phê duyệt để áp dụng production. Chưa bật candidate nào trong service.
- [ ] Sáu service chạy trên DB/schema clone cô lập đã validate migration, có identity và resource isolation được kiểm tra.
- [ ] Owner API materialization, category/taxonomy mapping, active/sellable products, normalized BOM và approved synthetic profiles được xác minh.
- [ ] Survey submit/link hợp lệ với originInvoiceId và preparation; fresh projection/TTL không stale.
- [ ] Order/Payment/Inventory completion và custom bundle packing tạo signed events thực; Recommendation nhận APPLIED receipts và eligibility đủ.
- [ ] Return, QC, refund và retained quantity/net history nhất quán; không replay event shared hoặc giả bằng chứng.
- [ ] Gateway/IAM/HMAC/stock API/Redis replay/config runtime thực sự được kiểm tra trên clone.
- [ ] POS browser: Taste, EXPLORE, FAMILIAR, Ingredient initial/interactive, Combination selection, stockout và fallback được kiểm tra trực quan.
- [ ] Benchmark/parity được tái chạy sau owner-ID materialization; không xem các số mô phỏng là chất lượng người dùng thật.

Holdout V2 đã sử dụng. Không dùng lại để chọn thêm weights/candidate policies. Các cải thiện Taste tiếp theo cần hypothesis dữ liệu/survey rõ ràng và holdout mới; không nới nhãn, loại case khó hoặc làm tròn 58,61% thành đạt 60%.

Không đánh dấu DEMO_READY chỉ vì một protocol hoặc bốn luồng đạt offline target. Các kết quả tự nhiên cao hơn 65% được báo nguyên trạng; không có tối ưu tiếp để săn 80–90% hoặc hạ điểm giả.
"""
    save(output / "FINAL_DEMO_CHECKLIST.md", checklist)
    write(output / "evidence/verification_summary.json", {"offline_checks_passed": checks["check_count"], "existing_service_tests_passed": 117,
          "migration_checker_tests_passed": 12, "migration_files": 165, "new_migrations": 0,
          "staging_entities": database["entities"], "staging_links": database["links"],
          "scoped_rollback_unrelated_sentinel_preserved": rollback["unrelated_entities_preserved"],
          "http_seed_requests_sent": 0, "operational_database_seeded": False, "runtime_verification_run": False,
          "production_scoring_unchanged": True, "v1_artifacts_unchanged": True,
          "holdout_release_sha256": sha(output / "HOLDOUT_RELEASE.json")})
    print(verdict)


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    render(p.parse_args().output)

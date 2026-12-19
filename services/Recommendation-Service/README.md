# Recommendation-Service

FastAPI recommendation serving and standalone Kafka ingestion worker for Hương Vân Trà.
The service serves four active recommendation flows (plus guest Popularity, manifest-gated
BOM recommendations, and AI Reports):

| Flow | Service route (Gateway prefix `/api/recommendation`) | Eligibility / threshold | Live stock & taste signals |
|---|---|---|---|
| **Taste Level 1** | `POST /taste/preview` | 0 orders (survey criteria only) | Live Inventory stock + `taste_catalog_projection` |
| **Product V1** (`DISCOVERY` / `REPEAT` / legacy) | `GET /recommendations/{customer_id}` | `MIN_HYBRID_PURCHASE_ORDERS = 2` (`0–1` → Popularity, `≥2` → V1 Hybrid 60/40) | No live stock filter; no taste profile |
| **Guest Popularity** | `GET /recommendations/guest` | No customer history (`customerId=null`) | Global Popularity (`limit` capped at 5) |
| **Level 2 Product** (`EXPLORE` / `FAMILIAR`) | `GET /recommendations/{customer_id}/explore`, `/familiar` (gate: `/eligibility`) | `MIN_VALID_ORDERS = 5` retained valid orders | Live Catalog + Inventory stock + Taste features / optional reranker |
| **Level 2 Ingredient Combination** | `GET /recommendations/{customer_id}/ingredients` | `MIN_VALID_ORDERS = 5` retained valid orders (`PRODUCT` or `CUSTOM_BUNDLE`) | Live Catalog BOMs + Inventory ingredient stock; combos of 2–5 ingredients (max 5 combos) |
| **Level 2 BOM** (manifest-gated) | `GET /recommendations/{customer_id}/boms` | `MIN_VALID_ORDERS = 5` + explicit candidate manifest | Live Catalog BOMs + Inventory availability + Taste |

Source implementation does not imply runtime configuration or E2E verification.
Missing identity mapping or security configuration fails closed.

## Thresholds: Product V1 (2 orders) vs. Level 2 (5 valid orders)

Do not conflate Product V1 routing with Level 2 unlock eligibility; they read different
evidence tables and apply different thresholds:

1. **Product V1 (`MIN_HYBRID_PURCHASE_ORDERS = 2` in `app/service/recommendation_service.py`):**
   - Counts `COUNT(DISTINCT order_id)` over `interaction_events` (`PURCHASE` rows with non-NULL,
     non-blank `order_id`) via `V1RecommendationRepository.customer_history`.
   - `RETURN` events and missing-order `PURCHASE` rows do **not** change `distinct_order_count`
     (missing-order `PURCHASE` rows still retain product preference and exclusion semantics).
   - `0–1` orders → global `POPULARITY`; `≥2` orders → V1 TF-IDF Hybrid60 (`60%` Content + `40%`
     Item-Item CF, component min-max normalization after candidate exclusion, descending score /
     ascending `product_id` tie-breaking).
   - This 2-order cutover replaced the earlier 5-order V1 rule (`0–4` Popularity, `≥5` Hybrid)
     as an explicitly approved interim business rule, not a statistically proven optimal threshold.
2. **Level 2 (`MIN_VALID_ORDERS = 5` in `app/recommendation/taste_ranking_features.py`):**
   - Enforced across `/explore`, `/familiar`, `/ingredients`, `/boms`, and checked by POS via
     `GET /recommendations/{customer_id}/eligibility`.
   - For `/explore`, `/familiar`, `/boms`, and `/eligibility`, `ExploreHistoryRepository` computes
     `valid_order_count` from completed purchase orders (`report_purchase_orders`) after subtracting
     returns (`OrderReturnLine`), counting only orders with positive retained commercial quantity.
   - For `/ingredients`, `IngredientRecommendationService` counts distinct orders with positive
     retained quantity (`retained_lines(..., include_bundles=True)`) across `PRODUCT` lines and
     `CUSTOM_BUNDLE` lines with valid components.
   - Customers below 5 valid orders receive `status = "INSUFFICIENT_VALID_ORDERS"` from Level 2
     endpoints (they do **not** fall back to Popularity inside Level 2 endpoints).
3. **Taste Level 1 (`POST /taste/preview`):**
   - Requires 0 purchase orders; ranks sellable, in-stock variants directly from submitted taste
     criteria and `taste_catalog_projection`.

## Relationship between `DISCOVERY`/`REPEAT` and `EXPLORE`/`FAMILIAR`

- **In the backend**, `DISCOVERY`/`REPEAT` and `EXPLORE`/`FAMILIAR` are **separate routes and
  separate ranking pipelines**:
  - `DISCOVERY` / `REPEAT` are query modes on Product V1
    (`GET /recommendations/{customer_id}?mode=DISCOVERY|REPEAT&limit=5`), backed by V1 TF-IDF +
    Item-CF (or Popularity), using the 2-order threshold, without return-adjusted membership,
    live Inventory filtering, or taste features.
  - `EXPLORE` / `FAMILIAR` are dedicated Level 2 endpoints
    (`GET /recommendations/{customer_id}/explore` and `/familiar`), using the 5-valid-order
    threshold, return-aware history, live Catalog/Inventory availability filtering, and taste
    signals.
- **In POS (`web-app`)**, the staff UI exposes two tabs (`DISCOVERY` = chưa mua / khám phá,
  `REPEAT` = đã mua / mua lại) and automatically upgrades member requests via
  `GET /recommendations/{customer_id}/eligibility`:
  - `enabled === true && validOrderCount >= 5` → upgrades `DISCOVERY → EXPLORE` (`/explore`) and
    `REPEAT → FAMILIAR` (`/familiar`).
  - `< 5` valid orders (or `404` on `/eligibility`) → stays on Product V1
    (`GET /recommendations/{customer_id}?mode=DISCOVERY|REPEAT&limit=5`).
  - Walk-in guest (`customerId === null`) → calls `GET /recommendations/guest?limit=5`.

## Product V1 limits, fallback, and runtime caveats

- Every request to `GET /recommendations/{customer_id}` — including legacy requests without
  `mode` — is currently capped at **5** items (`app/api/recommendations.py` clamps
  `effective_limit = min(effective_limit, 5)`, overriding the configured
  `RECOMMENDATION_DEFAULT_LIMIT=10` and `RECOMMENDATION_MAX_LIMIT=50` settings).
- Without `mode`, `exclude_purchased` defaults to `true`, while `false` allows both purchased and
  unpurchased products. With explicit `mode`, `DISCOVERY` requires unpurchased candidates and
  `REPEAT` requires purchased-only candidates; no opposite-set padding occurs in fallback.
- Hybrid serving requires a compatible `artifacts/v1_hybrid_model.npz` matching the current
  catalog fingerprint. Missing/corrupt/incompatible artifact or catalog mismatch falls back to
  Popularity (`source=FALLBACK`, `V1_MODEL_NOT_AVAILABLE`); flat scores on both components fall
  back with `BOTH_COMPONENTS_FLAT`. Database errors are not swallowed.
- Restart/redeploy API processes after configuration or constant changes. Source code alone does
  not provision operator secrets, identity claim mappings, Redis replay protection, model
  artifacts, or Kafka worker readiness.

## Outbound service authentication

Background HTTP calls via `FileClient` (`app/clients/file_client.py`) and `CatalogClient`
(`app/clients/catalog_client.py`) use `service_auth_headers()` (`app/core/internal_auth.py`),
which obtains a Keycloak `client_credentials` token when `SERVICE_CLIENT_SECRET` is set
(confidential client `recommendation-service` with service accounts enabled and audience mapper
for `hvtra-pos`). The token is cached until 30 s before expiry and sent as
`Authorization: Bearer ...` without HMAC headers; receivers map it to
`service:recommendation-service` + `SYSTEM`.

| Variable | Default | Meaning |
|---|---|---|
| `SERVICE_CLIENT_SECRET` | empty | Empty keeps the legacy signed HMAC identity |
| `SERVICE_CLIENT_ID` | `INTERNAL_SERVICE_NAME` (lowercased) | Keycloak client id |
| `KEYCLOAK_ISSUER_URI` | `https://auth.hvtra.id.vn/realms/hvt` | Token URI is derived from it |
| `KEYCLOAK_TOKEN_URI` | empty | Explicit token endpoint (e.g. internal Keycloak URL) |

A token failure raises `ServiceTokenError` (File-Service calls return `503`); it never falls back
to HMAC silently.

> **Current client scope:** Other Level 1 / Level 2 internal clients (`bom_catalog_client.py`,
> `taste_catalog_client.py`, `customer_taste_client.py`, `ingredient_availability_client.py`,
> `level2_availability.py`, `bom_recommendation_service.py`) still sign outbound requests directly
> with `generate_internal_auth_headers()` (HMAC). Inbound Gateway request verification is unchanged.

## Related documentation

- [BUSINESS_AI_REPORTS.md](BUSINESS_AI_REPORTS.md) — Current AI report snapshot & Excel export
  contract (tracked).
- [AI_REPORTS.md](AI_REPORTS.md) — Historical AI Reports V1 original-document import/binding guide.
  *Note:* currently ignored by root `.gitignore` and superseded on Excel generation/export by
  [BUSINESS_AI_REPORTS.md](BUSINESS_AI_REPORTS.md).
- [POS_RECOMMENDATION.md](POS_RECOMMENDATION.md) — Product V1 and guest Popularity POS integration
  guide (covers V1/guest only; does not cover the later Level 1 Taste, Level 2 `/explore`/`/familiar`,
  or `/ingredients` flows).
- [RECOMMENDATION_API.md](RECOMMENDATION_API.md) — Product V1 API and HMAC v2 / ownership security
  contract. *Note:* its older notes stating "Only GET in this namespace is routed" and "Legacy
  default/max limits remain 10/50" are outdated — Gateway now also routes `POST /taste/preview`,
  `/ai-reports/**`, and `/recommendations/training/jobs`, and `GET /recommendations/{customer_id}`
  clamps all responses to at most 5 items.
- [offline_benchmark/EXACT_TFIDF.md](offline_benchmark/EXACT_TFIDF.md),
  [offline_benchmark/OFFLINE_EVALUATION.md](offline_benchmark/OFFLINE_EVALUATION.md), and
  [offline_benchmark/REPORT_EXPORT_INTEGRATION.md](offline_benchmark/REPORT_EXPORT_INTEGRATION.md) —
  Offline evaluation tooling and verified-bundle Excel export.

## Tests and historical benchmark scope

Run isolated tests from `services/Recommendation-Service` using its virtual environment:

```powershell
# Isolated combined runner (sets dummy loopback DB/env and blocks outbound sockets):
.venv/Scripts/python.exe -B scripts/run_offline_evaluation_tests.py

# Or run suites individually (requires APP_ENVIRONMENT=test, INTERNAL_REPLAY_BACKEND=memory,
# isolated non-default INTERNAL_HEADER_SECRET, and loopback DB settings):
.venv/Scripts/python.exe -B -m unittest discover -s tests
.venv/Scripts/python.exe -B -m unittest discover -s offline_benchmark/tests

# Worker launch guard isolation test (must run in a fresh Python process before `app` is imported):
.venv/Scripts/python.exe -B -m unittest tests/test_worker_launch.py
```

Tests use isolated SQLite/mocks/temporary fixtures; shared MySQL/Kafka writes are never needed.

**Historical benchmark scope ([EXACT_TFIDF.md](offline_benchmark/EXACT_TFIDF.md)):**
Its saved baseline and `CURRENT` reference evaluate **Product V1** (`Popularity`, `V1 TF-IDF Content`,
`Item-Item CF`, `Hybrid50`, `Hybrid60`) under the pre-update **5-order** V1 baseline (`0–4`
Popularity, `≥5` Hybrid60), whole-order prefix rolling-forward windows (`60/80` percentiles), and
repeat-allowed (`exclude_purchased=false`) / discovery evaluation. Those saved results do **not**
evaluate the interim 2-order Product V1 rule, purchased-only `REPEAT`, or the current Level 1 Taste
and Level 2 (`EXPLORE`, `FAMILIAR`, `Ingredient Combination`) flows.

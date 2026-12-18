# Quy ước tổ chức code

- Trước khi viết hoặc sửa code, đọc file đang làm và các đoạn xử lý tương tự trong cùng module. Làm theo cách tổ chức, đặt tên, định dạng và cách triển khai hiện có. Không tự ý đổi phong cách code hoặc đưa vào mẫu mới.
- Đặt tên hàm theo `lowerCamelCase`, dùng động từ mô tả đúng thao tác và đối tượng. Hàm repository lấy bản ghi bắt đầu bằng `find`, nêu điều kiện sau `By` khi cần. Nếu truy vấn khóa để cập nhật, dùng hậu tố `ForUpdate`, ví dụ `findByIdForUpdate`. Không dùng tiền tố `get` hoặc `lock` cho các truy vấn này.
- Đặt tên class theo `PascalCase`, phản ánh đối tượng nghiệp vụ và vai trò theo mẫu cùng module, ví dụ `ProductionOrderRepository`, `ProductionOrderService`, `ProductionOrderServiceImpl`. Kiểm tra tên các hàm và class tương tự trước khi đặt tên mới.
- Ví dụ, nếu repository đang viết JPQL trực tiếp trong `@Query("""...""")` và viết hoa từ khóa, giữ nguyên cách viết đó. Không tự tách câu truy vấn thành hằng `String`.
- Không tự ý tách file hoặc tạo class mới chỉ để gom các hàm nội bộ của một service hay màn hình. Giữ các hàm đó trong file hiện có, ưu tiên phương thức private.
- Chỉ tách khi có nhu cầu dùng chung thực tế, có trách nhiệm độc lập rõ ràng hoặc người dùng yêu cầu. Ví dụ, logic phân bổ nguyên liệu chỉ dùng trong ProductionOrderServiceImpl thì giữ trong service này.

# Quy ước giao diện

- Chỉ thêm nút tải lại trang, làm mới dữ liệu hoặc thao tác tương tự khi người dùng yêu cầu rõ ràng. Tự cập nhật dữ liệu sau thao tác thành công khi cần.

# Cấu hình môi trường của từng service

- Khi cần cấu hình chạy hoặc kết nối database, ưu tiên file `<tên-service>.env` trong thư mục của service. Bỏ hậu tố `-Service` và viết thường tên còn lại, ví dụ `services/Inventory-Service/inventory.env` và `services/Catalog-Service/catalog.env`.
- Nếu thiếu file theo quy ước, kiểm tra cấu hình chạy thực tế trước khi dùng `.env`. Xác minh đúng môi trường và database đích trước khi ghi dữ liệu. Không in hoặc lưu thông tin đăng nhập vào báo cáo.

# Repository migration rules

- Every newly added Flyway migration must use `VyyyyMMddHHmmss__description.sql`.
- Generate the actual creation timestamp in `Asia/Bangkok` (UTC+07:00); check existing
  versions in the service before creating the file. Never reuse a version. If needed,
  wait for the next second rather than inventing a timestamp.
- Historical migrations retain their original names and contents. Do not rewrite,
  rename, baseline or repair applied migrations to adopt this convention.
- New versions must follow the existing service history with `outOfOrder=false`.
  Check the live history separately: the naming checker does not connect to databases.
- Before review, run `python -B scripts/migrations/check_migration_naming.py` and
  `python -B -m unittest discover -s scripts/migrations -p "test_*.py"`.
  For a branch/PR, pass `--base-ref <base-commit>` so every migration added on the
  branch is checked. The default baseline is `HEAD`, for local uncommitted changes.
  `.github/workflows/migration-naming.yml` runs both checks against the PR base commit.
- The baseline allows existing historical names (including older numeric and
  two-digit-year versions); it is not permission to reuse those formats for new files.
- The checker also records the verified, already-applied File-Service V6 filename
  and checksum for genuine source recovery. That exception requires matching content;
  never fabricate a checksum-matching file or add exceptions for new migrations.
- Read-only runtime audits must disable Flyway, SQL initialization and storage
  initialization explicitly. Shared DB migrations and storage writes require user
  authorization; do not log environment secrets.

# Java conventions

Use standard imports and simple class names, not fully qualified names in fields,
variables or method signatures. JPQL constructor/type expressions are the exception.

# Temporary files, reports and external artifacts

- Do NOT save audit reports, benchmarks, exported datasets, JSON/CSV evidence
  snapshots, preview images, logs, scratch scripts, or ad-hoc demo utilities inside
  `E:\Huong-Van-Tra-\` — including `.gitignore`d paths such as
  `services/Recommendation-Service/offline_benchmark/outputs/`, `demo_readiness_*`,
  `artifacts-demo/`, or `.tmp/` — unless explicitly requested by the user.
- Store temporary scripts, audit evidence, benchmark runs, and cleanup archives
  outside the repository under `E:\Huong-Van-Tra-Backup\` (or `E:\HVTRA-Documentation\`
  for structured documentation/reports), and store persistent runtime/tool caches such
  as `graphify-out` externally (linked outside the git working tree).
- Never relocate or overwrite runtime dependencies (e.g.
  `services/Recommendation-Service/artifacts/v1_hybrid_model.npz`), Flyway SQL
  migrations, official tests, or local `.env` / `.venv` directories.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

When the user types `/graphify`, use the installed graphify skill or instructions before doing anything else.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- Dirty graphify-out/ files are expected after hooks or incremental updates; dirty graph files are not a reason to skip graphify. Only skip graphify if the task is about stale or incorrect graph output, or the user explicitly says not to use it.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- A committed graphify-out/graph.json is rewritten whole on every build, so a large diff to it in a pull request is expected. Do not flag it as churn or suggest skipping the graph rebuild or its hooks.

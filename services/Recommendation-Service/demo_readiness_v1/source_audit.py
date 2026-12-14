"""Static inventory and immutable source references; never loads app.main."""
import ast
import hashlib
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
SERVICE = HERE.parent
ROOT = SERVICE.parents[1]


def main():
    rows = []
    files = list((SERVICE / "app").rglob("*.py")) + list((SERVICE / "offline_benchmark").rglob("*.py"))
    for path in sorted(files):
        raw = path.read_bytes()
        tree = ast.parse(raw.decode("utf-8-sig"))
        definitions = [{"name": node.name, "line": node.lineno, "end_line": node.end_lineno,
                        "kind": type(node).__name__}
                       for node in ast.walk(tree)
                       if isinstance(node, (ast.ClassDef, ast.FunctionDef, ast.AsyncFunctionDef))]
        rows.append({"path": path.relative_to(ROOT).as_posix(), "sha256": hashlib.sha256(raw).hexdigest(),
                     "lines": len(raw.splitlines()), "definitions": definitions})
    result = {"scope": "all Python source in Recommendation app and offline_benchmark, including research/demo branches",
              "coverage_kind": "full static parse/inventory plus manual serving/benchmark path review; not a claim of line-by-line review",
              "files": rows}
    (HERE / "evidence/source_index.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps({"files": len(rows), "lines": sum(r["lines"] for r in rows)}))


if __name__ == "__main__":
    main()

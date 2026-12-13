"""Paths and immutable artifacts for offline V2; no app startup or DB initialization."""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sys

SERVICE = Path(__file__).resolve().parents[1]
ROOT = SERVICE.parents[1]
V1 = SERVICE / "demo_readiness_v1"
DEFAULT_OUTPUT = Path("E:/HVTRA-Documentation/Recommendation-Demo-V2")
sys.path.insert(0, str(SERVICE))
sys.path.insert(0, str(V1))
NAMES = ("Taste Level 1", "EXPLORE", "FAMILIAR", "Personalized Ingredient", "Ingredient Combination")
INTERACTIVE = ("Ingredient Interactive", "Combination Interactive")
METRICS = ("Precision@5", "Recall@5", "NDCG@5", "MAP@5", "HitRate@5", "Coverage")
PROTOCOLS = ("SIMULATED_PREFERENCE_RELEVANCE", "SIMULATED_FUTURE_PURCHASES")


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                     separators=(",", ":"), allow_nan=False).encode()).hexdigest()


def read(path, *, release_holdout=False):
    path = Path(path)
    if "holdout_labels" in path.name and not release_holdout:
        raise ValueError("HOLDOUT_LABELS_SEALED_UNTIL_CONFIG_AND_PREDICTION_FREEZE")
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, value, *, exclusive=True):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = (json.dumps(value, indent=2, ensure_ascii=False, sort_keys=True, allow_nan=False) + "\n").encode("utf-8")
    with path.open("xb" if exclusive else "wb") as stream:
        stream.write(raw)
    return hashlib.sha256(raw).hexdigest()


def utc_now():
    return datetime.now(timezone.utc).isoformat()


def tree_hash(directory):
    return {p.relative_to(directory).as_posix(): sha(p) for p in sorted(Path(directory).rglob("*"))
            if p.is_file() and "__pycache__" not in p.parts}


def source_hashes():
    paths = list((SERVICE / "app").rglob("*.py")) + list((SERVICE / "offline_benchmark").rglob("*.py"))
    return {p.relative_to(SERVICE).as_posix(): sha(p) for p in sorted(paths)}


def guard_v1(output):
    guard = read(Path(output) / "evidence/v1_preservation.json")
    if tree_hash(V1) != guard["files"]:
        raise ValueError("V1_ARTIFACTS_CHANGED")
    if source_hashes() != guard["production_source_files"]:
        raise ValueError("PRODUCTION_SCORING_SOURCE_CHANGED")


def combo_key(members):
    return "+".join(sorted(map(str, members)))

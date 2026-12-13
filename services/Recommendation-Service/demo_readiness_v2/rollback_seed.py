"""Delete only the manifest-pinned dataset from task-owned SQLite staging."""
import argparse
from pathlib import Path
from common import DEFAULT_OUTPUT
from db_staging import rollback

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    p.add_argument("--receipt", default="staging_rollback")
    a = p.parse_args()
    print(rollback(a.output, a.receipt))

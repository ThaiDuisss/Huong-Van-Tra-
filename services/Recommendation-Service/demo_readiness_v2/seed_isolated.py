"""Seed only the task-owned local staging DB, never microservice/shared DBs."""
import argparse
from pathlib import Path
from common import DEFAULT_OUTPUT
from db_staging import seed

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    p.add_argument("--receipt", default="staging_seed")
    a = p.parse_args()
    print(seed(a.output, a.receipt))

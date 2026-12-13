"""Read-only manifest/reference validation of the isolated staging database."""
import argparse
from pathlib import Path
from common import DEFAULT_OUTPUT
from db_staging import validate

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    p.add_argument("--receipt", default="staging_validation")
    a = p.parse_args()
    print(validate(a.output, a.receipt))

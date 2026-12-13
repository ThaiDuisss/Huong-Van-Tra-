"""Offline seed safety/content checks; deliberately NOT MySQL runtime tests."""
from copy import deepcopy
from pathlib import Path
import tempfile
import unittest

from mysql_demo import DATABASE, DOMAINS, check_target, load_dataset, prepare, verify_rows

V2 = Path("E:/HVTRA-Documentation/Recommendation-Demo-V2")


class TargetSafetyTests(unittest.TestCase):
    def test_shared_server_remote_host_wrong_schema_and_non_mysql_are_rejected(self):
        base = ["127.0.0.1", DATABASE, "isolated", "isolated", {"shared"}, "8.4.13"]
        check_target(*base)
        for position, bad in [(0, "shared.example"), (1, "catalog_db"), (2, "shared"),
                              (3, "other"), (4, set()), (5, "10.11-MariaDB")]:
            args = deepcopy(base)
            args[position] = bad
            with self.subTest(position=position), self.assertRaises(ValueError):
                check_target(*args)

    def test_frozen_output_directory_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "immutable"):
            prepare(V2, V2)


class FrozenDatasetTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.features, cls.entities, cls.links = load_dataset(V2)

    def test_all_six_domains_references_and_no_fabricated_receipts(self):
        self.assertEqual({key[0] for key in self.entities}, DOMAINS)
        for row in self.links:
            self.assertIn(tuple(row[:3]), self.entities)
            self.assertIn(tuple(row[4:]), self.entities)
        receipts = [v for (s, t, _), v in self.entities.items() if t == "expected_completion_NOT_INGESTED"]
        self.assertEqual(len(receipts), len(self.features["orders"]))
        self.assertTrue(all(r["signed_receipt_exists"] is False for r in receipts))
        profiles = [v for (_, t, _), v in self.entities.items() if t == "variant_taste_profiles"]
        self.assertTrue(all(p["status"] == "DRAFT" for p in profiles))

    def test_export_is_deterministic_and_runtime_ids_are_unclaimed(self):
        import json
        with tempfile.TemporaryDirectory() as temp:
            summary = prepare(V2, temp)
            before = {p.name: p.read_bytes() for p in Path(temp).iterdir()}
            self.assertEqual(prepare(V2, temp), summary)
            self.assertEqual(before, {p.name: p.read_bytes() for p in Path(temp).iterdir()})
            mapping = json.loads((Path(temp) / "ID_MAPPING.json").read_text(encoding="utf-8"))
            self.assertTrue(all(r["owner_runtime_id"] is None for r in mapping))
            self.assertFalse(summary["future_labels_used"])

    def test_validation_rejects_tampered_rows_and_missing_links(self):
        class Cursor:
            def __init__(self, entities, links):
                self.entities, self.links = entities, links

            def execute(self, query, args):
                self.query = query

            def fetchall(self):
                if "body FROM" in self.query:
                    return [[*key, value] for key, value in self.entities.items()]
                return self.links
        verify_rows(Cursor(self.entities, self.links), self.features["dataset_id"], self.entities, self.links)
        damaged = deepcopy(self.entities)
        damaged.pop(next(iter(damaged)))
        with self.assertRaises(ValueError):
            verify_rows(Cursor(damaged, self.links), self.features["dataset_id"], self.entities, self.links)
        with self.assertRaises(ValueError):
            verify_rows(Cursor(self.entities, self.links[:-1]), self.features["dataset_id"], self.entities, self.links)


if __name__ == "__main__":
    unittest.main()

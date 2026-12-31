"""Regression tests for the documentation consistency checks in scripts/check-docs.py."""

import importlib.util
import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

MODULE_PATH = Path(__file__).resolve().parent / "check-docs.py"
SPEC = importlib.util.spec_from_file_location("check_docs", MODULE_PATH)
check_docs = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(check_docs)


def _write(root: Path, rel: str, content: str) -> None:
    path = root / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _seed_valid_repo(root: Path) -> None:
    _write(root, "finsim-api/src/main/resources/db/migration/V1__init.sql", "-- init\n")
    _write(root, "finsim-api/src/main/resources/db/migration/V2__next.sql", "-- next\n")
    _write(
        root,
        "docs/database.md",
        "# Database\n\nV1__init.sql\nV2__next.sql\n`V1` through `V2`\n",
    )
    _write(
        root,
        "docs/quickstart.md",
        "# Quickstart\n\n`V1`–`V2`\nV2__next.sql\n",
    )
    _write(
        root,
        "docs/api-catalogue.md",
        "# Catalogue\n\nSequential after `V2__next.sql` (`V3+`)\n",
    )
    _write(root, "docs/adr/0000-template.md", "# Template\n")
    _write(root, "docs/adr/0001-first.md", "# First ADR\n\n## Details\n")
    _write(root, "docs/guide (v1).md", "# Guide\n\n## Overview\n\n## Overview\n")
    _write(root, "docs/spaced doc.md", "# Spaced\n\n<a id=\"custom\"></a>\n")
    _write(
        root,
        "docs/README.md",
        "# Index\n\n"
        "- [Database](database.md)\n"
        "- [Quickstart](quickstart.md)\n"
        "- [Catalogue](api-catalogue.md)\n"
        "- [Template](adr/0000-template.md)\n"
        "- [First][adr1]\n"
        "- [Guide](guide%20(v1).md#overview-1)\n"
        "- [Spaced](spaced%20doc.md#custom)\n\n"
        "[adr1]: adr/0001-first.md#details\n",
    )
    _write(
        root,
        "README.md",
        "# Root\n\n"
        "See [docs](docs/README.md#index) and [local](#notes).\n\n"
        "```markdown\n"
        "[broken](does-not-exist.md)\n"
        "```\n\n"
        "Inline `[also-ignored](nope.md)`.\n\n"
        "## Notes\n",
    )


class CheckDocsTests(unittest.TestCase):
    def test_invalid_example_names_its_file_and_field(self) -> None:
        schema = {
            "properties": {"money": {"properties": {"amount": {"type": "string"}}}},
            "required": ["transactionId"],
        }
        for payload, reason in (
            ({"transactionId": "tx", "money": {"amount": 100}}, "debit.money.amount: 100 is not of type 'string'"),
            ({}, "debit: 'transactionId' is a required property"),
        ):
            self.assertEqual(
                check_docs.example_errors(schema, "debit", payload),
                ["site/src/lib/payment-example.json: " + reason],
            )

    def test_valid_fixture_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            with redirect_stdout(io.StringIO()):
                check_docs.check_flyway_and_migration_docs(root)
                check_docs.check_markdown_links(root)
                warnings = check_docs.check_docs_and_adr_indexes(root)
            self.assertEqual(warnings, [])

    def test_duplicate_flyway_migration_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "finsim-registry/src/main/resources/db/migration/V2__dup.sql", "-- dup\n")
            with self.assertRaisesRegex(ValueError, "Duplicate Flyway version V2"):
                check_docs.check_flyway_and_migration_docs(root)

    def test_gap_in_flyway_migration_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "finsim-api/src/main/resources/db/migration/V4__skip.sql", "-- skip\n")
            with self.assertRaisesRegex(ValueError, "Gap in Flyway migration sequence"):
                check_docs.check_flyway_and_migration_docs(root)

    def test_stale_migration_reference_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "docs/api-catalogue.md", "# Catalogue\n\nSequential after `V1__init.sql` (`V2+`)\n")
            with self.assertRaisesRegex(ValueError, "docs/api-catalogue.md"):
                check_docs.check_flyway_and_migration_docs(root)

    def test_broken_relative_link_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "README.md", "# Root\n\n[Missing](docs/missing.md)\n")
            with self.assertRaisesRegex(ValueError, "missing file"):
                check_docs.check_markdown_links(root)

    def test_broken_heading_anchor_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "README.md", "# Root\n\n[Bad](docs/adr/0001-first.md#nonexistent)\n")
            with self.assertRaisesRegex(ValueError, "missing anchor #nonexistent"):
                check_docs.check_markdown_links(root)

    def test_broken_same_document_anchor_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "README.md", "# Root\n\n[Jump](#nope)\n")
            with self.assertRaisesRegex(ValueError, "missing anchor #nope"):
                check_docs.check_markdown_links(root)

    def test_duplicate_adr_number_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "docs/adr/0001-duplicate.md", "# Dup\n")
            with self.assertRaisesRegex(ValueError, "Duplicate ADR number 0001"):
                check_docs.check_docs_and_adr_indexes(root)

    def test_adr_numbering_gap_warns_and_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "docs/adr/0003-third.md", "# Third ADR\n")
            readme = (root / "docs/README.md").read_text(encoding="utf-8")
            _write(root, "docs/README.md", readme + "- [Third](adr/0003-third.md)\n")
            buf = io.StringIO()
            with redirect_stdout(buf):
                warnings = check_docs.check_docs_and_adr_indexes(root)
            self.assertEqual(len(warnings), 1)
            self.assertIn("0002", warnings[0])

    def test_unindexed_document_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "docs/adr/0002-new.md", "# New ADR\n")
            with self.assertRaisesRegex(ValueError, "0002-new.md"):
                check_docs.check_docs_and_adr_indexes(root)

    def test_fenced_and_inline_code_links_ignored(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(
                root,
                "README.md",
                "# Root\n\n~~~md\n[bad](nowhere.md#missing)\n~~~\n\n`[bad](still-nowhere.md)`\n",
            )
            with redirect_stdout(io.StringIO()):
                check_docs.check_markdown_links(root)


    def test_relative_dot_slash_index_link_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            readme = (root / "docs/README.md").read_text(encoding="utf-8")
            _write(root, "docs/README.md", readme.replace("(database.md)", "(./database.md)"))
            with redirect_stdout(io.StringIO()):
                check_docs.check_docs_and_adr_indexes(root)

    def test_nested_readme_requires_index_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(root, "docs/testing/README.md", "# Testing overview\n")
            with self.assertRaisesRegex(ValueError, "testing/README.md"):
                check_docs.check_docs_and_adr_indexes(root)

    def test_catalogue_accepts_valid_contract_only_operation(self) -> None:
        spec = {
            "paths": {
                "/api/v1/health": {"get": {"responses": {"200": {}}}},
                "/finsim/v1/accounts/{accountReference}/balance": {
                    "get": {"responses": {"200": {}, "400": {}, "404": {}, "500": {}}}
                },
            }
        }
        catalogue = (
            "| `GET /api/v1/health` | `[Implemented]` | `200` | Health |\n"
            "| `GET /finsim/v1/accounts/{accountReference}/balance` | `[Contract only]` | `200`, `400`, `404`, `500` | Balance |\n"
            "| `GET /finsim/v1/future` | `[Proposed]` | `200` | Not in OpenAPI yet |\n"
        )
        with redirect_stdout(io.StringIO()):
            check_docs.check_catalogue(spec, catalogue)

    def test_catalogue_rejects_missing_operation(self) -> None:
        spec = {
            "paths": {
                "/api/v1/health": {"get": {"responses": {"200": {}}}},
                "/finsim/v1/missing": {"get": {"responses": {"200": {}}}},
            }
        }
        catalogue = "| `GET /api/v1/health` | `[Implemented]` | `200` | Health |\n"
        with self.assertRaisesRegex(ValueError, "Missing catalogue operations"):
            check_docs.check_catalogue(spec, catalogue)

    def test_catalogue_rejects_duplicate_entries(self) -> None:
        spec = {"paths": {"/api/v1/health": {"get": {"responses": {"200": {}}}}}}
        catalogue = (
            "| `GET /api/v1/health` | `[Implemented]` | `200` | Health |\n"
            "| `GET /api/v1/health` | `[Contract only]` | `200` | Duplicate |\n"
        )
        with self.assertRaisesRegex(ValueError, "Unexpected or duplicate"):
            check_docs.check_catalogue(spec, catalogue)

    def test_catalogue_rejects_incorrect_response_codes(self) -> None:
        spec = {"paths": {"/api/v1/health": {"get": {"responses": {"200": {}, "500": {}}}}}}
        catalogue = "| `GET /api/v1/health` | `[Contract only]` | `200` | Health |\n"
        with self.assertRaisesRegex(ValueError, "documents"):
            check_docs.check_catalogue(spec, catalogue)

    def test_catalogue_rejects_proposed_operation_already_in_openapi(self) -> None:
        spec = {"paths": {"/finsim/v1/accounts/{accountReference}/balance": {"get": {"responses": {"200": {}}}}}}
        catalogue = (
            "| `GET /finsim/v1/accounts/{accountReference}/balance` | `[Proposed]` | `200` | Balance |\n"
        )
        with self.assertRaisesRegex(ValueError, "marked \\[Proposed\\] but already exists in OpenAPI"):
            check_docs.check_catalogue(spec, catalogue)

    def test_inline_code_html_anchor_is_ignored(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _seed_valid_repo(root)
            _write(
                root,
                "docs/spaced doc.md",
                "# Spaced\n\nExample: `<a name=\"fake\"></a>`\n\n<a id=\"custom\"></a>\n",
            )
            _write(root, "README.md", "# Root\n\n[Bad](docs/spaced%20doc.md#fake)\n")
            with self.assertRaisesRegex(ValueError, "missing anchor #fake"):
                check_docs.check_markdown_links(root)


if __name__ == "__main__":
    unittest.main()

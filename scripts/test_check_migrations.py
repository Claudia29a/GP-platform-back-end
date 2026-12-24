"""[unit] User story nr 17: which database migrations may go out in a normal release, and which need a maintenance window.
Run: python3 -m unittest scripts/test_check_migrations.py"""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import check_migrations  # noqa: E402  (the module sits next to this test)


def risks(sql: str) -> list:
    return check_migrations.risks_in("V9__test.sql", sql)


class SafeChangesTest(unittest.TestCase):
    """[unit] Adding something new is safe: the version that is still running simply ignores it."""

    def test_new_tables_columns_and_indexes_are_safe(self):
        self.assertEqual(risks("CREATE TABLE note (id UUID PRIMARY KEY, text TEXT NOT NULL);"), [])
        self.assertEqual(risks("ALTER TABLE reply ADD COLUMN read_at TIMESTAMPTZ;"), [])
        self.assertEqual(risks("ALTER TABLE reply ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0;"), [])
        self.assertEqual(risks("CREATE INDEX idx_note ON note (id);"), [])

    def test_comments_are_ignored(self):
        self.assertEqual(risks("-- we never DROP anything here\nCREATE TABLE note (id UUID PRIMARY KEY);"), [])


class RiskyChangesTest(unittest.TestCase):
    """[unit] Removing, renaming, changing or rewriting can break the version that is still running, or lose data."""

    def test_removing_and_renaming(self):
        self.assertIn("removes something", risks("ALTER TABLE reply DROP COLUMN author_hash;")[0])
        self.assertIn("removes something", risks("DROP TABLE sign_up;")[0])
        self.assertIn("renames something", risks("ALTER TABLE reply RENAME COLUMN text TO body;")[0])

    def test_changing_a_column(self):
        self.assertIn("changes a column", risks("ALTER TABLE intake ALTER COLUMN severity TYPE SMALLINT;")[0])
        self.assertIn("changes a column", risks("ALTER TABLE reply ALTER COLUMN question_submitted_at SET NOT NULL;")[0])

    def test_a_required_column_without_a_default_breaks_the_running_version(self):
        self.assertIn("required column without a default", risks("ALTER TABLE reply ADD COLUMN body TEXT NOT NULL;")[0])

    def test_rewriting_data(self):
        self.assertIn("rewrites data", risks("UPDATE reply SET question_submitted_at = created_at;")[0])
        self.assertIn("rewrites data", risks("DELETE FROM sign_up;")[0])
        self.assertIn("rewrites data", risks("TRUNCATE sign_up;")[0])

    def test_a_java_migration_rewrites_data_in_code(self):
        self.assertIn("Java migration", check_migrations.risks_in("V6__EncryptPersonalData.java", "class V6 {}")[0])


class DecisionTest(unittest.TestCase):
    """[unit] A risky change only passes as an approved maintenance release; an applied migration is never changed."""

    def test_risky_changes_need_the_maintenance_label(self):
        findings = [check_migrations.Finding("V9__x.sql", "removes something")]

        self.assertEqual(check_migrations.verdict(findings, changed_existing=[], maintenance=False)[0], 1)
        self.assertEqual(check_migrations.verdict(findings, changed_existing=[], maintenance=True)[0], 0)
        self.assertEqual(check_migrations.verdict([], changed_existing=[], maintenance=False)[0], 0)

    def test_changing_an_applied_migration_is_never_allowed(self):
        code, text = check_migrations.verdict([], changed_existing=["V3__email_verification.sql"], maintenance=True)

        self.assertEqual(code, 1)
        self.assertIn("V3__email_verification.sql", text)


if __name__ == "__main__":
    unittest.main()

"""Testes unitários do validador de evidências, sem dependências externas."""

import tempfile
import unittest
from pathlib import Path

from validate_test_reports import SUITES, validate_reports


class ValidateReportsTest(unittest.TestCase):
    def setUp(self):
        self.temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp_dir.cleanup)
        self.directory = Path(self.temp_dir.name)

    def write_report(self, runner, tests, failures=0, errors=0, skipped=0):
        report = self.directory / f"TEST-runners.{runner}.xml"
        report.write_text(
            f'<testsuite name="runners.{runner}" tests="{tests}" '
            f'failures="{failures}" errors="{errors}" skipped="{skipped}"/>',
            encoding="utf-8",
        )
        return report

    def test_full_suite_accepts_all_required_runners(self):
        for runner, minimum in SUITES["full"].items():
            self.write_report(runner, minimum + 1)
        self.assertEqual([], validate_reports(self.directory, "full"))

    def test_missing_runner_fails_even_with_other_reports(self):
        self.write_report("MicroservicesRunner", 32)
        self.write_report("PixConcurrencyTest", 2)
        errors = validate_reports(self.directory, "integration")
        self.assertEqual(1, len(errors))
        self.assertIn("MicroservicesParallelRunner: relatório JUnit ausente", errors[0])

    def test_zero_tests_fails(self):
        self.write_report("RegressionRunner", 0)
        self.assertTrue(validate_reports(self.directory, "regression"))

    def test_count_below_minimum_fails(self):
        self.write_report("RegressionRunner", 4)
        self.assertTrue(validate_reports(self.directory, "regression"))

    def test_failed_errored_or_skipped_test_fails(self):
        for outcome in ("failures", "errors", "skipped"):
            with self.subTest(outcome=outcome):
                self.write_report("RegressionRunner", 5, **{outcome: 1})
                self.assertTrue(validate_reports(self.directory, "regression"))

    def test_invalid_report_fails(self):
        report = self.write_report("RegressionRunner", 5)
        report.write_text("<testsuite", encoding="utf-8")
        self.assertTrue(validate_reports(self.directory, "regression"))

    def test_wrong_suite_name_fails(self):
        report = self.write_report("RegressionRunner", 5)
        report.write_text(
            '<testsuite name="runners.Other" tests="5" failures="0" errors="0" skipped="0"/>',
            encoding="utf-8",
        )
        self.assertTrue(validate_reports(self.directory, "regression"))


if __name__ == "__main__":
    unittest.main()

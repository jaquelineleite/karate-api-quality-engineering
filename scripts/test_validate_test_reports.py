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
        qualified_name = runner if "." in runner else f"runners.{runner}"
        report = self.directory / f"TEST-{qualified_name}.xml"
        report.write_text(
            f'<testsuite name="{qualified_name}" tests="{tests}" '
            f'failures="{failures}" errors="{errors}" skipped="{skipped}"/>',
            encoding="utf-8",
        )
        return report

    def test_full_suite_accepts_all_required_runners(self):
        for runner, minimum in SUITES["full"].items():
            self.write_report(runner, minimum + 1)
        self.assertEqual([], validate_reports(self.directory, "full"))

    def test_unit_suites_accept_qualified_class_names_and_minimums(self):
        for suite in ("booking-unit", "payment-unit", "pix-unit"):
            with self.subTest(suite=suite):
                for runner, minimum in SUITES[suite].items():
                    self.write_report(runner, minimum)
                self.assertEqual([], validate_reports(self.directory, suite))

    def test_unit_suite_rejects_insufficient_or_missing_tests(self):
        suite = "pix-unit"
        runner, minimum = next(iter(SUITES[suite].items()))
        self.assertTrue(validate_reports(self.directory, suite))
        self.write_report(runner, minimum - 1)
        self.assertTrue(validate_reports(self.directory, suite))

    def test_booking_contract_report_is_required(self):
        self.write_report("br.com.jaqueline.booking.service.BookingServiceTest", 11)
        errors = validate_reports(self.directory, "booking-unit")
        self.assertEqual(1, len(errors))
        self.assertIn("PaymentClientContractTest: relatório JUnit ausente", errors[0])

    def test_missing_runner_fails_even_with_other_reports(self):
        self.write_report("MicroservicesRunner", SUITES["integration"]["MicroservicesRunner"])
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

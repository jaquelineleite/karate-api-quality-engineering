"""Valida a presença e a execução dos runners obrigatórios do Quality Gate."""

import argparse
import sys
from pathlib import Path
from xml.etree import ElementTree


# Mínimos obrigatórios: baseline auditada e ampliações deliberadas dos gates.
INTEGRATION = {
    "MicroservicesRunner": 34,
    "MicroservicesParallelRunner": 1,
    "PixConcurrencyTest": 2,
}
PUBLIC_API = {
    "AuthTest": 1,
    "BookingCrudTest": 1,
    "BookingTest": 1,
    "ContractTest": 1,
    "DataDrivenTest": 3,
    "HealthTest": 1,
    "NegativeTest": 3,
}
SUITES = {
    "regression": {"RegressionRunner": 5},
    "integration": INTEGRATION,
    "full": {**PUBLIC_API, **INTEGRATION},
    # Mínimos planejados pela contagem dos casos unitários deste PR.
    "booking-unit": {
        "br.com.jaqueline.booking.service.BookingServiceTest": 11,
        "br.com.jaqueline.booking.client.PaymentClientContractTest": 4,
    },
    "payment-unit": {"br.com.jaqueline.payment.service.PaymentServiceTest": 15},
    "pix-unit": {"br.com.jaqueline.pix.service.PixServiceTest": 24},
}


def validate_reports(report_dir: Path, suite: str) -> list[str]:
    """Retorna erros de cobertura de execução ou resultados inválidos."""
    errors = []
    for runner, minimum in SUITES[suite].items():
        qualified_name = runner if "." in runner else f"runners.{runner}"
        report = report_dir / f"TEST-{qualified_name}.xml"
        if not report.is_file():
            errors.append(f"{runner}: relatório JUnit ausente ({report.name}).")
            continue
        try:
            root = ElementTree.parse(report).getroot()
            if root.tag != "testsuite" or root.attrib.get("name") != qualified_name:
                raise ValueError("identificação da suíte inválida")
            counts = {
                name: int(root.attrib[name])
                for name in ("tests", "failures", "errors", "skipped")
            }
            if any(count < 0 for count in counts.values()):
                raise ValueError("contadores negativos")
            if sum(counts[name] for name in ("failures", "errors", "skipped")) > counts["tests"]:
                raise ValueError("contadores inconsistentes")
        except (OSError, ElementTree.ParseError, ValueError, KeyError) as exc:
            errors.append(f"{runner}: relatório inválido ({exc}).")
            continue

        if counts["tests"] < minimum:
            errors.append(
                f"{runner}: {counts['tests']} teste(s), mínimo esperado: {minimum}."
            )
        if any(counts[name] for name in ("failures", "errors", "skipped")):
            errors.append(
                f"{runner}: falhas={counts['failures']}, erros={counts['errors']}, "
                f"ignorados={counts['skipped']}."
            )
        print(
            f"{runner}: {counts['tests']} teste(s), "
            f"falhas={counts['failures']}, erros={counts['errors']}, "
            f"ignorados={counts['skipped']}."
        )
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("suite", choices=SUITES)
    parser.add_argument(
        "--reports-dir", type=Path, default=Path("target/surefire-reports")
    )
    args = parser.parse_args()
    errors = validate_reports(args.reports_dir, args.suite)
    if errors:
        for error in errors:
            print(f"ERRO: {error}", file=sys.stderr)
        return 1
    print(f"Quality Gate {args.suite}: runners obrigatórios validados.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

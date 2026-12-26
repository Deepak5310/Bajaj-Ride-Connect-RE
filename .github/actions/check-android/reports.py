"""Require real test and lint results, even when a Gradle task is up to date."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

build = Path("app/build")
include_debug = sys.argv[1] == "true"
failed = False

print("## Android checks\n")
print("| Variant | Tests | Failed or errored | Skipped | Lint issues |")
print("| --- | ---: | ---: | ---: | ---: |")
for variant in ("debug", "release"):
    results = build / "test-results" / f"test{variant.title()}UnitTest"
    suites = [ET.parse(path).getroot() for path in results.glob("TEST-*.xml")]
    tests, errors, failures, skipped = (
        sum(int(suite.get(key, "0")) for suite in suites)
        for key in ("tests", "errors", "failures", "skipped")
    )
    if tests <= skipped or errors or failures:
        failed = True

    issues = "—"
    if include_debug or variant == "release":
        report = build / "reports" / f"lint-results-{variant}.xml"
        issues = len(ET.parse(report).findall("issue")) if report.is_file() else "missing"
        if issues != 0:
            failed = True

    print(f"| {variant} | {tests} | {errors + failures} | {skipped} | {issues} |")

if failed:
    sys.exit("Missing results, failing tests or lint issues. See the Android checks summary and reports.")

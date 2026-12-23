import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from generate_cyclonedx_sbom import build_sbom, parse_components  # noqa: E402

SAMPLE = """\
releaseRuntimeClasspath - Runtime classpath of source set 'main'.
+--- project :core:contracts
|    \\--- org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0
|         \\--- org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0
+--- com.squareup.okhttp3:okhttp:5.5.1
|    \\--- com.squareup.okhttp3:okhttp-android:5.5.1
|         \\--- org.jetbrains.kotlin:kotlin-stdlib:2.4.10 -> 2.4.21
+--- androidx.core:core-ktx:1.20.0
|    \\--- androidx.core:core:1.20.0 (*)
\\--- org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0
     \\--- org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0 (*)
"""


class CycloneDxSbomTest(unittest.TestCase):
    def test_parses_resolved_components_and_skips_projects(self):
        components = parse_components(SAMPLE)
        purls = {c["purl"] for c in components}
        self.assertIn("pkg:maven/org.jetbrains.kotlinx/kotlinx-serialization-json@1.12.0", purls)
        self.assertIn("pkg:maven/com.squareup.okhttp3/okhttp-android@5.5.1", purls)
        self.assertNotIn("pkg:maven/project/:core:contracts@1", purls)
        self.assertEqual(9, len(components))

    def test_upgrade_arrow_uses_resolved_version(self):
        by_name = {c["name"]: c["version"] for c in parse_components(SAMPLE)}
        self.assertEqual("2.4.21", by_name["kotlin-stdlib"])

    def test_deduplicates_repeated_subtrees(self):
        doubled = SAMPLE + SAMPLE
        self.assertEqual(len(parse_components(SAMPLE)), len(parse_components(doubled)))

    def test_sbom_shape_and_deterministic_serial(self):
        first = build_sbom(SAMPLE)
        second = build_sbom(SAMPLE)
        self.assertEqual("CycloneDX", first["bomFormat"])
        self.assertEqual("1.5", first["specVersion"])
        self.assertEqual(first["serialNumber"], second["serialNumber"])
        self.assertTrue(first["serialNumber"].startswith("urn:uuid:"))
        for component in first["components"]:
            self.assertEqual("library", component["type"])
            self.assertTrue(component["purl"].startswith("pkg:maven/"))

    def test_empty_input_yields_no_components(self):
        self.assertEqual([], parse_components(""))
        self.assertEqual([], build_sbom("")["components"])


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""Generate a CycloneDX SBOM (JSON) from Gradle `dependencies` text output.

CI already captures `gradle :app:dependencies --configuration
releaseRuntimeClasspath` into sbom-releaseRuntimeClasspath.txt (PR backlog
P2-16 asked for a standard SBOM format next to that listing). This script
parses the resolved tree lines (`+--- group:artifact:version`), deduplicates
them, and emits a CycloneDX 1.5 document with Maven purls. Project modules
(`project :...`), constraints without a version, and FAILED resolutions are
skipped. The bom serial number is a deterministic UUIDv5 of the component set
so identical inputs produce identical documents.

Usage: generate_cyclonedx_sbom.py <gradle-dependencies.txt> <output.json>
"""
import hashlib
import json
import re
import sys
import uuid
from pathlib import Path

# Tree lines look like: |    +--- com.squareup.okhttp3:okhttp-android:5.5.1
# Versions may carry Gradle suffixes such as "(c)" constraints or "-> x" upgrade
# notes on some configurations; the resolved version is the trailing token.
LINE = re.compile(
    r"---\s+(?:project\s+)?([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+):([^\s:(]+)(?:\s*->\s*([^\s:(]+))?"
)


def parse_components(text: str) -> list[dict]:
    seen: dict[tuple[str, str, str], dict] = {}
    for line in text.splitlines():
        match = LINE.search(line)
        if not match:
            continue
        group, artifact, version, resolved = match.groups()
        version = resolved or version
        if version in {"", "*"} or "FAILED" in line:
            continue
        key = (group, artifact, version)
        if key in seen:
            continue
        seen[key] = {
            "type": "library",
            "group": group,
            "name": artifact,
            "version": version,
            "purl": f"pkg:maven/{group}/{artifact}@{version}",
            "bom-ref": f"pkg:maven/{group}/{artifact}@{version}",
        }
    return [seen[k] for k in sorted(seen)]


def build_sbom(text: str) -> dict:
    components = parse_components(text)
    digest_src = "\n".join(c["purl"] for c in components)
    serial = uuid.uuid5(uuid.NAMESPACE_URL, "lai-sbom-" + hashlib.sha256(digest_src.encode()).hexdigest())
    return {
        "bomFormat": "CycloneDX",
        "specVersion": "1.5",
        "serialNumber": f"urn:uuid:{serial}",
        "version": 1,
        "metadata": {
            "tools": [{"vendor": "LAI", "name": "generate_cyclonedx_sbom.py", "version": "1"}],
            "component": {
                "type": "application",
                "name": "LAI Android app",
                "bom-ref": "lai-app",
            },
        },
        "components": components,
    }


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 2
    source = Path(argv[1]).read_text(encoding="utf-8", errors="replace")
    sbom = build_sbom(source)
    Path(argv[2]).write_text(json.dumps(sbom, indent=2) + "\n", encoding="utf-8")
    print(f"CycloneDX SBOM: {len(sbom['components'])} components -> {argv[2]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

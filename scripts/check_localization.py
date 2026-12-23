#!/usr/bin/env python3
"""Localization gate: English and Bangla resources must have identical keys and placeholders,
and the Bangla locale must not contain Latin letters (pure Bangla), apart from format specifiers.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PAIRS = [
    (ROOT / "app/src/main/res/values/strings.xml", ROOT / "app/src/main/res/values-bn/strings.xml"),
    (ROOT / "platform/accessibility/src/main/res/values/strings.xml",
     ROOT / "platform/accessibility/src/main/res/values-bn/strings.xml"),
    (ROOT / "platform/download/src/main/res/values/strings.xml",
     ROOT / "platform/download/src/main/res/values-bn/strings.xml"),
]
PLACEHOLDER = re.compile(r"%(\d+\$)?[sdf]")
LATIN = re.compile(r"[A-Za-z]")


def load(path: Path) -> dict:
    entries = {}
    for element in ET.parse(path).getroot():
        name = element.get("name")
        if element.tag == "string":
            entries[name] = ["".join(element.itertext())]
        elif element.tag == "string-array":
            entries[name] = ["".join(item.itertext()) for item in element.findall("item")]
    return entries


def main() -> int:
    problems = []
    for english_path, bangla_path in PAIRS:
        english, bangla = load(english_path), load(bangla_path)
        rel = bangla_path.relative_to(ROOT)
        for key in sorted(set(english) ^ set(bangla)):
            problems.append(f"{rel}: key '{key}' exists in only one locale")
        for key in sorted(set(english) & set(bangla)):
            en_values, bn_values = english[key], bangla[key]
            if len(en_values) != len(bn_values):
                problems.append(f"{rel}: '{key}' item count differs")
                continue
            for en, bn in zip(en_values, bn_values):
                if sorted(PLACEHOLDER.findall(en)) != sorted(PLACEHOLDER.findall(bn)):
                    problems.append(f"{rel}: '{key}' placeholders differ")
                stripped = PLACEHOLDER.sub("", bn).replace("\\n", "")
                if LATIN.search(stripped):
                    problems.append(f"{rel}: '{key}' contains Latin letters in Bangla: {bn!r}")
    if problems:
        print("\n".join(problems))
        return 1
    print(f"Localization OK: {len(PAIRS)} resource pairs, identical keys/placeholders, pure Bangla text")
    return 0


if __name__ == "__main__":
    sys.exit(main())

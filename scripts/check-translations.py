#!/usr/bin/env python3
"""Checks every values-<language>/ file against the English one: same keys, same placeholders, right plural forms.

Usage: scripts/check-translations.py [language ...]     exit code 1 if anything is wrong
Missing texts are listed but allowed (Android falls back to English) unless --complete is given.
"""
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# Forms each language needs (CLDR integers); "other" is always required.
PLURALS = {
    "ar": {"zero", "one", "two", "few", "many", "other"}, "ru": {"one", "few", "many", "other"}, "uk": {"one", "few", "many", "other"},
    "pl": {"one", "few", "many", "other"}, "in": {"other"}, "id": {"other"}, "zh": {"other"}, "ja": {"other"}, "ko": {"other"}, "vi": {"other"},
    "es": {"one", "many", "other"}, "pt": {"one", "many", "other"}, "fr": {"one", "many", "other"}, "it": {"one", "many", "other"},
}
PLACEHOLDER = re.compile(r"%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[a-zA-Z%]")
BAD_QUOTE = re.compile(r"(?<!\\)'")


def load(path):
    out = {}
    for node in ET.parse(path).getroot():
        if node.tag not in ("string", "plurals") or node.get("translatable") == "false":
            continue
        inner = lambda n: (n.text or "") + "".join(ET.tostring(c, encoding="unicode") for c in n)
        out[node.get("name")] = inner(node) if node.tag == "string" else {i.get("quantity"): inner(i) for i in node}
    return out


def marks(text):
    found = Counter(PLACEHOLDER.findall(text))
    found.update(re.findall(r"</?[a-zA-Z]+", text))
    return found


def check(language):
    base = language.split("-")[0]
    problems, missing, total = [], 0, 0
    for english in sorted(ROOT.glob("*/src/main/res/values/*.xml")):
        source = load(english)
        if not source:
            continue
        total += len(source)
        path = english.parent.parent / f"values-{language}" / english.name
        if not path.exists():
            missing += len(source)
            continue
        where = path.relative_to(ROOT)
        try:
            target = load(path)
        except ET.ParseError as error:
            problems.append(f"{where}: {error}")
            continue
        missing += len(source.keys() - target.keys())
        problems += [f"{where}: {key} does not exist in English" for key in target.keys() - source.keys()]
        for key in source.keys() & target.keys():
            want, got = source[key], target[key]
            if isinstance(want, dict) != isinstance(got, dict):
                problems.append(f"{where}: {key} mixes string and plurals")
                continue
            if isinstance(want, dict):
                needed = PLURALS.get(base, {"one", "other"})
                if set(got) != needed:
                    problems.append(f"{where}: {key} has forms {sorted(got)}, needs {sorted(needed)}")
                pairs = [(want["other"], text, quantity) for quantity, text in got.items()]
            else:
                pairs = [(want, got, "")]
            for a, b, quantity in pairs:
                # "one file" may drop the number, everything else must keep it.
                if marks(a) != marks(b) and not (quantity in ("zero", "one", "two") and not marks(b) - marks(a)):
                    problems.append(f"{where}: {key} {quantity} placeholders differ: {a!r} -> {b!r}")
                if BAD_QUOTE.search(b) and not (b.startswith('"') and b.endswith('"')):
                    problems.append(f"{where}: {key} {quantity} has an unescaped apostrophe")
                if not b.strip():
                    problems.append(f"{where}: {key} {quantity} is empty")
    return problems, missing, total


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    found = sorted({p.name.removeprefix("values-") for p in ROOT.glob("*/src/main/res/values-*") if list(p.glob("strings*.xml"))})
    failed = False
    for language in args or found:
        problems, missing, total = check(language)
        print(f"{language}: {total - missing}/{total} texts" + (f", {len(problems)} problems" if problems else ""))
        for problem in problems:
            print("  " + problem)
        failed |= bool(problems) or ("--complete" in sys.argv and missing > 0)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()

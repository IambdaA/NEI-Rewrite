#!/usr/bin/env python3
"""Checks the translation files in common/src/main/resources/assets/notenoughitems/lang.

Run from the repository root:  python3 .github/check_lang.py
Exit code 1 means a file has a mistake that would break or garble the text in game.
A missing key is not a mistake: the game shows the English text for it.
"""
import json
import re
import sys
from pathlib import Path

LANG = Path("common/src/main/resources/assets/notenoughitems/lang")
FORMAT = re.compile(r"%(?:\d+\$)?[sd%]|\{\d+\}")


def load(path):
    def no_dupes(pairs):
        seen = {}
        for k, v in pairs:
            if k in seen:
                raise ValueError(f"key appears twice: {k}")
            seen[k] = v
        return seen
    return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=no_dupes)


def main():
    if not LANG.is_dir():
        print(f"error: {LANG} not found. Run this from the repository root.")
        return 1
    english = load(LANG / "en_us.json")
    errors = 0
    for path in sorted(LANG.glob("*.json")):
        if path.name == "en_us.json":
            continue
        if path.name != path.name.lower() or not re.fullmatch(r"[a-z]{2,3}_[a-z]{2,4}\.json", path.name):
            print(f"{path.name}: error: the name must be a lowercase game locale code such as de_de.json")
            errors += 1
        try:
            data = load(path)
        except (ValueError, OSError) as e:
            print(f"{path.name}: error: {e}")
            errors += 1
            continue
        problems = []
        for key, text in data.items():
            if key not in english:
                problems.append(f"unknown key (not in en_us.json): {key}")
            elif not isinstance(text, str):
                problems.append(f"value is not text: {key}")
            elif sorted(FORMAT.findall(text)) != sorted(FORMAT.findall(english[key])):
                problems.append(f"placeholders differ from English ({', '.join(FORMAT.findall(english[key])) or 'none'}): {key}")
        for p in problems:
            print(f"{path.name}: error: {p}")
        errors += len(problems)
        done = sum(1 for k in data if k in english)
        print(f"{path.name}: {done}/{len(english)} keys translated")
    print("FAILED" if errors else "ok")
    return 1 if errors else 0


sys.exit(main())

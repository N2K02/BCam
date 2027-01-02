#!/usr/bin/env python3
"""Return bounded curated user-facing release bullets; fail instead of dumping commit logs."""
from pathlib import Path
import re
import sys

def validate(raw: bytes, channel: str) -> str:
    if not 0 < len(raw) <= 4096:
        raise ValueError("Release notes must be between 1 and 4096 UTF-8 bytes")
    text = raw.decode("utf-8").strip("\n")
    if channel not in ("Experimental", "Stable"):
        raise ValueError("Unknown release channel")
    sections = re.fullmatch(r"## Experimental\n(.+?)\n\n## Stable\n(.+)", text, re.DOTALL)
    if not sections:
        raise ValueError("Separate Experimental and Stable release notes are required")
    for section in sections.groups():
        lines = section.split("\n")
        if not 3 <= len(lines) <= 8:
            raise ValueError("Use 3–8 user-facing bullets per channel")
        for line in lines:
            if not re.fullmatch(r"- (?:Added|Fixed|Improved|Changed): [^\s\x00-\x1f\x7f][^\x00-\x1f\x7f]{0,219}", line) or line != line.rstrip():
                raise ValueError("Use concise '- Improved: …' bullets without control characters")
        if len(set(lines)) != len(lines):
            raise ValueError("Duplicate release notes")
    return sections.group(1 if channel == "Experimental" else 2)

if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("Usage: release_notes.py RELEASE_NOTES.md Experimental|Stable")
    try:
        with Path(sys.argv[1]).open("rb") as notes:
            print(validate(notes.read(4097), sys.argv[2]))
    except (OSError, ValueError) as exc:
        raise SystemExit(f"Invalid curated release notes: {exc}")

#!/usr/bin/env python3
"""Verify exactly one unique signer certificate SHA-256 for each already verified APK."""
import re
import sys
import unittest
from pathlib import Path

DIGEST_FIELD = "certificate SHA-256 digest:"
PATTERN = re.compile(r"\bSigner.*certificate SHA-256 digest:\s*([0-9a-fA-F]{64})\s*$")

def signer_digest(output):
    digests = set()
    for line in output.splitlines():
        if "Signer" not in line or DIGEST_FIELD not in line:
            continue
        match = PATTERN.search(line)
        if not match:
            raise ValueError("Malformed signer certificate SHA-256 digest")
        digests.add(match.group(1).lower())
    if len(digests) != 1:
        raise ValueError("Expected exactly one unique signer certificate digest")
    return digests.pop()

def verify_pair(app, probe):
    a, b = signer_digest(app), signer_digest(probe)
    if a != b:
        raise ValueError("Target and probe have different signer certificates")
    return a

class ParserTest(unittest.TestCase):
    def test_v3_and_legacy(self):
        d = "a" * 64
        self.assertEqual(d, verify_pair(f"V3.0 Signer: {DIGEST_FIELD} {d}", f"Signer #1 {DIGEST_FIELD} {d.upper()}"))
    def test_multiple_scheme_same_signer(self):
        d = "b" * 64
        self.assertEqual(d, signer_digest(f"V2.0 Signer: {DIGEST_FIELD} {d}\nV3.0 Signer: {DIGEST_FIELD} {d}"))
    def test_missing_ambiguous_and_malformed(self):
        d, e = "a" * 64, "b" * 64
        for bad in ("", f"Signer #1 {DIGEST_FIELD} xyz", f"Signer #1 {DIGEST_FIELD} {d}\nSigner #2 {DIGEST_FIELD} {e}"):
            with self.assertRaises(ValueError):
                signer_digest(bad)
        with self.assertRaises(ValueError):
            verify_pair(f"Signer #1 {DIGEST_FIELD} {d}", f"Signer #1 {DIGEST_FIELD} {e}")

if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        unittest.main(argv=[sys.argv[0]])
    elif len(sys.argv) == 3:
        try:
            print("Verified identical signer certificate SHA-256:", verify_pair(*(Path(x).read_text() for x in sys.argv[1:])))
        except ValueError as exc:
            raise SystemExit(str(exc))
    else:
        raise SystemExit("usage: verify-signer-digests.py APP_CERTS PROBE_CERTS | --self-test")

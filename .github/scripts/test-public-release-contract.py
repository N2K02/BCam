#!/usr/bin/env python3
"""Guard the public release contract without Android builds or credentials."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]

class PublicReleaseContract(unittest.TestCase):
    def test_emulator_validation_is_manual_only(self):
        validation = (ROOT / '.github/workflows/validate-pr.yml').read_text()
        self.assertIn('  workflow_dispatch:', validation)
        self.assertIn("  emulator:\n    # Real-device verification is preferred; opt in to emulator runtime testing manually.\n    if: github.event_name == 'workflow_dispatch'", validation)
        self.assertIn('testDebugUnitTest', validation)
        self.assertIn('android-emulator-runner', validation)

    def test_curated_release_notes_are_bounded_and_shared_by_both_channels(self):
        import subprocess
        import release_notes
        source = (ROOT / "RELEASE_NOTES.md").read_bytes()
        validated = release_notes.validate(source, "Experimental")
        stable = release_notes.validate(source, "Stable")
        self.assertNotEqual(validated, stable)
        self.assertNotIn("## Stable", validated)
        self.assertNotIn("## Experimental", stable)
        self.assertGreaterEqual(len(validated.splitlines()), 3)
        build = (ROOT / ".github/workflows/build.yml").read_text()
        self.assertIn("python3 .github/scripts/release_notes.py RELEASE_NOTES.md", build)
        self.assertIn("What's new", build)
        self.assertNotIn("git log", build)
        result = subprocess.run(["python3", str(ROOT / ".github/scripts/release_notes.py"),
                                 str(ROOT / "RELEASE_NOTES.md"), "Experimental"], capture_output=True, text=True, check=True)
        self.assertEqual(validated, result.stdout.rstrip("\n"))
        for bad in (b"", b"- Fixed: only one", b"- raw commit\n- raw commit\n- raw commit",
                    b"- Fixed: A\n- Improved: B\n- Fixed: A",
                    b"- Fixed: A\n- Improved: B\n- Changed: \x00",
                    b"- Added: " + b"a"*4097,
                    source.replace(b"## Experimental", b"## Unknown"),
                    source.replace(b"## Stable", b"## Experimental"),
                    source.replace(b"- Changed:", b"- ") ):
            with self.assertRaises(ValueError):
                release_notes.validate(bad, "Stable")

    def test_valid_other_channel_cannot_hide_invalid_bullets(self):
        import release_notes
        good = b"- Fixed: A\n- Improved: B\n- Changed: C"
        def both(experimental, stable):
            return b"## Experimental\n"+experimental+b"\n\n## Stable\n"+stable
        for invalid in (b"- Fixed: A", b"- Fixed: A\n- Improved: B\n- Fixed: A",
                        b"- Fixed: A\n- Improved: B\n- Changed: \x00",
                        b"- Fixed: A\n- Improved: B\n- Added: "+b"a"*221,
                        b"\n".join(b"- Fixed: "+str(i).encode() for i in range(9))):
            for a,b in ((good,invalid),(invalid,good)):
                with self.assertRaises(ValueError):
                    release_notes.validate(both(a,b),"Experimental")

    def test_token_free_source(self):
        for p in (ROOT / '.github/workflows').glob('*.yml'):
            source = p.read_text()
            self.assertNotIn('secrets.ANDROID_DISTRIBUTION_TOKEN', source, str(p))
            self.assertNotIn('publish-distribution.sh', source, str(p))
        self.assertFalse((ROOT / '.github/scripts/publish-distribution.sh').exists())

    def test_runtime_uses_public_release_adapter(self):
        build = (ROOT / 'app/build.gradle.kts').read_text()
        versions = re.findall(r'\bimplementation\s*\(\s*"dev\.n2k02:updater:([^"]+)"\s*\)', build)
        self.assertEqual(versions, ["0.1.0-exp-3de2e7f2c331"])
        self.assertIn("e43e422e92539bf870eb2dd0bd4e2c20a121e082e5e4bb79f49e06c5e6b4451f", build)
        self.assertIn("0.1.0-exp-504f687a4a62", build)
        self.assertIn("298842d3409e41eabb88a9b21e39bf59fed641d81588f48f4f8a75f93d39d8ed", build)
        self.assertIn('dependsOn(verifySharedUpdateArtifacts)', build)
        self.assertIn('Triple("networkcore-updater", verifiedNetworkCoreVersion, verifiedNetworkCoreSha256)', build)
        self.assertIn('check(selected.none { it.name == "networkcore" })', build)
        self.assertIn('includeModule("dev.n2k02", "networkcore-updater")', (ROOT / 'settings.gradle.kts').read_text())
        self.assertIn('isTransitive = false', build)
        self.assertIn('debugRuntimeClasspath', build)
        self.assertIn('releaseRuntimeClasspath', build)
        self.assertIn('check(actualSha == expectedSha)', build)
        for p in (ROOT / 'app/src').rglob('*.kt'):
            if '/test/' not in str(p):
                self.assertNotIn('publishedSource = PublishedUpdateSource(', p.read_text(), str(p))

    def test_stable_has_one_automatic_trigger(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        events = re.search(r'(?m)^on:\n((?:[ \t].*\n)+)', build).group(1)
        self.assertEqual(
            set(re.findall(r'(?m)^  (\w+):', events)),
            {'push', 'pull_request', 'workflow_dispatch'},
        )
        self.assertRegex(events, r'(?m)^  push:\n    branches: \[\s*main\s*\]$')
        self.assertRegex(
            events, r'(?m)^    types: \[opened, synchronize, reopened\]$'
        )
        self.assertNotIn('pull_request_target', build)
        self.assertIn(
            "github.event_name != 'pull_request' || "
            "github.event.pull_request.head.repo.full_name == github.repository",
            build,
        )

    def test_dependabot_cannot_enter_signing_lane(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertRegex(build, r"(?m)^permissions:\n  contents: read$")
        self.assertRegex(build, r"(?m)^    permissions:\n      contents: write$")
        condition = re.search(r"(?m)^    if: >-\n((?:^      .*\n)+)", build)
        self.assertIsNotNone(condition)
        self.assertEqual(
            ' '.join(condition.group(1).split()),
            "github.event_name != 'pull_request' || "
            "github.event.pull_request.head.repo.full_name == github.repository && "
            "github.actor != 'dependabot[bot]' && "
            "github.event.pull_request.user.login != 'dependabot[bot]' && "
            "!startsWith(github.event.pull_request.head.ref, 'dependabot/')",
        )
        self.assertIn(
            "- name: Publish signed experimental APK to source PR release\n"
            "        if: github.event_name == 'pull_request'\n",
            build,
        )
        validation = (ROOT / '.github/workflows/validate-pr.yml').read_text()
        self.assertIn('pull_request:', validation)
        self.assertIn('contents: read', validation)
        self.assertNotIn('contents: write', validation)
        self.assertNotIn('SIGNING_PASSPHRASE', validation)
        self.assertNotIn('apksigner', validation)
        for task in ('testDebugUnitTest', 'lintDebug', 'assembleDebug'):
            self.assertIn(task, validation)

    def test_both_channels_keep_real_version_metadata(self):
        workflows = [p.read_text() for p in (ROOT / '.github/workflows').glob('*.yml')]
        publishers = [t for t in workflows if '--notes-file release-notes.md' in t or 'body_path: release-notes.md' in t]
        self.assertTrue(publishers)
        for t in publishers:
            self.assertIn('Version code:', t)
            self.assertIn('--prerelease', t)
            self.assertIn('--latest=false', t)
            self.assertRegex(t, r'(make_latest: true|--latest[)\s])')

if __name__ == '__main__':
    unittest.main()

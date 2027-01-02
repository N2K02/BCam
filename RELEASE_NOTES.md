## Experimental
- Improved: Rust ranks video filters from distinct labels and preserves the existing alphabetical tie order.
- Fixed: Video recognition frame times cannot overflow on corrupted duration metadata.
- Added: Regression coverage for duplicate labels, dark markers and extreme recording durations.

## Stable
- Improved: Recording safety, automatic quality adjustment and file size limits use a more consistent recorder policy.
- Improved: Video recognition processes frames in bounded batches and avoids unnecessary image copies.
- Improved: Recording indicator animation pauses while the screen is off and resumes on wake.
- Changed: Home, settings and floating recording controls adapt to system colors while preserving neutral dark surfaces.
- Fixed: Recording time and storage calculations safely handle extreme values.
- Improved: App update checks, verified APK downloads and neutral update panels with system accents.

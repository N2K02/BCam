## Experimental
- Improved: Lightweight Rust networking and manual-only updater reduce unnecessary networking and installation code in the camera app.
- Improved: Rust video recognition reuses the frame score table and clears only detected classes, preserving stable ranking.
- Improved: Update status cards keep neutral backgrounds when checking, available, current or awaiting installation.
- Improved: Error details use a neutral panel instead of a large colored warning background.
- Improved: Status icons keep meaningful system accents while the text uses readable theme-matched colors.

## Stable
- Improved: Recording safety, automatic quality adjustment and file size limits use a more consistent recorder policy.
- Improved: Video recognition processes frames in bounded batches and avoids unnecessary image copies.
- Improved: Recording indicator animation pauses while the screen is off and resumes on wake.
- Changed: Home, settings and floating recording controls adapt to system colors while preserving neutral dark surfaces.
- Fixed: Recording time and storage calculations safely handle extreme values.
- Improved: App update checks, verified APK downloads and neutral update panels with system accents.

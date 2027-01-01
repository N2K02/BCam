## Experimental
- Changed: Recording safety and automatic quality decisions now run through the Rust recorder engine.
- Improved: Encoder bitrate and file size limits are calculated consistently by the same engine.
- Fixed: Extreme storage and recording time values cannot overflow the recording limits.

## Stable
- Improved: Recording safety, automatic quality adjustment and file size limits use a more consistent recorder policy.
- Improved: Video recognition processes frames in bounded batches and avoids unnecessary image copies.
- Improved: Recording indicator animation pauses while the screen is off and resumes on wake.
- Changed: Home and grouped settings use a neutral charcoal theme with clearer controls.
- Fixed: Recording time and storage calculations safely handle extreme values.
- Improved: App update checks and verified APK downloads.

# Game data manager

- Storage Access Framework tree URI, persisted read grant; no broad storage permission.
- Iterative directory scan, maximum 20,000 entries and depth 64. Truncation and read errors are reported.
- Optional streaming SHA-256 with 64 KiB buffer. No trusted reference manifest is currently available.
- Private atomic JSON report: schema, scan time, file paths/sizes, format hints, hashes where requested, error count, truncation and runtime readiness.
- A previous report is explicitly marked potentially stale on restart.
- Cancel discards the in-progress report; forget releases the selected grant and removes the report.
- Device test: empty directory, synthetic NSO header, unknown files, nested directories, cancellation, app restart, revoke permission, and forget.
- No exact game version detection, archive extraction, decryption or runtime integration.

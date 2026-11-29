# Asian Games 2026 — MLBB

This folder is the archive for the Asian Games 2026 main event only. Qualifiers belong in a separate archive and should not be mixed into these files.

## Files

- `event.csv` — event-level metadata.
- `teams.csv` — participating national teams. Use stable country/team IDs (for example, `kh`, `id`, `my`) rather than club IDs.
- `matches.csv` — match schedule and results, including group stage and playoffs.
- `drafts.csv` — one row per game/map, linked to `match_id`.

## Status

These are starter templates. No match results, participants, schedules, or draft data have been populated yet. This archive is not wired into the application loader or rankings; that requires a separate code change after the data format is agreed and validated.

# Asian Games 2026 — MLBB

This folder is the archive for the Asian Games 2026 main event only. Qualifiers belong in a separate archive and should not be mixed into these files.

## Files

- Event details (name, edition, host, dates, status, points rule) live in `data/national-events/events.csv`, not in this folder.
- `teams.csv` — participating national teams. Use stable country/team IDs (for example, `kh`, `id`, `my`) rather than club IDs.
- `matches.csv` — match schedule and results, including group stage and playoffs.
- `drafts.csv` — one row per game/map, linked to `match_id`.

## Status

The event metadata, 11 national teams, and 17 match records are populated. The National Tournament page reads these CSV files directly through the local web server.

- Standings tab: calculated summary of completed group-stage results (not official group tables; group assignments are not represented in the current match schema).
- Matches tab: group-stage and playoff records.
- Teams tab: participating national teams.
- Drafts and Heroes tabs: populate automatically when game rows are added to `drafts.csv`.
- Qualifiers remain separate from this main-event archive.


These are starter templates. No match results, participants, schedules, or draft data have been populated yet. This archive is not wired into the application loader or rankings; that requires a separate code change after the data format is agreed and validated.

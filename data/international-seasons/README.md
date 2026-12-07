# International tournament data

- Add one row per tournament edition to `data/international-tournaments.csv`.
- Create a folder under `data/international-seasons/` for that edition.
- Copy the three CSV templates from `template/` into the edition folder.
- Use the same CSV columns and value conventions as domestic `data/pro-seasons/` files.
- Keep each competition's `league_id` (the tournament ID) consistent across its team, match, and draft rows.
- For Club ELO continuity, set each participating club's `club_id` to the same stable club identity used by its domestic registration. Leave it blank only when the team is not a club or cannot be reliably linked.
- Add optional bracket JSON under `data/international-brackets/<tournament_id>/<edition>.json` using the existing bracket format.

International matches are included in Club ELO alongside domestic league matches. National teams and national events remain in the separate Nation ELO system.

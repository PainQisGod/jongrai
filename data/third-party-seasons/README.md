# Third-party events

- Add one row per season or edition to `data/third-party-events.csv`.
- Create a folder under `data/third-party-seasons/` (for example `2026-split-2`) and copy the three CSV templates from `template/` into it.
- The files use exactly the same columns as `data/pro-seasons/`: `pro-teams.csv`, `pro-matches.csv` and `pro-drafts.csv`.
- Keep the competition's `league_id` the same on every team, match and draft row.
- Set `club_id` on each team to the club's stable identity (the same one its other registrations use) so its results join one Club ELO rating. Academy rosters are their own clubs: give them their own `club_id`.
- Optional bracket files go in `data/third-party-brackets/<league_id>/<season>.json`, in the usual bracket format.

Third-party matches count toward Club ELO with K 12 per map. A single event can use a different weight through the optional k_factor column (0-64; blank keeps 12).

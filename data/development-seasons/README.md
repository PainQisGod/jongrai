# Development leagues

- Add one row per season or edition to `data/development-leagues.csv`.
- Create a folder under `data/development-seasons/` (for example `2026-split-2`) and copy the three CSV templates from `template/` into it.
- The files use exactly the same columns as `data/pro-seasons/`: `pro-teams.csv`, `pro-matches.csv` and `pro-drafts.csv`.
- Keep the competition's `league_id` the same on every team, match and draft row.
- Set `club_id` on each team to the club's stable identity (the same one its other registrations use) so its results join one Club ELO rating. Academy rosters are their own clubs: give them their own `club_id`.
- Optional bracket files go in `data/development-brackets/<league_id>/<season>.json`, in the usual bracket format.

Development league matches count toward Club ELO with K 8 per map (half the professional weight). Clubs that never play a professional league or international event start at 1400 instead of 1500, so academy teams that mostly play each other cannot drift above the professional field.

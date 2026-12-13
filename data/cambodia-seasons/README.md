# Cambodian events

- Add one row per season or edition to `data/cambodia-events.csv`.
- Create a folder under `data/cambodia-seasons/` (for example `2026-split-2`) and copy the three CSV templates from `template/` into it.
- The files use exactly the same columns as `data/pro-seasons/`: `pro-teams.csv`, `pro-matches.csv` and `pro-drafts.csv`.
- Keep the competition's `league_id` the same on every team, match and draft row.
- Set `club_id` on each team to the club's stable identity (the same one its other registrations use) so its results join one Club ELO rating. Academy rosters are their own clubs: give them their own `club_id`.
- Optional bracket files go in `data/cambodia-brackets/<league_id>/<season>.json`, in the usual bracket format.

Cambodian events are unrated: they get standings, matches, drafts and brackets on the site, but never change a Club ELO rating, even when MPL KH clubs take part. Their drafts stay out of the professional hero statistics.

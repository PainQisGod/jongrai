# Jongrai data reference

Everything the site shows comes from plain files in `data/`. CSV files may contain `#` comment lines and blank lines, and the first other row is the column names. Quote a value that contains a comma.

A malformed row stops the server with `file:line: reason`. Every other problem (a draft naming an unknown hero, a build naming an unknown item, a missing icon, a bracket slot that disagrees with its match) is printed as a warning at startup, and `java -cp out jongrai.SelfCheck` fails on it.

| File type | Picked up by the running server |
|---|---|
| Club competition files | After a restart (or instantly, for matches and drafts saved on the admin page) |
| National event files | On the next page load |
| News articles | On the next page load |

## Contents

- [Heroes and items](#heroes-and-items)
- [Maps](#maps)
- [Club competitions](#club-competitions)
- [Standings](#standings)
- [Club ELO](#club-elo)
- [National tournaments](#national-tournaments)
- [Brackets](#brackets)
- [News](#news)

## Heroes and items

**`heroes.csv`**: `name,role,lane,tier,winrate,banrate,counters,synergies,durability,offense,control,tags,spike,tip,pickrate`

- Dual roles and lanes use `/`, and the first one is the main one. Lists use `;`.
- `counters` are the heroes this hero is good against.
- Rates are percentages. A ban rate of 15% or more counts as a meta ban.
- `spike` is `EARLY`, `MID`, `LATE` or `ALL`.
- `tip` is the English hero tip, as `Section: text | Section: text`. Khmer tips are in `web/lang/hero-tips-km.json`.

**`items.csv`**: `name,slug,tier,cost,stats,passives,availability,categories,icon`

**`hero-builds.csv`**: `hero,order,build,lane,items,emblem,battleSpell,blessing,flex`. A build's cost is the sum of its item prices, worked out at startup.

**`hero-icons.csv`** maps each hero to its icon file in `web/icons/`.

## Maps

- **`maps.csv`**: `map,description`. The seven arena maps and what each one changes.
- **`map-effects.csv`**: `map,match,weight,reason`. Each row lifts or lowers every matching hero on that map.
  - `match` is `trait:<TRAIT>`, `tag:<tag>`, `spike:<EARLY|MID|LATE>` or `lane:<LANE>`.
  - For scale, a counter is worth 3 and a synergy 2.
- **`hero-traits.csv`**: `trait,heroes,meaning`. Which heroes count as STEALTH, AMBUSH, PUSH, OBJECTIVE, MOBILE, WALL, IMMOBILE or LONGRANGE.

The map plan also weighs how heroes have done on each map in pro games (`src/jongrai/MapStats.java`).

## Club competitions

There are five club tiers. Each has a registry file with one row per competition season, a folder of season data, and a folder of brackets.

| Tier | Registry | Season data | Brackets | ELO K per map |
|---|---|---|---|---|
| Professional | `pro-leagues.csv` | `pro-seasons/` | `pro-brackets/` | 16 |
| International | `international-tournaments.csv` | `international-seasons/` | `international-brackets/` | 16 |
| Development | `development-leagues.csv` | `development-seasons/` | `development-brackets/` | 8 |
| Third-party | `third-party-events.csv` | `third-party-seasons/` | `third-party-brackets/` | 12 |
| Cambodian | `cambodia-events.csv` | `cambodia-seasons/` | `cambodia-brackets/` | unrated |

### Registry columns

`league_id,name,region,country,season,year,status,logo,points_rule` (the international file calls the first column `tournament_id`). The development, third-party and Cambodian registries add an optional `k_factor` that overrides the tier's ELO weight.

- One row per league season, newest first. Keep the league's own season name (for example `Season 18`).
- A `league_id` may appear in only one registry.
- `points_rule` is described under [Standings](#standings).

### Season folders

Each folder under `<tier>-seasons/` is one cross-league split (for example `2026-split-2`) and holds the three files below for every competition in that period. Add a new folder for the next split, and the loader combines all folders. Copy the files from the tier's `template/` folder. Each tier's folder also has its own README with tier-specific notes.

**`pro-teams.csv`**: `team_id,league_id,season,name,short_name,logo,founded,city,coach,status,group,club_id`

- `group` is optional and puts the team in a regular-season group (`A`, `B`, …). Grouped seasons show one table per group.
- `club_id` is the club's stable identity across all its registrations, so all its results join one ELO rating. Academy rosters are their own clubs and get their own `club_id`.

**`pro-matches.csv`**: `match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp`, then optional `stage,stage_group`

- `status`: `scheduled`, `live`, `finished`, `forfeit`, `postponed` or `cancelled`. The admin page edits status, scores, teams, `scheduled_time` and `mvp`.
- `scheduled_time` looks like `2026-12-20 - 17:00 ICT`, with the local time and its zone (`ICT`, `WIB`, `PHT`, `CST`, `AST`, …). The home page counts down to it and shows it in the visitor's own time.
- Use `TBD` for a team that is not decided yet.
- Every id includes the season, for example `mdl_id_s14_w1_d1_m1`.

**`pro-drafts.csv`**: `draft_id,match_id,league_id,season,game_number,blue_team_id,red_team_id,blue_bans,red_bans,blue_picks,red_picks,blue_side,winner_team_id,patch,map,duration,mvp`

- `draft_id` is the match id plus `_g<game number>`.
- Picks are listed in lane order: EXP, Jungle, Mid, Roam, Gold.
- Every draft must belong to its match: both teams must be the match's teams. The self-check enforces this.
- The admin page can add, edit and delete drafts one game at a time.

## Standings

Standings are never stored. They are calculated from the finished regular-season and group rows, using the season's `points_rule`.

### Points rule

`points_rule` is a `;`-separated list, for example `win=3;draw=1;loss=0;2-1=2:1;tiebreak=h2h>gd>buchholz`.

- `win=`, `draw=`, `loss=` set the points per series result.
- A score override such as `2-1=2:1` gives the winner 2 and the loser 1 for that exact score.
- Blank means 1 point per series win.

### Tiebreaks

Teams level on points are separated by `tiebreak=`, a priority list joined with `>`:

| Criterion | Meaning |
|---|---|
| `wins` | Series won |
| `md` | Series won minus series lost |
| `gd` | Game difference |
| `gf` | Games won |
| `h2h` | Points in the series between the tied teams only |
| `h2hgd` | Game difference in those series |
| `buchholz` | Sum of the final points of every opponent played (Swiss formats) |
| `buchholzwr` | Buchholz over win rates: each opponent counts once, as its share of series won |
| `name` | Alphabetical, always last |

Teams still level move on to the next criterion, and `h2h`/`h2hgd` are recomputed over the teams tied at that moment. Criteria you leave out follow in the order `wins>gd>gf`, then `name`.

### Stages

A season can have more than one standings table. Give the matches of an extra stage (a Last Chance round robin, a second group round) a name in the `stage` column, and optionally a group in `stage_group`.

- Matches with no stage form the main table (split by each team's `group`).
- Each named stage becomes its own table of only the teams that play in it, starting from zero, with the same points rule. It is split into `stage_group` tables if those are set.
- The Standings tab shows a pill per stage, and the Matches tab lists each stage in its own section.
- Playoff matches leave `stage` blank.

## Club ELO

Ratings are per map, weighted by the competition's K (see the tier table above). Clubs that never play a professional league or international event start at 1400, everyone else at 1500. Cambodian events are unrated: they show on the site but never change a rating, and their drafts stay out of the hero meta. The ELO page's League column shows each club's own leagues, and international events only when a club has no league of its own.

## National tournaments

Nation ELO (`/league/elo/nation`) rates national teams across all events, linked by country code.

**`national-events/events.csv`** holds every event's details:
`event_id,event_group,event_name,edition,host,start_date,end_date,status,data_path,logo,points_rule`

Each event's folder (`data_path`, for example `iesf/2026-men`) holds:

| File | Columns |
|---|---|
| `teams.csv` | `team_id,event_id,country_code,country_name,team_name,coach,status,group` |
| `matches.csv` | Same as `pro-matches.csv`, with the event id as `league_id` |
| `drafts.csv` | Same as `pro-drafts.csv` |
| `brackets.json` | Optional, in the usual bracket format |

- National events run on the same pages and endpoints as club competitions, with the event group as the league and the edition as the season (for example `league=iesf&season=2025 (Men)`). So every feature works the same way.
- National teams show their country flag (from `web/flags/`, by `country_code`) where club teams show a logo.
- A problem in one event's folder is reported for that event alone, in the startup warnings and on its page.
- `points_rule` works as for clubs. Blank means 1 point per series win.

## Brackets

Brackets are optional JSON files that link existing matches into rounds. They never store scores or teams: those come from the matches.

- Club competitions: `data/<tier>-brackets/<league_id>/<season>.json`
- National events: `brackets.json` in the event folder

Each slot is written on one line: `{ "type": "team", "id": "idn" }` for a team that enters there, or `{ "type": "winner", "match_id": "..." }` / `"loser"` for a slot fed by an earlier match. Winner slots are what draw the connector lines. The self-check confirms every slot matches the teams that actually played.

The full format is in [tournament-brackets.md](tournament-brackets.md), and the schema is `data/brackets/brackets.schema.json`.

## News

One text file per article in `data/news/`. Copy `_TEMPLATE.txt` (files starting with `_` are not published). The header holds `title`, `title_km`, `type` (`patch`, `skin`, `event`, `esports` or `news`), `date` (Cambodia time, optionally with `HH:MM`), `ends`, `heroes`, `tags`, `image`, `credit`, `summary`, `summary_km` and `author`, followed by the article body in English and Khmer. Pictures go in `web/news/`. An article dated in the future appears at that time.

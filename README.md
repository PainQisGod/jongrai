# Project Jongrai

An MLBB (Mobile Legends: Bang Bang) draft helper. Pick and ban for both sides and Jongrai suggests the next move, scores the draft, and reads it against the map you play on. It also tracks the pro leagues of Southeast Asia game by game, shows hero stats, items and builds, and has an optional AI coach that comments on the finished draft. The whole site works in **English and Khmer (ខ្មែរ)**.

> Fan-made, non-commercial project. Not affiliated with or endorsed by Moonton. Game names and artwork belong to their owners.

Hero data is from **patch 2.2.23**.

## Features

- **Draft board**: blue and red sides with 5 picks and 5 bans each, in the official ban/pick order (or picks only). Undo, hold-to-reset, lane changes per pick, an optional **50-second timer** per step (a step that runs out is left blank), and background music.
- **Pick and ban suggestions** from counters, synergies, lane coverage, win rate, ban rate and the chosen map.
- **Map plan**: pick one of the seven arena maps and the board explains what that map changes, then lists heroes to **pick**, to **ban** and to **avoid** on it. It weighs each map's mechanic (more bushes favour ambushers, Golden Turret favours pushers, and so on) together with how heroes have done on that map in pro games.
- **Draft analysis**: Edge breakdown (counters, meta power, synergy, lockdown, coordination), the Lotus profile (nine axes, blue against red) and a coordination check per lane.
- **Pro League**: MPL Cambodia, MPL Philippines, MPL Malaysia, MPL Indonesia and MSL Myanmar, with a league bar and a season bar. Each season has standings, every match by round (regular season, play-ins, upper and lower bracket, grand final), and every game's draft with map, duration and MVP. The tracked seasons hold 418 series and 1,093 drafted games.
- **Hero Statistics**: all 133 heroes with tier, rates, ratings, matchups and Jongrai's tips, plus a page for each hero.
- **Items and builds**: 104 shop items and 5 curated builds per hero.
- **English / Khmer**: switch with the flags in the top bar. The choice is remembered on that browser.
- **Jongrai's Wisdom**: an AI coach that reads the finished draft, in English or Khmer (optional, needs an API key).
- **Google sign-in** (optional) with admin accounts.
- **Console mode**: the same engine from the command line.

- **Standings stages**: a season or national event can have more than one standings table. Give the matches of an extra stage (for example a single round-robin Last Chance qualifier, or a second group round) a name in the optional `stage` column of `pro-matches.csv` (or a national event's `matches.csv`), and optionally a group in the column after it, `stage_group`. Matches without a stage keep forming the main table (regular season or groups, split by each team's `group`); each named stage becomes its own table of just the teams that play in it, starting from zero, with the same `points_rule`, split into its `stage_group` tables when the matches have them. The Standings tab shows pills to switch between stages and the Matches tab lists each stage in its own section, on every league, tournament and national page. Playoff matches leave `stage` blank.
- **Club competition tiers**: besides professional leagues (`pro-leagues.csv`, `pro-seasons/`) and international events (`international-tournaments.csv`, `international-seasons/`), Jongrai tracks development leagues (`development-leagues.csv`, `development-seasons/`), third-party events (`third-party-events.csv`, `third-party-seasons/`) and Cambodian events (`cambodia-events.csv`, `cambodia-seasons/`). All five use the same team, match and draft columns, each has its own League sub-tab, and brackets go in `data/<tier>-brackets/<league_id>/<season>.json`. A `league_id` may appear in only one registry. Club ELO weights them by K per map: 16 professional and international, 12 third-party, 8 development; a registry row can set its own K in the optional `k_factor` column. Clubs that never play a professional league or international event start at 1400 instead of 1500. Cambodian events are unrated: they are shown on the site but never change a rating, and their drafts stay out of the hero meta. See the README in each `*-seasons/` folder.
- **National tournaments**: every event's details (name, edition, host, dates, status, folder, logo, points rule) live in one place, `data/national-events/events.csv`; each event's folder holds only its `teams.csv`, `matches.csv`, `drafts.csv` and optional `brackets.json`. Country teams remain event-specific; national `matches.csv` and `drafts.csv` use the exact same column layouts as `pro-matches.csv` and `pro-drafts.csv`. Every national file starts with a column-name row (`event_id,...` in `events.csv`, `team_id,event_id,country_code,country_name,team_name,coach,status,group` in `teams.csv`). The server reads all of it (`NationalRepository`) and serves national events through the same endpoints as club competitions (`/api/teams`, `/api/matches`, `/api/drafts`, `/api/standings`, `/bracket-data/national/...`), with the event group as the league and the edition as the season (for example `league=iesf&season=2025 (Men)`); `/api/national-competitions` lists them in the club competition shape. The National Tournament page therefore runs on the same page script (`league.js`) as League, International, Development, Third-Party and Cambodia, so every feature (opening a match's draft, stage tables, brackets, hero statistics) works the same way. National teams show their country flag where club teams show a logo. The home page reads `/api/national-feed`. Edited national files show up on the next page load without a restart. A problem in one event's folder (a duplicate match id, a bad team row) is reported for that event alone, in the startup warnings and on its page; a game length that cannot be read is left blank and listed in the warnings. National matches appear in the home page's live, upcoming and results feed, and link to `/nation?league=<event_group>&season=<edition>&match=<match_id>` (`/nation?event=<event_id>` links still work). Each event in `data/national-events/events.csv` has its own optional `points_rule`, using the same syntax as `pro-leagues.csv` (`win=3`, `draw=1`, `loss=0`, or score overrides such as `2-1=2:1`, plus `tiebreak=`, below). Blank defaults to 1 point per series win. Group standings apply that rule and show W/L/D, GF/GA/GD and points. National team flags are bundled locally in `web/flags/` and shown in standings, match cards and team cards.

## Quick start

Requires **Java 17 or newer**. Run everything from the project folder (the one that contains `src` and `data`).

PowerShell:

```powershell
.\build.ps1
java -cp out jongrai.WebServer
```

macOS / Linux:

```bash
./build.sh
java -cp out jongrai.WebServer
```

Then open **http://localhost:8080**. Use `java -cp out jongrai.WebServer 9000` for another port.

The build scripts compile `src/` into `out/` with `-Xlint:all -Werror`, so any compiler warning fails the build. Re-run one whenever you change the Java code. Editing only the CSV files in `data/` needs a server restart; editing `web/` needs only a browser refresh.

To start the server from another folder, point it at the project: `java -Djongrai.home=/path/to/jongrai -cp /path/to/jongrai/out jongrai.WebServer`.

Check that the data and the core rules still hold with `java -cp out jongrai.SelfCheck`. It checks league standings, draft ids, map data, Khmer translation coverage and more. CI runs the build and this check on every push.

For OBS, add the page as a **Browser Source**.

## Share it online (Cloudflare Tunnel)

Cloudflare Tunnel gives the server running on your PC a public `https://` address, for free and without opening any ports on your router. The site is online only while your PC, the server and the tunnel are all running.

**One-time install** (PowerShell, then close and reopen the terminal):

```powershell
winget install --id Cloudflare.cloudflared
```

**Each time you want to share:**

1. Start Jongrai as usual in one terminal:
   ```powershell
   cd D:\Project\jongrai
   java -cp out jongrai.WebServer
   ```
2. In a **second** terminal, start the tunnel:
   ```powershell
   cloudflared tunnel --url http://localhost:8080 --http-host-header localhost:8080
   ```
3. After a few seconds it prints a box with an address like `https://some-random-words.trycloudflare.com`. That is the public link. Open it on your phone with mobile data to check it works from outside your Wi-Fi.

Keep both windows open. Closing either one takes the site offline.

**Good to know:**

- **Keep `--http-host-header localhost:8080`.** The server only answers requests addressed to `localhost` (so other websites cannot reach it through your browser). Without that option every visitor gets "Misdirected request".
- **The address changes every time** you start the tunnel. A fixed address (like `jongrai.yourname.com`) needs a free Cloudflare account and your own domain: see Cloudflare's guide to named tunnels.
- **Updating while it is live:** restart only the server window; the tunnel and its link stay the same, and the site is back in a few seconds. Anyone halfway through a draft loses their board.
  - News articles and their pictures, and everything in `web/`: no restart, visitors just refresh.
  - Data CSVs and new pick animations: restart the server.
  - Java code: `.\build.ps1`, then restart the server.
- **AI coach:** it has no limit per visitor, so a stranger could spend your API credit. Share without a key in `ai-config.txt`, or set a spending limit with your AI provider first.
- **Google sign-in** does not work on a `trycloudflare.com` address, because Google only accepts the addresses registered in your OAuth client. Everything else works normally.
- Account-less tunnels have no uptime guarantee. They are meant for trying things out and sharing with friends.

## Secrets: never commit them

Two files hold private keys and are listed in `.gitignore`:

| File | What it holds | Template |
|---|---|---|
| `ai-config.txt` | the AI coach's API key | `ai-config.example.txt` |
| `auth-config.txt` | the Google sign-in client secret | `auth-config.example.txt` |

Run `git status` before every commit and make sure neither file is listed. Environment variables with the same names override both files.

## AI coach (optional)

The coach only speaks once both sides have all 5 picks. Without a key, the panel simply says the coach is off.

1. Copy the example file: `copy ai-config.example.txt ai-config.txt`
2. Open `ai-config.txt` and fill in `JONGRAI_AI_KEY` (and the model and base URL if you don't use DeepSeek).
3. Start the server. The banner should say `AI coach ON`.

`JONGRAI_AI_BASE_URL` can point at any OpenAI-compatible service:

| Service | Base URL | Notes |
|---|---|---|
| OpenAI | `https://api.openai.com/v1` | needs billing credit |
| DeepSeek | `https://api.deepseek.com/v1` | e.g. `deepseek-v4-flash` |
| Groq | `https://api.groq.com/openai/v1` | free tier |
| OpenRouter | `https://openrouter.ai/api/v1` | |
| Ollama | `http://localhost:11434/v1` | local, no key needed |

The coach is told which map is chosen and what it changes. In Khmer mode it answers in Khmer using the glossary in `web/lang/km.json`. Results are cached per draft, so reloading the page does not call the API again.

## Google sign-in (optional)

1. Copy the example file: `copy auth-config.example.txt auth-config.txt`
2. Create an OAuth client (type: Web application) in Google Cloud Console and add `<your site>/auth/callback` as a redirect URI.
3. Fill in the client id and secret, and list admin emails in `JONGRAI_ADMIN_EMAILS`.

With no client id and secret the site runs without sign-in. Signing in never makes anyone an admin on its own.

## Admin page: match results

`/admin` lets an admin set a match's status (scheduled, live, finished, forfeit, postponed, cancelled), score, teams, time and MVP. Each save changes only that match's row in its `pro-matches.csv` or national `matches.csv`, and the site shows it straight away. Impossible results (a BO3 ending 3-2, a finished match with no winner, a team that is not in the season) are refused.

Who can use it:

- **With Google sign-in set up:** only the emails in `JONGRAI_ADMIN_EMAILS`.
- **Without sign-in, on your own PC:** anyone at `http://localhost:8080/admin` (the server only listens to this computer then).
- **Without sign-in on a host such as Render:** nobody. Set up sign-in first.

Where saves go:

- **No GitHub token (your PC):** into the data files. Push them yourself as usual.
- **With a GitHub token (Render):** the change is committed to GitHub too, so it survives Render restarting or sleeping. Every two minutes the hosted server also re-reads the match files from GitHub when the branch has moved, so a restart never brings back an old score. Set these on Render only, never on your PC (the sync would overwrite unpushed local edits):

| Variable | Value |
|---|---|
| `JONGRAI_GITHUB_TOKEN` | A fine-grained token with access to this repository only and **Contents: Read and write** |
| `JONGRAI_GITHUB_REPO` | `PainQisGod/jongrai` (the default) |
| `JONGRAI_GITHUB_BRANCH` | `main` (the default) |

Each admin save is a commit, so run `git pull` before editing match files on your PC. To stop those commits from redeploying Render (which signs everyone out), add these to Render's **Build Filters → Ignored Paths**: `data/*-seasons/*/pro-matches.csv` and `data/national-events/**/matches.csv`.

## Pages

| Path | File | What it is |
|---|---|---|
| `/` | `web/home.html` | Home page and meta snapshot |
| `/draft` | `web/draft.html` | The draft board |
| `/league` | `web/pro-league.html` | Pro league standings, matches and drafts |
| `/heroes` | `web/hero-statistics.html` | All heroes, or one hero at `/heroes/<slug>` |
| `/items` | `web/items.html` | All items, or one item at `/items/<slug>` |
| `/about` | `web/about.html` | Data sources and credits |
| `/admin` | `web/admin.html` | Match results editor for admins (not linked in the menu) |

Shared styling lives in `web/kit.css` (the "Dusk at the Temple" design) plus `web/pages.css` for Items, Pro League, About and 404. The shared scripts are `web/app.js` (data loading and the language system) and `web/kit.js` (top bar and language switch). Each page keeps its own styles in `web/css/<page>.css` and its script in `web/js/<page>.js`. Hero, item and map icons go in `web/icons/` (served at `/icons/`), full-size artwork such as the home page background in `web/art/` (`/art/`), team logos in `web/teams/`, league logos in `web/league/`.

## Languages

English is written straight into the pages. Khmer lives in `web/lang/km.json`:

- Elements carry `data-i18n` (text), `data-i18n-html`, `data-i18n-title`, `data-i18n-label` or `data-i18n-ph` (placeholder) with a key; scripts call `t(key, english)`.
- `_glossary` in `km.json` fixes the game terms (Hero = តួអង្គ, Pick = ការជ្រើសរើស, Ban = ការបិទ, HP = ឈាម, …). Draft, Meta, Patch, Lane and Play-in stay in English, and sentences end with ។.
- Khmer hero tips are in `web/lang/hero-tips-km.json`.

SelfCheck fails if any key used in the pages, map description or map effect has no Khmer string.

## Data files

All plain CSV with `#` comment lines, so you can edit them freely. A malformed row stops the server with `file:line: reason`, and on startup the server prints a warning for every other problem it finds (a build naming an unknown item, a missing icon, a draft naming an unknown hero, …).

**Heroes and items**

- `heroes.csv`: `name,role,lane,tier,winrate,banrate,counters,synergies,durability,offense,control,tags,spike,tip,pickrate`
  - Dual roles and lanes use `/` (first one is the main). Lists use `;`.
  - `counters` are the heroes this hero is good against. Rates are percentages; a ban rate of 15% or more counts as a meta ban.
  - `spike` is `EARLY`, `MID`, `LATE` or `ALL`. `tip` is the English hero tip as `Section: text | Section: text`; quote it if it contains a comma.
- `items.csv`: `name,slug,tier,cost,stats,passives,availability,categories,icon`
- `hero-builds.csv`: `hero,order,build,lane,items,emblem,battleSpell,blessing,flex`. A build's cost is the sum of its item prices, worked out at startup.
- `hero-icons.csv` maps each hero to its icon file.

**Maps**

- `maps.csv`: `map,description`, the seven arena maps and what each one changes.
- `map-effects.csv`: `map,match,weight,reason`. Each row lifts or lowers every matching hero on that map. `match` is `trait:<TRAIT>`, `tag:<tag>`, `spike:<EARLY|MID|LATE>` or `lane:<LANE>`. For scale, a counter is worth 3 and a synergy 2.
- `hero-traits.csv`: `trait,heroes,meaning`, which heroes count as STEALTH, AMBUSH, PUSH, OBJECTIVE, MOBILE, WALL, IMMOBILE or LONGRANGE.

**Pro leagues**

- `pro-leagues.csv`: `league_id,name,region,country,season,year,status,logo,points_rule`, one row per league season (newest first). The league's own season name (for example, `Season 18`) stays unchanged.
- `pro-seasons/<year>-split-<n>/pro-teams.csv`: `team_id,league_id,season,name,short_name,logo,founded,city,coach,status,group`
- `pro-seasons/<year>-split-<n>/pro-matches.csv`: `match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp`
- `pro-seasons/<year>-split-<n>/pro-drafts.csv`: `draft_id,match_id,league_id,season,game_number,blue_team_id,red_team_id,blue_bans,red_bans,blue_picks,red_picks,blue_side,winner_team_id,patch,map,duration,mvp`
  - Each folder is one cross-league split (for example, `2026-split-2`) and contains the three CSVs for every league tracked in that period. Add a new folder for the next split; the loader combines all folders automatically. Keep each row's league-specific `season` value and existing IDs unchanged.
  - `group` is optional and assigns a team to a regular-season group (for example, `A` or `B`). Grouped seasons show one standings table per group; leave it blank for leagues with one table.\n  - `draft_id` is the match id plus `_g<game number>`, and every id includes the season.
  - Picks are listed in lane order: EXP, Jungle, Mid, Roam, Gold.

Standings are not stored: they are calculated from the finished `regular` rows in each split folder's `pro-matches.csv`, using each league season's `points_rule` in `pro-leagues.csv` (for example, MTC Season 8 awards 3 points for a 2-0 win and 2 points for a 2-1 win). Restart the server after changing league data.

Teams level on points are separated by the season's optional `tiebreak=` setting in `points_rule`, a priority list joined with `>`, for example `win=3;tiebreak=h2h>gd>buchholz`. Criteria: `wins` (series won), `md` (series won minus series lost), `gd` (game difference), `gf` (games won), `h2h` (points in the series between the tied teams only), `h2hgd` (game difference in those series), `buchholz` (the sum of the final points of every opponent a team has played, for Swiss formats), `buchholzwr` (Buchholz over win rates: each different opponent counts once, as its share of series won, so a rematch does not count twice and uneven numbers of series are not penalised) and `name` (alphabetical, always last). Teams still level after a criterion move on to the next one, and `h2h`/`h2hgd` are computed over the teams that are tied at that moment. Criteria you do not list follow in the order `wins>gd>gf`, then `name`; with no `tiebreak=` the order is `wins>gd>gf>name`, as before.

## Console commands

```powershell
java -cp out jongrai.Main
```

```
pick <blue|red> <hero>     ban <blue|red> <hero>
suggest <blue|red>         top 3 picks for that side
suggestbans <blue|red>     top 5 bans for that side
show                       both teams
hero <name>                strong against / weak against / synergies
heroes [role|lane]         list heroes, e.g. "heroes jungle"
help, quit
```

## Project layout

```
src/jongrai/   Java source (engine, analyzer, map stats and effects, pro leagues, web server, AI coach, sign-in, SelfCheck)
web/           pages, kit.css, pages.css, app.js, kit.js, css/, js/, lang/, icons/, art/, teams/, league/, video/
data/          heroes, items, builds, icons, maps, map effects, hero traits, pro-leagues.csv, pro-seasons/
docs/          readable overview of every hero's counters and synergies
```

## Tuning

- Suggestion bonuses and penalties: the top of `src/jongrai/SuggestionEngine.java`.
- Draft edge category weights: the top of `src/jongrai/DraftAnalyzer.java`.
- How much the pro record on a map counts: the top of `src/jongrai/MapStats.java`.
- How much each map mechanic counts: the `weight` column of `data/map-effects.csv`.

## Data sources and credits

- Official hero relations (counters, synergies) and hero ratings: Moonton's in-game data, via [p3hndrx/MLBB-API](https://github.com/p3hndrx/MLBB-API) (MIT license).
- Early / mid / late power spikes: [Amirul-Hakimi/MLBB-DRAFT-ANALYSIS](https://github.com/Amirul-Hakimi/MLBB-DRAFT-ANALYSIS) (ISC license). This is one author's judgement, not official data.
- Tiers: November 2026 lane tier lists, mapped to S-D (each hero keeps its best lane).
- Win, pick and ban rates: official [mobilelegends.com/rank](https://www.mobilelegends.com/rank), Past 30 days, all ranks (2026-11-12).
- Item data and hero builds: [mlbbhub.com](https://mlbbhub.com), reviewed against patch 2.2.16 on 2026-10-01.
- Pro league results and drafts: official league broadcasts and sites (including mplcambodia.com) and [Liquipedia](https://liquipedia.net/mobilelegends), entered and checked by hand.
- Map descriptions, map effects, hero traits, hero tips and the Khmer translation: written for this project.
- Hero, item and map artwork belongs to Moonton.
- Full third-party license notices are in [NOTICE](NOTICE).

## Roadmap

- Khmer for the Items and About pages
- More hero tips in English and Khmer
- Older seasons, with the hero icons of their time
- More admin tools (teams, drafts, brackets) and per-user hero pools
- Head-to-head matchup win rates to weight counters by strength

## License

The code is released under the [MIT License](LICENSE).

That covers this project's own code and writing only. Hero, item and map names and artwork belong to Moonton, and the third-party data keeps its own license (see [NOTICE](NOTICE)).

# Project Jongrai

An MLBB (Mobile Legends: Bang Bang) draft helper and pro scene tracker, in **English and Khmer (ខ្មែរ)**.

Pick and ban for both sides and Jongrai suggests the next move, scores the draft and reads it against the map. It also follows the pro, international, development and national competitions game by game, with standings, brackets, drafts, ELO ratings, hero stats, items and builds.

**Live site:** https://jongrai.onrender.com

> Fan-made, non-commercial project. Not affiliated with or endorsed by Moonton. Game names and artwork belong to their owners.

Hero data is from **patch 2.2.38** (Season 43).

## What's inside

**Draft board** (`/draft`)
- Blue and red sides, 5 picks and 5 bans each, in the official ban/pick order (or picks only). Undo, hold-to-reset, lane swaps, an optional 50-second timer per step, and background music.
- Pick and ban suggestions from counters, synergies, lane coverage, win, pick and ban rates, and the chosen map.
- A plan for each of the seven arena maps: what the map changes, and which heroes to pick, ban or avoid on it.
- Draft analysis: the Edge breakdown, the nine-axis Lotus profile, and a coordination check per lane.
- **Jongrai's Wisdom**, an optional AI coach that comments on the finished draft (needs an API key).

**Competitions** (`/league`)
- Five club tiers, each in its own tab: professional leagues (MPL Cambodia, Philippines, Indonesia, Malaysia, Singapore, MENA, MSL Myanmar, MTC Türkiye and more), international events (M World Championship, MCC, MCT, China Masters), development leagues (MDL), third-party events and Cambodian events.
- National tournaments: IESF, Esports Nations Cup, Asian Games, SEA Games and the China-ASEAN Esports Competition.
- Every competition gets the same page: standings (with groups and extra stages), matches by round, every game's draft with map, duration and MVP, team cards, hero stats and a bracket.
- Club ELO and nation ELO rankings.
- A home page with live, upcoming and recent matches, and a news feed.

**Heroes and items** (`/heroes`, `/items`)
- All 134 heroes with tier, rates, ratings, matchups, tips and a page per hero.
- 104 shop items and 5 curated builds per hero.

**Admin page** (`/admin`)
- Set a match's status, score, teams, time and MVP from the browser, including live scores on match day, and add, edit or delete each game's draft. See [Admin page](#admin-page) below.

## Run it on your PC

Requires **Java 17 or newer**. Run everything from the project folder.

```powershell
.\build.ps1                    # Windows (macOS / Linux: ./build.sh)
java -cp out jongrai.WebServer
```

Open **http://localhost:8080**. For another port: `java -cp out jongrai.WebServer 9000`.

| You changed | What to do |
|---|---|
| Java code (`src/`) | `.\build.ps1`, then restart the server |
| Club data CSVs | Restart the server |
| National event files, news articles, anything in `web/` | Nothing, just refresh the page |

The build uses `-Xlint:all -Werror`, so any compiler warning fails it. Before every push, run the self-check, which tests the data and the core rules (standings, draft ids, brackets, map data, Khmer coverage, the admin editor and more):

```powershell
java -cp out jongrai.SelfCheck
```

GitHub Actions runs the build, the self-check and a secret scan on every push. For OBS, add the page as a **Browser Source**.

There is also a console version of the draft engine: `java -cp out jongrai.Main` (type `help` for its commands).

## Updating the data

Everything is plain CSV (and JSON for brackets) in `data/`. A malformed row stops the server with `file:line: reason`, and startup prints a warning for every other problem it finds.

- **Match results and drafts on match day:** use the admin page. It saves straight to GitHub.
- **Everything else** (new teams, drafts, seasons, brackets, news): edit the files on your PC and push. Render redeploys within a few minutes.
- **Run `git pull` before editing match or draft files on your PC**, because admin saves commit to GitHub.

The full description of every file, column and rule (standings, tiebreaks, stages, ELO, national events, news) is in **[docs/data.md](docs/data.md)**. The bracket format is in [docs/tournament-brackets.md](docs/tournament-brackets.md).

## Hosting

The live site runs on **Render's free plan** from the `Dockerfile`, and redeploys on every push to `main`. A free service sleeps after 15 minutes with no visitors, and the first visit after that takes about a minute. Setup steps are in **[docs/deploy.md](docs/deploy.md)**.

## Settings

The server reads these environment variables. On your PC, the AI coach and Google sign-in settings can also go in `ai-config.txt` and `auth-config.txt` (copy the `.example.txt` files). Environment variables override the files.

| Variable | What it does |
|---|---|
| `PORT` | Port to listen on. When set (as Render does), the server also listens on every address instead of only this computer. |
| `JONGRAI_PUBLIC_URL` | The site's public address, for example `https://jongrai.onrender.com`. Requests for any other hostname are refused. |
| `JONGRAI_BIND` | Force the listening address (rarely needed). |
| `JONGRAI_AI_KEY`, `JONGRAI_AI_MODEL`, `JONGRAI_AI_BASE_URL` | AI coach. Any OpenAI-compatible service works, for example DeepSeek (`https://api.deepseek.com/v1`), OpenAI, Groq, OpenRouter, or Ollama on your PC. |
| `JONGRAI_GOOGLE_CLIENT_ID`, `JONGRAI_GOOGLE_CLIENT_SECRET` | Google sign-in. |
| `JONGRAI_ADMIN_EMAILS` | Comma-separated emails that may use the admin page. |
| `JONGRAI_GITHUB_TOKEN` | Lets admin saves commit to GitHub. **Set it on Render only.** |
| `JONGRAI_GITHUB_REPO`, `JONGRAI_GITHUB_BRANCH` | Where admin saves go. Defaults: `PainQisGod/jongrai`, `main`. |

**Never commit secrets.** `ai-config.txt` and `auth-config.txt` are in `.gitignore` and `.dockerignore`. Run `git status` before committing and make sure neither is listed.

The AI coach has no per-visitor limit, so set a spending limit with your AI provider.

## Admin page

`/admin` is not linked in the menu. Pick a competition, change a match, and press Save. Each save changes only that match's row, the site shows it immediately, and impossible results are refused (a BO3 ending 3-2, a finished match with no winner, a team that is not in the season).

| Where | Who can use it | Where saves go |
|---|---|---|
| Your PC, no sign-in set up | Anyone on this computer | The CSV files. Push them yourself. |
| Render, with sign-in | Only `JONGRAI_ADMIN_EMAILS` | GitHub, as a commit. The admin email is left out because the repo is public. |
| Render, without sign-in | Nobody | — |

**Drafts:** each match card has a **Drafts** button that lists the match's games, with an editor to add, change or delete one. Type or pick heroes (their icons show as you type), with picks in lane order EXP, Jungle, Mid, Roam, Gold, then set the winner, map, duration, MVP and patch. To copy a game from the draft bot, paste its exported row into the paste box and the form fills itself. During a game you can leave the winner as **Not decided yet** and save with picks still missing; once a winner is set, both sides need all 5 picks. Drafts are refused if a hero is not on the roster, appears twice, or the sides are not the match's two teams. A game without a winner shows as "In progress" and stays out of the map statistics until it has one. Deleting needs a second click.

Every two minutes the hosted server re-reads the match and draft files from GitHub if the branch has moved, so a restart or sleep never brings back an old score or draft.

## Privacy

There is no database and no user tracking. Google sign-in gives the server your name, email and picture, kept in memory only while you are signed in. Draft boards also live only in memory. Settings such as language, map and timer are saved in your own browser. The AI coach receives the heroes in the draft, nothing about you.

## Project layout

```
src/jongrai/     Java server: draft engine, analyzer, competitions, standings, ELO, brackets,
                 news, AI coach, sign-in, admin editor, SelfCheck
web/             pages (*.html), shared kit.css, pages.css, app.js, kit.js
  css/, js/      one stylesheet and one script per page
  lang/          km.json (Khmer strings and glossary), hero-tips-km.json
  icons/ art/    hero, item and map icons; large artwork
  teams/ league/ flags/ news/ video/   logos, country flags, news pictures, pick animations
data/            heroes, items, builds, maps, competitions, national events, brackets, news
docs/            data reference, deploy guide, bracket format, hero counters overview
Dockerfile       how Render builds and runs the site
```

**Pages:**

| Path | Page |
|---|---|
| `/` | Home: live and upcoming matches, results, news, meta snapshot |
| `/draft` | Draft board |
| `/league` | Professional leagues. Sub-tabs: `/league/international`, `/league/development`, `/league/third-party`, `/league/cambodia`, `/league/nation` |
| `/league/elo`, `/league/elo/nation` | Club and nation ELO |
| `/heroes`, `/heroes/<slug>` | Hero statistics |
| `/items`, `/items/<slug>` | Items and builds |
| `/news` | News |
| `/about` | Data sources and credits |
| `/admin` | Admin editor for match results and drafts |

All competition pages share `web/js/league.js`, so a feature added there appears everywhere. The design system ("Dusk at the Temple") is `web/kit.css`.

## Khmer

English is written straight into the pages. Khmer lives in `web/lang/km.json`: elements carry `data-i18n` keys and scripts call `t(key, english)`. The `_glossary` fixes the game terms (Hero = តួអង្គ, Pick = ការជ្រើសរើស, Ban = ការបិទ, …). Draft, Meta, Patch, Lane and Play-in stay in English, and sentences end with ។. The self-check fails if a key has no Khmer string.

## Tuning

- Suggestion bonuses and penalties: top of `src/jongrai/SuggestionEngine.java`
- Draft edge weights: top of `src/jongrai/DraftAnalyzer.java`
- How much pro results on a map count: top of `src/jongrai/MapStats.java`
- Map mechanics: the `weight` column of `data/map-effects.csv`

## Data sources and credits

- Hero relations and ratings: Moonton's in-game data via [p3hndrx/MLBB-API](https://github.com/p3hndrx/MLBB-API) (MIT).
- Power spikes: [Amirul-Hakimi/MLBB-DRAFT-ANALYSIS](https://github.com/Amirul-Hakimi/MLBB-DRAFT-ANALYSIS) (ISC), one author's judgement.
- Win, pick and ban rates: [mobilelegends.com/rank](https://www.mobilelegends.com/rank), past 30 days, all ranks (2026-12-16).
- Tiers: November 2026 lane tier lists, mapped to S-D.
- Items and builds: [mlbbhub.com](https://mlbbhub.com), reviewed against patch 2.2.16.
- Match results and drafts: official league broadcasts and sites, and [Liquipedia](https://liquipedia.net/mobilelegends) (CC-BY-SA 3.0), entered and checked by hand.
- Map descriptions, map effects, hero traits, hero tips, news and the Khmer translation: written for this project.
- Game assets: Mobile Legends: Bang Bang © Moonton.

Full third-party notices are in [NOTICE](NOTICE).

## Roadmap

- Khmer for the Items and About pages
- More hero tips in English and Khmer
- Older seasons, with the hero icons of their time
- More admin tools (teams, brackets) and per-user hero pools
- Head-to-head matchup win rates to weight counters by strength
- Sponsors in the footer

## License

The code is released under the [MIT License](LICENSE). That covers this project's own code and writing only: hero, item and map names and artwork belong to Moonton, and third-party data keeps its own license (see [NOTICE](NOTICE)).

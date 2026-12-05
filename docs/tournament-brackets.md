# Tournament bracket data

Jongrai brackets are optional, data-defined progression graphs. They reference existing match records; they do not store scores, status, teams' match results, or drafts.

## File locations

- National event: `data/national-events/<event-slug>/<edition>/brackets.json`
- Professional league season: `data/pro-brackets/<league-id>/<season>.json`
- International event: beside that event's existing match and draft data.

A missing file means the competition has no configured bracket and the Bracket tab stays hidden. The professional league UI looks for the league/season path above; national events load the file beside their `matches.csv`. Do not infer a bracket from match IDs, week/day numbers, or round-name strings.

## Version 1 shape

Validate the document against `data/brackets/brackets.schema.json`.

- `version`: schema version; currently `1`.
- `brackets`: one or more independently renderable bracket sections (for example, upper bracket, lower bracket, and grand final).
- Each bracket has an ordered `rounds` array. Round IDs are stable identifiers; names are presentation labels and may be anything the tournament uses.
- Each round contains match nodes. Every `match_id` must resolve to exactly one existing match record in the same competition and edition.
- `team1` and `team2` describe the source of each slot:
  - `team`: a fixed team ID from that event/league's team data.
  - `winner`: winner of an existing match ID.
  - `loser`: loser of an existing match ID.
  - `group_rank`: a team's rank in a named group, where rank is 1-based.
  - `bye`: an intentionally empty slot that the resolver may advance past automatically.

## Important rules for the resolver

1. Existing match records remain the source of truth for score, status, scheduled time, and drafts.
2. A winner/loser slot stays unresolved until its source match has a valid completed result. Do not guess from a score on a scheduled/live match.
3. Every referenced match and team must exist in the same competition scope. A reference to a match outside the configured bracket is allowed only when it is a real match in that same competition (for example, a group-stage source is not itself a bracket node).
4. Reject duplicate bracket match IDs, missing references, self-references, cycles, and ambiguous group references.
5. A bye is configuration, not a fabricated match result. It should not create a match or draft record.
6. Do not assume a fixed number of rounds, matches per round, bracket size, or a specific format. The `type` field is a descriptive hint only; progression is defined by slot references.
7. Round order is display order. The graph references determine advancement; match IDs and CSV week/day values do not.
8. Third-place and placement matches are ordinary match nodes with loser/winner references as appropriate.

## Examples

- `data/national-events/asian-games/2026/brackets.json`: quarterfinals, semifinals, and grand final.
- `data/national-events/china-asean/2026/brackets.json`: semifinals feeding a third-place match and grand final.

These examples intentionally use the existing event match IDs. Future configurations can add upper/lower sections, group qualification, byes, resets, and custom round labels without changing the core schema.

## Display

The professional league and national tournament pages add a **Bracket** tab only when the selected edition has a non-empty configuration. The renderer lays out the configured rounds in order and resolves fixed teams, completed-match winners/losers, group ranks (when standings are supplied), and byes. Match scores and status are read from the existing match records; the bracket file contains no copied results.

For a professional league, add the file at `data/pro-brackets/<league-id>/<season>.json`. It is served under `/bracket-data/`. National event files are served from their existing event data directory.


## Multi-lane layouts

For double-elimination brackets, rounds may include optional `column` and `lane` fields. Columns are 1-based horizontal positions. Lanes are `upper`, `lower`, `qualifier`, or `final`; qualifier and final rounds span both vertical lanes. This is presentation metadata only: match references still define advancement.

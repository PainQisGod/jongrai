package jongrai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Loads club competition data for every {@link CompetitionTier}: professional leagues, international events,
 * development leagues, third-party events and Cambodian events. Each tier has its own registry and season
 * folders, and all of them share the same team, match and draft columns. Every file is read through
 * {@link Csv}; standings are calculated, not stored. Only professional league data is required.
 */
public final class ProLeagueRepository {

    private final Map<CompetitionTier, Map<String, ProLeague>> registries;   // per tier, keyed by id|season
    private final Map<String, ProTeam> teams;
    private final Map<String, List<ProMatch>> matches;
    private final Map<String, List<ProDraft>> drafts;

    private ProLeagueRepository(Map<CompetitionTier, Map<String, ProLeague>> registries,
                                Map<String, ProTeam> teams, Map<String, List<ProMatch>> matches,
                                Map<String, List<ProDraft>> drafts) {
        this.registries = registries;
        this.teams = teams;
        this.matches = matches;
        this.drafts = drafts;
    }

    public static ProLeagueRepository load(Path base) throws IOException {
        Map<CompetitionTier, Map<String, ProLeague>> registries = new java.util.EnumMap<>(CompetitionTier.class);
        Map<String, CompetitionTier> tierOfId = new LinkedHashMap<>();
        for (CompetitionTier tier : CompetitionTier.values()) {
            Path file = base.resolve(tier.registryFile());
            Map<String, ProLeague> found = tier == CompetitionTier.PRO || Files.isRegularFile(file)
                    ? loadLeagues(file, tier) : new LinkedHashMap<>();
            for (ProLeague l : found.values()) {
                CompetitionTier other = tierOfId.putIfAbsent(l.id(), tier);
                if (other != null && other != tier) {
                    throw new IOException(file + ": competition id '" + l.id() + "' is already used in " + other.registryFile()
                            + " (each competition id belongs to one tier)");
                }
            }
            registries.put(tier, found);
        }
        return new ProLeagueRepository(registries,
                loadTeams(seasonFiles(base, "pro-teams.csv")),
                loadMatches(seasonFiles(base, "pro-matches.csv")),
                loadDrafts(seasonFiles(base, "pro-drafts.csv")));
    }

    /** Every tier uses the same team, match and draft schemas; only professional seasons are required. */
    private static List<Path> seasonFiles(Path base, String filename) throws IOException {
        List<Path> files = new ArrayList<>();
        for (CompetitionTier tier : CompetitionTier.values()) {
            collectSeasonFiles(base.resolve(tier.seasonsDir()), filename, tier == CompetitionTier.PRO, files);
        }
        return List.copyOf(files);
    }

    private static void collectSeasonFiles(Path root, String filename, boolean required, List<Path> files) throws IOException {
        if (!Files.isDirectory(root)) {
            if (required) throw new IOException(root + ": missing season archive directory");
            return;
        }
        List<Path> found;
        try (var dirs = Files.list(root)) {
            found = dirs.filter(Files::isDirectory).sorted().map(dir -> dir.resolve(filename)).toList();
        }
        if (required && found.isEmpty()) throw new IOException(root + ": no season folders");
        for (Path file : found) {
            if (!Files.isRegularFile(file)) throw new IOException(file + ": missing required file");
            files.add(file);
        }
    }

    private static Map<String, ProLeague> loadLeagues(Path file, CompetitionTier tier) throws IOException {
        Map<String, ProLeague> leagues = new LinkedHashMap<>();
        for (Csv.Row r : Csv.read(file, 8)) {
            double k = r.decimal(9, 0.0);    // optional k_factor column; blank keeps the tier's K
            if (k < 0 || k > 64) throw r.fail("column 10 (k_factor) must be between 0 and 64, found " + r.text(9));
            ProLeague l = new ProLeague(r.text(0), r.text(1), r.text(2), r.text(3),
                    r.text(4), r.integer(5, 0), r.text(6), r.text(7), r.text(8), tier, k);
            try {
                PointsRule.parse(l.pointsRule());
            } catch (IllegalArgumentException e) {
                throw r.fail("column 9 (points_rule): " + e.getMessage());
            }
            if (leagues.putIfAbsent(l.id() + "|" + l.season(), l) != null) {
                throw r.fail("duplicate league '" + l.id() + "' season '" + l.season() + "'");
            }
        }
        return leagues;
    }

    private static Map<String, ProTeam> loadTeams(List<Path> files) throws IOException {
        Map<String, ProTeam> teams = new LinkedHashMap<>();
        for (Path file : files) {
            for (Csv.Row r : Csv.read(file, 10)) {
                ProTeam t = new ProTeam(r.text(0), r.text(1), r.text(2), r.text(3),
                        r.text(4), r.text(5), r.integer(6, 0), r.text(7), r.text(8), r.text(9), r.text(10), r.text(11));
                String key = t.leagueId() + "|" + t.season() + "|" + t.id();
                if (teams.putIfAbsent(key, t) != null) {
                    throw r.fail("duplicate team '" + t.id() + "' in " + t.leagueId() + " " + t.season());
                }
            }
        }
        return teams;
    }

    private static Map<String, List<ProMatch>> loadMatches(List<Path> files) throws IOException {
        Map<String, List<ProMatch>> matches = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (Path file : files) {
            for (Csv.Row r : Csv.read(file, 13)) {
                ProMatch m = new ProMatch(r.text(0), r.text(1), r.text(2), r.integer(3, 0), r.integer(4, 0),
                        r.text(5), r.text(6), r.integer(7, -1), r.integer(8, -1),
                        r.text(9), r.text(10), r.text(11), r.text(12), r.integer(13, 0), r.text(14), r.text(15), r.text(16));
                if (!seen.add(m.id())) throw r.fail("duplicate match '" + m.id() + "'");
                matches.computeIfAbsent(m.leagueId(), k -> new ArrayList<>()).add(m);
            }
        }
        matches.values().forEach(list -> list.sort(Comparator.comparing(ProMatch::scheduledTime)));
        return matches;
    }

    private static Map<String, List<ProDraft>> loadDrafts(List<Path> files) throws IOException {
        Map<String, List<ProDraft>> drafts = new LinkedHashMap<>();
        for (Path file : files) {
            for (Csv.Row r : Csv.read(file, 16)) {
                ProDraft d = new ProDraft(r.text(0), r.text(1), r.text(2), r.text(3), r.integer(4, 0),
                        r.text(5), r.text(6), r.list(7), r.list(8), r.list(9), r.list(10),
                        r.text(11).equals("1"), r.text(12), r.text(13), r.text(14), duration(r, 15), r.text(16));
                drafts.computeIfAbsent(d.leagueId(), k -> new ArrayList<>()).add(d);
            }
        }
        return drafts;
    }

    /** A game length as "MM:SS" ("35:21"), "H:MM:SS", or plain seconds ("2121"). Blank gives -1. */
    static int duration(Csv.Row r, int i) throws IOException {
        String t = r.text(i);
        if (t.isEmpty()) return -1;
        if (!t.contains(":")) return r.integer(i, -1);
        String[] p = t.split(":", -1);
        try {
            if (p.length < 2 || p.length > 3) throw new NumberFormatException();
            int[] n = new int[p.length];
            for (int k = 0; k < p.length; k++) n[k] = Integer.parseInt(p[k].trim());
            int sec = n[n.length - 1], min = n[n.length - 2], hour = p.length == 3 ? n[0] : 0;
            if (sec < 0 || sec > 59 || min < 0 || (p.length == 3 && min > 59) || hour < 0) throw new NumberFormatException();
            return hour * 3600 + min * 60 + sec;
        } catch (NumberFormatException e) {
            throw r.fail("column " + (i + 1) + " is not a game length (use MM:SS, e.g. 35:21): '" + t + "'");
        }
    }

    /** True only for explicit unresolved playoff/team placeholders; blank or arbitrary IDs remain invalid. */
    static boolean isUnresolvedTeamId(String id) {
        return id != null && (id.equalsIgnoreCase("TBD") || id.equalsIgnoreCase("TBA"));
    }

    /**
     * Warnings for data that does not add up: pro drafts naming a hero outside the roster, standings
     * for a team that is not listed, standings whose "played" disagrees with the match list, and
     * team logo files that are missing from the given folder.
     */
    public List<String> validate(Set<String> heroKeys, Path logoDir) throws IOException {
        List<String> warnings = new ArrayList<>();
        for (List<ProDraft> list : drafts.values()) {
            for (ProDraft d : list) {
                List<String> named = new ArrayList<>();
                for (List<String> part : List.of(d.blueBans(), d.redBans(), d.bluePicks(), d.redPicks())) named.addAll(part);
                for (String hero : named) {
                    if (!heroKeys.contains(hero.toLowerCase())) warnings.add("pro draft " + d.id() + " names unknown hero '" + hero + "'");
                }
            }
        }
        for (ProTeam t : teams.values()) {
            if (!t.logo().isBlank() && !Files.isRegularFile(logoDir.resolve(t.logo()))) {
                warnings.add("team logo '" + t.logo() + "' for " + t.id() + " is missing");
            }
        }
        for (List<ProMatch> list : matches.values()) {
            for (ProMatch m : list) {
                for (String id : List.of(m.team1Id(), m.team2Id())) {
                    if (isUnresolvedTeamId(id)) continue; // playoff slots may be TBD or TBA until decided
                    if (teams.get(m.leagueId() + "|" + m.season() + "|" + id) == null) {
                        warnings.add("match " + m.id() + " names unknown team '" + id + "'");
                    }
                }
            }
        }
        return warnings;
    }

    public List<ProLeague> leagues() {
        return competitions(CompetitionTier.PRO);
    }

    public List<ProLeague> internationalTournaments() {
        return competitions(CompetitionTier.INTERNATIONAL);
    }

    /** One tier's competition seasons, in registry file order (newest first). */
    public List<ProLeague> competitions(CompetitionTier tier) {
        return List.copyOf(registries.getOrDefault(tier, Map.of()).values());
    }

    /** Every competition season of every tier. */
    public List<ProLeague> allCompetitions() {
        List<ProLeague> all = new ArrayList<>();
        registries.values().forEach(r -> all.addAll(r.values()));
        return List.copyOf(all);
    }

    public ProLeague competition(String id, String season) {
        for (Map<String, ProLeague> registry : registries.values()) {
            ProLeague competition = registry.get(id + "|" + season);
            if (competition != null) return competition;
        }
        return null;
    }

    /** The tier a competition id belongs to, or null when no registry lists it. */
    public CompetitionTier tierOf(String competitionId) {
        for (Map.Entry<CompetitionTier, Map<String, ProLeague>> e : registries.entrySet()) {
            if (e.getValue().values().stream().anyMatch(l -> l.id().equals(competitionId))) return e.getKey();
        }
        return null;
    }

    /** Every team record across all archived league and international tournament seasons. */
    public List<ProTeam> allTeams() {
        return List.copyOf(teams.values());
    }

    /** Every recorded series across all archived league seasons. */
    public List<ProMatch> allMatches() {
        return matches.values().stream().flatMap(List::stream).toList();
    }

    public List<ProTeam> teamsInLeague(String leagueId, String season) {
        return teams.values().stream()
                .filter(t -> t.leagueId().equals(leagueId) && t.season().equals(season)).toList();
    }

    /**
     * The table for one season, calculated from its finished regular-season or group-stage series.
     * Points come from the season's points_rule in pro-leagues.csv ({@link PointsRule}); with no rule that is 1 point per series
     * win (the MPL KH rule). gf/ga are games won and lost, and a series that ends level counts as a draw.
     * Teams level on points are separated by the season's tiebreak= setting ({@link TableRanker}); with none that is
     * series wins, then game difference, then games won, then team name. Every listed team
     * appears, so a team that has not played yet shows 0-0.
     */
    public List<ProStanding> standings(String leagueId, String season) {
        return standings(leagueId, season, "");
    }

    /**
     * The extra standings stages of a season, in the order they first appear in the schedule: the distinct
     * non-blank {@code stage} values of its matches (for example "Last Chance"). The main table ("") is not listed.
     */
    public List<String> stages(String leagueId, String season) {
        return stagesOf(matches(leagueId, season));
    }

    /** The distinct non-blank {@code stage} values of a match list, in schedule order (shared with national events). */
    static List<String> stagesOf(List<ProMatch> matches) {
        List<String> stages = new ArrayList<>();
        for (ProMatch m : matches) {
            if (!m.stage().isBlank() && stages.stream().noneMatch(x -> x.equalsIgnoreCase(m.stage()))) stages.add(m.stage());
        }
        return List.copyOf(stages);
    }

    /**
     * One standings stage. stage "" is the main table: regular-season and group matches without a stage, every
     * registered team, split by each team's group. A named stage is its own table: only the matches tagged with
     * that stage, and only the teams that play in them, starting from zero. When its matches carry a
     * {@code stage_group} (for example "A"), the stage is split into those groups instead of one table.
     */
    public List<ProStanding> standings(String leagueId, String season, String stage) {
        return standings(leagueId, season, stage, 0);
    }

    /**
     * One standings stage as it stood after {@code throughWeek}. A non-positive value includes every week.
     */
    public List<ProStanding> standings(String leagueId, String season, String stage, int throughWeek) {
        ProLeague league = competition(leagueId, season);
        PointsRule rule = league == null ? PointsRule.DEFAULT : PointsRule.parse(league.pointsRule());
        List<Entrant> entrants = teamsInLeague(leagueId, season).stream()
                .map(t -> new Entrant(t.id(), t.name(), t.group())).toList();
        List<ProMatch> seasonMatches = matches(leagueId, season);
        if (throughWeek > 0) seasonMatches = seasonMatches.stream().filter(m -> m.week() <= throughWeek).toList();
        return table(leagueId, season, entrants, seasonMatches, rule, stage);
    }

    /** A team as a standings table needs it: id, the name used as the last tiebreaker, and its main-table group. */
    record Entrant(String id, String name, String group) {}

    /**
     * The standings calculation itself, shared by club competitions and national events. {@code matches} must be one
     * competition's series in scheduled-time order; see {@link #standings(String, String, String)} for what a stage is.
     */
    static List<ProStanding> table(String leagueId, String season, List<Entrant> entrants, List<ProMatch> matches,
                                   PointsRule rule, String stage) {
        boolean main = stage == null || stage.isBlank();
        Map<String, int[]> row = new LinkedHashMap<>();           // won, lost, gf, ga, drawn, points
        Map<String, StringBuilder> results = new LinkedHashMap<>(); // W/L/D in date order
        List<TableRanker.Game> played = new ArrayList<>();          // every counted series, for the tiebreakers
        if (main) {
            for (Entrant t : entrants) {
                row.put(t.id(), new int[6]);
                results.put(t.id(), new StringBuilder());
            }
        } else {
            for (ProMatch m : matches) {                         // every team scheduled in the stage, even before it plays
                if (!m.stage().equalsIgnoreCase(stage)) continue;
                for (String id : List.of(m.team1Id(), m.team2Id())) {
                    row.putIfAbsent(id, new int[6]);
                    results.putIfAbsent(id, new StringBuilder());
                }
            }
        }
        String last = "";
        for (ProMatch m : matches) {                             // already sorted by scheduled time
            boolean done = m.status().equals("finished") || m.status().equals("completed") || m.status().equals("forfeit");
            String type = m.matchType() == null ? "" : m.matchType().trim().toLowerCase(Locale.ROOT);
            boolean tableStage = main
                    ? m.stage().isBlank() && (type.equals("regular") || type.equals("group") || type.equals("group stage"))
                    : m.stage().equalsIgnoreCase(stage);
            if (!done || !tableStage || m.team1Score() < 0 || m.team2Score() < 0) continue;
            int[] a = row.computeIfAbsent(m.team1Id(), k -> new int[6]);
            int[] b = row.computeIfAbsent(m.team2Id(), k -> new int[6]);
            int s1 = m.team1Score(), s2 = m.team2Score();
            a[2] += s1; a[3] += s2;
            b[2] += s2; b[3] += s1;
            played.add(new TableRanker.Game(m.team1Id(), m.team2Id(), s1, s2));
            char r1, r2;
            if (s1 == s2) {
                a[4]++; b[4]++;
                a[5] += rule.drawPoints(); b[5] += rule.drawPoints();
                r1 = 'D'; r2 = 'D';
            } else {
                boolean aWon = s1 > s2;
                int hi = Math.max(s1, s2), lo = Math.min(s1, s2);
                a[aWon ? 0 : 1]++;
                b[aWon ? 1 : 0]++;
                a[5] += aWon ? rule.winnerPoints(hi, lo) : rule.loserPoints(hi, lo);
                b[5] += aWon ? rule.loserPoints(hi, lo) : rule.winnerPoints(hi, lo);
                r1 = aWon ? 'W' : 'L'; r2 = aWon ? 'L' : 'W';
            }
            results.computeIfAbsent(m.team1Id(), k -> new StringBuilder()).append(r1);
            results.computeIfAbsent(m.team2Id(), k -> new StringBuilder()).append(r2);
            last = m.scheduledTime().length() >= 10 ? m.scheduledTime().substring(0, 10) : m.scheduledTime();
        }
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, String> groups = new LinkedHashMap<>();
        entrants.forEach(t -> { names.put(t.id(), t.name()); if (main) groups.put(t.id(), t.group()); });
        if (!main) {
            for (ProMatch m : matches) {                         // a team's group in this stage comes from its stage matches
                if (!m.stage().equalsIgnoreCase(stage) || m.stageGroup().isBlank()) continue;
                groups.putIfAbsent(m.team1Id(), m.stageGroup());
                groups.putIfAbsent(m.team2Id(), m.stageGroup());
            }
        }
        List<String> order = TableRanker.rank(new ArrayList<>(row.keySet()), id -> groups.getOrDefault(id, ""),
                id -> names.getOrDefault(id, id), row, played, rule);
        List<ProStanding> table = new ArrayList<>();
        Map<String, Integer> groupPositions = new LinkedHashMap<>();
        for (String id : order) {
            int[] r = row.get(id);
            String res = results.getOrDefault(id, new StringBuilder()).toString();
            int position = groupPositions.merge(groups.getOrDefault(id, ""), 1, Integer::sum);
            table.add(new ProStanding(leagueId, id, season, position, r[0] + r[1] + r[4], r[0], r[1], r[4],
                    r[2], r[3], r[2] - r[3], r[5], streak(res), res.length() > 5 ? res.substring(res.length() - 5) : res, last,
                    main ? "" : stage, groups.getOrDefault(id, "")));
        }
        return table;
    }

    /** "WWLWW" -> "W2" (the current run), "" -> "". */
    static String streak(String results) {
        if (results.isEmpty()) return "";
        char c = results.charAt(results.length() - 1);
        int n = 0;
        for (int i = results.length() - 1; i >= 0 && results.charAt(i) == c; i--) n++;
        return c + Integer.toString(n);
    }

    public List<ProMatch> matches(String leagueId, String season) {
        return matches.getOrDefault(leagueId, List.of()).stream()
                .filter(m -> m.season().equals(season)).toList();
    }

    /**
     * Pro games from each league's newest season only (the first row per league in pro-leagues.csv), so older
     * metas don't mix in. Only professional and international play shapes the meta.
     */
    public List<ProDraft> currentDrafts() {
        Map<String, String> newest = new LinkedHashMap<>();
        for (ProLeague l : allCompetitions()) if (l.tier().countsForMeta()) newest.putIfAbsent(l.id(), l.season());
        return allDrafts().stream().filter(d -> d.season().equals(newest.get(d.leagueId()))).toList();
    }

    /** Every recorded pro game, all leagues and seasons. */
    public List<ProDraft> allDrafts() {
        return drafts.values().stream().flatMap(List::stream).toList();
    }

    public List<ProDraft> allLeagueDrafts() {
        return allDrafts(CompetitionTier.PRO);
    }

    public List<ProDraft> allInternationalDrafts() {
        return allDrafts(CompetitionTier.INTERNATIONAL);
    }

    /** Every recorded game of one tier, all competitions and seasons. */
    public List<ProDraft> allDrafts(CompetitionTier tier) {
        Set<String> ids = competitions(tier).stream().map(ProLeague::id).collect(java.util.stream.Collectors.toSet());
        return allDrafts().stream().filter(d -> ids.contains(d.leagueId())).toList();
    }

    public List<ProDraft> drafts(String leagueId, String season) {
        return drafts.getOrDefault(leagueId, List.of()).stream()
                .filter(d -> d.season().equals(season)).toList();
    }

    /** One competition season. kFactor 0 means "use the tier's K" ({@link #effectiveK()}). */
    public record ProLeague(String id, String name, String region, String country,
                            String season, int year, String status, String logo, String pointsRule,
                            CompetitionTier tier, double kFactor) {

        /** The Club ELO K per map for this competition: its own k_factor, else its tier's; 0 when unrated. */
        public double effectiveK() {
            if (!tier.rated()) return 0.0;
            return kFactor > 0 ? kFactor : tier.defaultK();
        }
    }

    public record ProTeam(String id, String leagueId, String season, String name, String shortName,
                          String logo, int founded, String city, String coach, String status, String group, String clubId) {}

    public record ProStanding(String leagueId, String teamId, String season, int position,
                              int played, int won, int lost, int draw, int gf, int ga, int gd,
                              int points, String streak, String form, String lastUpdated, String stage, String group) {}

    public record ProMatch(String id, String leagueId, String season, int week, int day,
                           String team1Id, String team2Id, int team1Score, int team2Score,
                           String status, String scheduledTime, String completedTime, String matchType,
                           int bestOf, String mvp, String stage, String stageGroup) {}

    public record ProDraft(String id, String matchId, String leagueId, String season, int gameNumber,
                           String blueTeamId, String redTeamId,
                           List<String> blueBans, List<String> redBans,
                           List<String> bluePicks, List<String> redPicks,
                           boolean blueSide, String winnerTeamId, String patch,
                           String map, int duration, String mvp) {}
}

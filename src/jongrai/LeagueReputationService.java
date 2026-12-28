package jongrai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * League Reputation: what a league's clubs earn for it on the international stage.
 *
 * <p>A series win against a club from another league is worth 2 points and a level series 1. Reaching the
 * playoffs adds 3, reaching the final 3 more, winning the event 4 more. All of it is multiplied by the
 * event's weight. A league's year is its points divided by the number of clubs it sent, and older years
 * fade, though they never drop off. The playoff, final and champion bonuses need a mixed field: where one league or region supplies
 * more than half the clubs (a regional qualifier), only series against other leagues score.</p>
 */
public final class LeagueReputationService {

    static final int WIN = 2, DRAW = 1, PLAYOFFS = 3, FINAL = 3, CHAMPION = 4;
    /** This year, last year, the year before, then every older year. */
    static final double[] YEAR_WEIGHT = {1.0, 0.6, 0.3, 0.15};

    /** What one club earned at one event. finish is champion, final, playoffs or "". */
    public record EventPoints(String event, int year, int wins, int draws, int losses, String finish, double points) {}
    public record ClubPoints(String name, String logo, double points, List<EventPoints> events) {}
    /** teams counts the clubs sent in that year; weight is how much the year still counts. */
    public record YearPoints(int year, double points, int teams, double weight) {}
    public record LeagueRow(int rank, String id, String name, String logo, double score, int wins, int draws, int losses, int titles,
                            List<YearPoints> years, List<ClubPoints> clubs) {}

    private record Home(String id, String name, String logo) {}

    private static final class Tally {
        String event, finish = "";
        double weight;
        int year, wins, draws, losses;
        boolean playoffs, inFinal, champion, wildcard;
        double points() {
            return weight * (WIN * wins + DRAW * draws + (playoffs ? PLAYOFFS : 0) + (inFinal ? FINAL : 0) + (champion ? CHAMPION : 0));
        }
    }

    private static final class Club {
        Home home;
        String name, logo;
        final Map<String, Tally> events = new LinkedHashMap<>();
    }

    /** The league a club counts for, and that league's score (0 before it has played abroad). */
    public record Standing(String leagueId, String name, double score) {}

    /** Every club that belongs to a league or circuit, by its ELO key. */
    public Map<String, Standing> byClub(ProLeagueRepository repository) {
        Map<String, Double> scores = new HashMap<>();
        for (LeagueRow row : calculate(repository)) scores.put(row.id(), row.score());
        Map<String, Standing> standings = new HashMap<>();
        homes(repository).forEach((club, home) ->
                standings.put(club, new Standing(home.id(), home.name(), scores.getOrDefault(home.id(), 0.0))));
        return standings;
    }

    public List<LeagueRow> calculate(ProLeagueRepository repository) {
        Map<String, Home> homes = homes(repository);
        Map<String, Club> clubs = new LinkedHashMap<>();
        Map<String, ProLeagueRepository.ProTeam> latest = latestRegistrations(repository);

        for (ProLeagueRepository.ProLeague event : repository.competitions(CompetitionTier.INTERNATIONAL)) {
            Map<String, ProLeagueRepository.ProTeam> teams = new HashMap<>();
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(event.id(), event.season())) teams.put(t.id(), t);
            List<ProLeagueRepository.ProMatch> matches = repository.matches(event.id(), event.season());
            Map<String, Long> field = teams.values().stream().map(t -> homes.get(key(t))).filter(h -> h != null)
                    .collect(Collectors.groupingBy(Home::id, Collectors.counting()));
            if (field.size() < 2) continue;
            boolean mixed = field.values().stream().mapToLong(Long::longValue).max().orElse(0) * 2
                    <= field.values().stream().mapToLong(Long::longValue).sum();

            double weight = weight(event);
            String label = event.name() + " · " + event.season();
            for (ProLeagueRepository.ProMatch m : matches) {
                ProLeagueRepository.ProTeam a = teams.get(m.team1Id()), b = teams.get(m.team2Id());
                if (a == null || b == null) continue;
                Home ha = homes.get(key(a)), hb = homes.get(key(b));
                String status = m.status().toLowerCase(Locale.ROOT), type = m.matchType().trim().toLowerCase(Locale.ROOT);
                boolean done = (status.equals("finished") || status.equals("completed"))
                        && m.team1Score() >= 0 && m.team2Score() >= 0 && m.team1Score() + m.team2Score() > 0;
                boolean playoffs = !(type.isEmpty() || type.equals("regular") || type.startsWith("group")
                        || type.startsWith("swiss") || type.equals("last chance"));
                boolean isFinal = type.equals("grand final");
                playoffs &= mixed;
                isFinal &= mixed;
                if (!done && !playoffs) continue;
                int year = year(m, event);

                for (int side = 0; side < 2; side++) {
                    ProLeagueRepository.ProTeam team = side == 0 ? a : b;
                    Home home = side == 0 ? ha : hb, other = side == 0 ? hb : ha;
                    if (home == null) continue;
                    int won = side == 0 ? m.team1Score() : m.team2Score();
                    int lost = side == 0 ? m.team2Score() : m.team1Score();
                    Club club = clubs.computeIfAbsent(key(team), ignored -> new Club());
                    club.home = home;
                    club.name = latest.getOrDefault(key(team), team).name();
                    club.logo = latest.getOrDefault(key(team), team).logo();
                    Tally tally = club.events.computeIfAbsent(label + " " + year, ignored -> new Tally());
                    tally.event = label;
                    tally.year = year;
                    tally.weight = weight;
                    tally.wildcard |= event.season().toLowerCase(Locale.ROOT).contains("wildcard")
                            || event.name().toLowerCase(Locale.ROOT).contains("wildcard");
                    tally.playoffs |= playoffs;
                    tally.inFinal |= isFinal;
                    tally.champion |= isFinal && done && won > lost;
                    if (done && other != null && !other.id().equals(home.id())) {
                        if (won > lost) tally.wins++;
                        else if (won < lost) tally.losses++;
                        else tally.draws++;
                    }
                }
            }
        }
        return rank(clubs);
    }

    private static List<LeagueRow> rank(Map<String, Club> clubs) {
        int now = clubs.values().stream().flatMap(c -> c.events.values().stream()).mapToInt(t -> t.year).max().orElse(0);
        Map<Home, List<Club>> byLeague = new LinkedHashMap<>();
        clubs.values().forEach(c -> byLeague.computeIfAbsent(c.home, ignored -> new ArrayList<>()).add(c));

        List<LeagueRow> rows = new ArrayList<>();
        byLeague.forEach((home, members) -> {
            Map<Integer, double[]> totals = new TreeMap<>(Comparator.reverseOrder());   // year -> {points, clubs}
            List<ClubPoints> clubRows = new ArrayList<>();
            int wins = 0, draws = 0, losses = 0, titles = 0;
            for (Club club : members) {
                Map<Integer, Double> years = new HashMap<>();
                List<EventPoints> events = new ArrayList<>();
                double total = 0;
                for (Tally t : club.events.values()) {
                    wins += t.wins;
                    draws += t.draws;
                    losses += t.losses;
                    if (t.champion && !t.wildcard) titles++;
                    years.merge(t.year, t.points(), Double::sum);
                    total += t.points();
                    events.add(new EventPoints(t.event, t.year, t.wins, t.draws, t.losses,
                            t.champion ? "champion" : t.inFinal ? "final" : t.playoffs ? "playoffs" : "", t.points()));
                }
                if (events.isEmpty()) continue;
                years.forEach((year, points) -> {
                    double[] sum = totals.computeIfAbsent(year, ignored -> new double[2]);
                    sum[0] += points;
                    sum[1]++;
                });
                events.sort(Comparator.comparingDouble(EventPoints::points).reversed());
                clubRows.add(new ClubPoints(club.name, club.logo, total, events));
            }
            if (clubRows.isEmpty()) return;
            List<YearPoints> years = new ArrayList<>();
            double score = 0;
            for (Map.Entry<Integer, double[]> e : totals.entrySet()) {
                double weight = yearWeight(now - e.getKey());
                score += weight * e.getValue()[0] / e.getValue()[1];
                years.add(new YearPoints(e.getKey(), e.getValue()[0], (int) e.getValue()[1], weight));
            }
            clubRows.sort(Comparator.comparingDouble(ClubPoints::points).reversed().thenComparing(ClubPoints::name));
            rows.add(new LeagueRow(0, home.id(), home.name(), home.logo(), score, wins, draws, losses, titles, years, clubRows));
        });
        rows.sort(Comparator.comparingDouble(LeagueRow::score).reversed().thenComparing(LeagueRow::name));
        List<LeagueRow> ranked = new ArrayList<>();
        for (LeagueRow r : rows) {
            ranked.add(new LeagueRow(ranked.size() + 1, r.id(), r.name(), r.logo(), r.score(), r.wins(), r.draws(), r.losses(),
                    r.titles(), r.years(), r.clubs()));
        }
        return ranked;
    }

    private static double yearWeight(int age) {
        return YEAR_WEIGHT[Math.max(0, Math.min(age, YEAR_WEIGHT.length - 1))];
    }

    /**
     * Each club as it is registered today, for its current name and logo: its professional league entry,
     * or else the entry from the most recent international event it played.
     */
    private static Map<String, ProLeagueRepository.ProTeam> latestRegistrations(ProLeagueRepository repository) {
        Map<String, ProLeagueRepository.ProTeam> latest = new HashMap<>();
        for (ProLeagueRepository.ProLeague league : repository.competitions(CompetitionTier.PRO)) {
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(league.id(), league.season())) {
                latest.putIfAbsent(key(t), t);
            }
        }
        for (ProLeagueRepository.ProLeague event : newestFirst(repository)) {
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(event.id(), event.season())) {
                latest.putIfAbsent(key(t), t);
            }
        }
        return latest;
    }

    /** International events, the most recently played first. */
    private static List<ProLeagueRepository.ProLeague> newestFirst(ProLeagueRepository repository) {
        Map<ProLeagueRepository.ProLeague, String> lastMatch = new HashMap<>();
        for (ProLeagueRepository.ProLeague event : repository.competitions(CompetitionTier.INTERNATIONAL)) {
            lastMatch.put(event, repository.matches(event.id(), event.season()).stream()
                    .map(ProLeagueRepository.ProMatch::scheduledTime).max(Comparator.naturalOrder()).orElse(""));
        }
        return repository.competitions(CompetitionTier.INTERNATIONAL).stream()
                .sorted(Comparator.comparing((ProLeagueRepository.ProLeague e) -> lastMatch.get(e)).reversed())
                .toList();
    }

    /**
     * The league written in an old world-event entry, as in "BLCK (MPL Philippines)", for a club that is in
     * no current league. A country or region without a league here counts as its own group.
     */
    private static Home fromLabel(String shortName, List<ProLeagueRepository.ProLeague> leagues) {
        int open = shortName.indexOf('('), close = shortName.lastIndexOf(')');
        if (open < 0 || close <= open) return null;
        String label = shortName.substring(open + 1, close).split(" and ")[0].trim();
        if (label.isEmpty() || label.startsWith("MCT")) return null;
        for (ProLeagueRepository.ProLeague l : leagues) {
            if (label.equalsIgnoreCase(l.name()) || label.equalsIgnoreCase(l.id()) || label.equalsIgnoreCase(l.country())) {
                return new Home(l.id(), l.name(), l.logo());
            }
        }
        if (label.equals("Laos")) label = "Mekong";
        if (label.equals("LATAM")) label = "MPL LATAM";
        return new Home("label_" + label.toLowerCase(Locale.ROOT), label, "");
    }

    /**
     * Each club's league: its professional league; else the one named in its latest world-event entry; else
     * the regional circuit it plays in (so the Americas clubs, who have no league here, are ranked together).
     */
    private static Map<String, Home> homes(ProLeagueRepository repository) {
        Map<String, Home> homes = new HashMap<>();
        for (ProLeagueRepository.ProLeague league : repository.competitions(CompetitionTier.PRO)) {
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(league.id(), league.season())) {
                homes.putIfAbsent(key(t), new Home(league.id(), league.name(), league.logo()));
            }
        }
        List<ProLeagueRepository.ProLeague> leagues = new ArrayList<>(repository.competitions(CompetitionTier.PRO));
        leagues.addAll(repository.competitions(CompetitionTier.DEVELOPMENT));
        for (ProLeagueRepository.ProLeague event : newestFirst(repository)) {
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(event.id(), event.season())) {
                Home home = fromLabel(t.shortName(), leagues);
                if (home != null) homes.putIfAbsent(key(t), home);
            }
        }
        Map<String, Home> circuits = Map.of(
                "mct_amer", new Home("region_amer", "Americas", "MCT_AMER.png"),
                "mct_sea", new Home("region_sea", "Southeast Asia (no pro league)", "MCT_SEA.png"),
                "mct_ea", new Home("region_ea", "East Asia (no pro league)", "MCT_EA.png"));
        for (ProLeagueRepository.ProLeague event : repository.competitions(CompetitionTier.INTERNATIONAL)) {
            Home circuit = circuits.get(event.id());
            if (circuit == null) continue;
            for (ProLeagueRepository.ProTeam t : repository.teamsInLeague(event.id(), event.season())) {
                homes.putIfAbsent(key(t), circuit);
            }
        }
        return homes;
    }

    private static String key(ProLeagueRepository.ProTeam t) {
        return EloRankingService.teamKey(t.clubId(), t.leagueId(), t.id());
    }

    static double weight(ProLeagueRepository.ProLeague event) {
        if (event.season().toLowerCase(Locale.ROOT).contains("wildcard")) return 0.5;
        return switch (event.id()) {
            case "m" -> 1.5;
            case "msc" -> 1.2;
            default -> 1.0;
        };
    }

    private static int year(ProLeagueRepository.ProMatch m, ProLeagueRepository.ProLeague event) {
        var at = EloRankingService.parseTimestamp(m.scheduledTime());
        return at == null ? event.year() : at.atZone(java.time.ZoneOffset.UTC).getYear();
    }
}

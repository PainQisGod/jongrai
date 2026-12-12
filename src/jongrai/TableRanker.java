package jongrai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Orders a league table: points first, then the tiebreak criteria of the season's {@link PointsRule}.
 *
 * <p>Criteria ({@code wins} = series won, {@code md} = series won minus series lost, {@code gd}/{@code gf} = game
 * difference / games won):
 * <ul>
 *   <li>{@code h2h}: points earned in the series between the tied teams only (a mini-table);</li>
 *   <li>{@code h2hgd}: game difference in those same series;</li>
 *   <li>{@code buchholz}: the sum of the final table points of every opponent a team has played
 *       (a rematch counts again). It rewards a team whose results came against stronger opposition,
 *       which is what separates Swiss-format teams that share a record;</li>
 *   <li>{@code buchholzwr}: Buchholz over win rates: each different opponent a team has played counts once, as that
 *       opponent's share of its series won (a draw counts half), and the shares are added up. A rematch does not
 *       count twice and a team that has played fewer series is not penalised for it, which matches Swiss tables
 *       that publish a "Buchholz" tiebreaker over uneven numbers of series;</li>
 *   <li>{@code name}: alphabetical, always the last resort.</li>
 * </ul>
 *
 * <p>Teams are ranked within their group. Each criterion splits a tied block into smaller blocks; only the
 * teams still level move on to the next criterion, and the head-to-head mini-table is computed over the
 * block that is tied at that moment, so a three-way tie is handled as a three-team mini-table.
 */
final class TableRanker {

    /** The order used when a rule has no tiebreak= setting (after points). */
    static final List<String> DEFAULT_ORDER = List.of("wins", "gd", "gf", "name");

    /** One finished table-stage series: team a scored sa games, team b scored sb. */
    record Game(String a, String b, int sa, int sb) {}

    private TableRanker() {}

    /**
     * @param row   team id -> {won, lost, gf, ga, drawn, points}
     * @param games every finished table-stage series
     * @return the team ids, group by group (groups in alphabetical order), best first
     */
    static List<String> rank(List<String> ids, Function<String, String> groupOf, Function<String, String> nameOf,
                             Map<String, int[]> row, List<Game> games, PointsRule rule) {
        Map<String, Long> buchholz = buchholz(row, games);
        Map<String, List<String>> byGroup = new TreeMap<>();
        for (String id : ids) byGroup.computeIfAbsent(groupOf.apply(id), k -> new ArrayList<>()).add(id);
        List<String> order = new ArrayList<>(ids.size());
        for (List<String> group : byGroup.values()) {
            List<String> criteria = new ArrayList<>();
            criteria.add("points");
            criteria.addAll(rule.tiebreak());
            order.addAll(split(group, criteria, 0, nameOf, row, games, rule, buchholz));
        }
        return order;
    }

    private static List<String> split(List<String> teams, List<String> criteria, int at, Function<String, String> nameOf,
                                      Map<String, int[]> row, List<Game> games, PointsRule rule, Map<String, Long> buchholz) {
        if (teams.size() < 2) return teams;
        List<String> sorted = new ArrayList<>(teams);
        if (at >= criteria.size() || criteria.get(at).equals("name")) {
            sorted.sort(Comparator.<String, String>comparing(nameOf).thenComparing(Comparator.naturalOrder()));
            return sorted;
        }
        Map<String, Long> key = keys(criteria.get(at), teams, row, games, rule, buchholz);
        sorted.sort(Comparator.<String>comparingLong(key::get).reversed());
        List<String> out = new ArrayList<>(sorted.size());
        int from = 0;
        while (from < sorted.size()) {
            int to = from + 1;
            while (to < sorted.size() && key.get(sorted.get(to)).equals(key.get(sorted.get(from)))) to++;
            out.addAll(split(sorted.subList(from, to), criteria, at + 1, nameOf, row, games, rule, buchholz));
            from = to;
        }
        return out;
    }

    /** One number per team for a criterion; higher ranks better. */
    private static Map<String, Long> keys(String criterion, List<String> teams, Map<String, int[]> row,
                                          List<Game> games, PointsRule rule, Map<String, Long> buchholz) {
        Map<String, Long> k = new HashMap<>();
        switch (criterion) {
            case "points" -> teams.forEach(t -> k.put(t, (long) row.get(t)[5]));
            case "wins" -> teams.forEach(t -> k.put(t, (long) row.get(t)[0]));
            case "md" -> teams.forEach(t -> k.put(t, (long) (row.get(t)[0] - row.get(t)[1])));
            case "gd" -> teams.forEach(t -> k.put(t, (long) (row.get(t)[2] - row.get(t)[3])));
            case "gf" -> teams.forEach(t -> k.put(t, (long) row.get(t)[2]));
            case "buchholz" -> teams.forEach(t -> k.put(t, buchholz.getOrDefault(t, 0L)));
            case "buchholzwr" -> {
                Map<String, Set<String>> opponents = new HashMap<>();
                for (Game g : games) {
                    opponents.computeIfAbsent(g.a(), x -> new HashSet<>()).add(g.b());
                    opponents.computeIfAbsent(g.b(), x -> new HashSet<>()).add(g.a());
                }
                for (String t : teams) {
                    double sum = 0;
                    for (String o : opponents.getOrDefault(t, Set.of())) {
                        int[] r = row.get(o);
                        int played = r[0] + r[1] + r[4];
                        if (played > 0) sum += (r[0] + 0.5 * r[4]) / played;
                    }
                    k.put(t, Math.round(sum * 1_000_000_000d)); // rounded so 1.75 from different fractions compares equal
                }
            }
            case "h2h", "h2hgd" -> {
                Set<String> block = new HashSet<>(teams);
                teams.forEach(t -> k.put(t, 0L));
                for (Game g : games) {
                    if (!block.contains(g.a()) || !block.contains(g.b())) continue;
                    if (criterion.equals("h2hgd")) {
                        k.merge(g.a(), (long) (g.sa() - g.sb()), Long::sum);
                        k.merge(g.b(), (long) (g.sb() - g.sa()), Long::sum);
                    } else if (g.sa() == g.sb()) {
                        k.merge(g.a(), (long) rule.drawPoints(), Long::sum);
                        k.merge(g.b(), (long) rule.drawPoints(), Long::sum);
                    } else {
                        boolean aWon = g.sa() > g.sb();
                        int hi = Math.max(g.sa(), g.sb()), lo = Math.min(g.sa(), g.sb());
                        k.merge(g.a(), (long) (aWon ? rule.winnerPoints(hi, lo) : rule.loserPoints(hi, lo)), Long::sum);
                        k.merge(g.b(), (long) (aWon ? rule.loserPoints(hi, lo) : rule.winnerPoints(hi, lo)), Long::sum);
                    }
                }
            }
            default -> throw new IllegalStateException("unknown tiebreak criterion " + criterion);
        }
        return k;
    }

    /** Sum of the final points of every opponent played, per team. */
    static Map<String, Long> buchholz(Map<String, int[]> row, List<Game> games) {
        Map<String, Long> b = new HashMap<>();
        for (Game g : games) {
            b.merge(g.a(), (long) row.get(g.b())[5], Long::sum);
            b.merge(g.b(), (long) row.get(g.a())[5], Long::sum);
        }
        return b;
    }
}
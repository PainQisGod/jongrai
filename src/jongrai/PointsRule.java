package jongrai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How one league season awards table points for a finished regular-season series. It is read from
 * the points_rule column of data/pro-leagues.csv, so each league (and each season of a league) can
 * have its own rule without any code change.
 *
 * <p>The rule is a ";"-separated list of settings. Anything not mentioned keeps its default
 * (win=1, draw=0, loss=0), so a blank rule means "1 point per series win":
 * <ul>
 *   <li>{@code win=3}: points for the winner of any series</li>
 *   <li>{@code draw=1}: points for each team when a series ends level (a Bo2 that finishes 1-1)</li>
 *   <li>{@code loss=0}: points for the loser of any series</li>
 *   <li>{@code 2-1=2:1}: an override for one exact score, written winner's games - loser's games,
 *       then winner's points : loser's points. It beats win= and loss= for that score.</li>
 *   <li>{@code tiebreak=h2h>gd>buchholz}: what separates teams level on points, in priority order, joined with
 *       {@code >}. Criteria: {@code wins}, {@code md}, {@code gd}, {@code gf}, {@code h2h}, {@code h2hgd}, {@code buchholz}, {@code buchholzwr},
 *       {@code name}. Unlisted default criteria (wins, gd, gf) follow the listed ones, and {@code name}
 *       always decides last. See {@link TableRanker}.</li>
 * </ul>
 * Examples: {@code win=3} / {@code 2-0=3:0;2-1=2:1} / {@code 2-0=3:0;2-1=2:1;1-1=1:1}.
 */
public final class PointsRule {

    /** The default: 1 point per series win, nothing for a loss or a draw. */
    public static final PointsRule DEFAULT = new PointsRule(1, 0, 0, Map.of(), TableRanker.DEFAULT_ORDER);

    /** Every name the tiebreak= setting accepts. */
    static final List<String> TIEBREAK_CRITERIA =
            List.of("wins", "md", "gd", "gf", "h2h", "h2hgd", "buchholz", "buchholzwr", "name");

    private final int win;
    private final int draw;
    private final int loss;
    private final Map<String, int[]> scores; // "2-1" -> {winner points, loser points}
    private final List<String> tiebreak;     // after points; always ends with "name" unless the rule stops earlier

    private PointsRule(int win, int draw, int loss, Map<String, int[]> scores, List<String> tiebreak) {
        this.win = win;
        this.draw = draw;
        this.loss = loss;
        this.scores = scores;
        this.tiebreak = tiebreak;
    }

    /** Reads a rule. Blank gives {@link #DEFAULT}. Throws IllegalArgumentException with a readable reason. */
    public static PointsRule parse(String text) {
        if (text == null || text.isBlank()) return DEFAULT;
        int win = 1, draw = 0, loss = 0;
        Map<String, int[]> scores = new HashMap<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> tiebreak = TableRanker.DEFAULT_ORDER;
        for (String raw : text.split(";")) {
            String token = raw.trim();
            if (token.isEmpty()) continue;
            int eq = token.indexOf('=');
            if (eq < 0) throw new IllegalArgumentException("'" + token + "' needs an '=' (e.g. win=3 or 2-1=2:1)");
            String key = token.substring(0, eq).trim().toLowerCase(java.util.Locale.ROOT);
            String value = token.substring(eq + 1).trim();
            if (!seen.add(key)) throw new IllegalArgumentException("'" + key + "' is given twice");
            switch (key) {
                case "win" -> win = points(value, token);
                case "draw" -> draw = points(value, token);
                case "loss" -> loss = points(value, token);
                case "tiebreak" -> tiebreak = tiebreak(value, token);
                default -> {
                    if (!key.matches("\\d+-\\d+")) {
                        throw new IllegalArgumentException("unknown setting '" + key
                                + "' (use win, draw, loss, tiebreak, or a score like 2-1)");
                    }
                    String[] g = key.split("-");
                    if (Integer.parseInt(g[0]) <= Integer.parseInt(g[1])) {
                        throw new IllegalArgumentException("'" + key + "' must list the winner's games first, so "
                                + "the first number has to be bigger (a level score uses draw=)");
                    }
                    String[] p = value.split(":", -1);
                    if (p.length != 2) {
                        throw new IllegalArgumentException("'" + token + "' needs winnerPoints:loserPoints (e.g. " + key + "=2:1)");
                    }
                    scores.put(key, new int[] {points(p[0].trim(), token), points(p[1].trim(), token)});
                }
            }
        }
        return new PointsRule(win, draw, loss, Map.copyOf(scores), tiebreak);
    }

    /**
     * Reads "h2h>gd>buchholz". Criteria the rule does not list follow in the default order (wins, gd, gf) and
     * name decides last; a rule that ends with name stops there, so "h2h>name" means exactly that.
     */
    private static List<String> tiebreak(String value, String token) {
        List<String> listed = new ArrayList<>();
        for (String part : value.split(">", -1)) {
            String c = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (c.isEmpty()) throw new IllegalArgumentException("'" + token + "' has an empty criterion (use e.g. tiebreak=h2h>gd>gf)");
            if (!TIEBREAK_CRITERIA.contains(c)) {
                throw new IllegalArgumentException("unknown tiebreak criterion '" + c + "' (use " + String.join(", ", TIEBREAK_CRITERIA)
                        + "; points always come first)");
            }
            if (listed.contains(c)) throw new IllegalArgumentException("tiebreak criterion '" + c + "' is given twice");
            listed.add(c);
        }
        int nameAt = listed.indexOf("name");
        if (nameAt >= 0) {
            if (nameAt != listed.size() - 1) {
                throw new IllegalArgumentException("'name' has to be the last tiebreak criterion, because it always decides");
            }
            return List.copyOf(listed);
        }
        for (String d : TableRanker.DEFAULT_ORDER) if (!d.equals("name") && !listed.contains(d)) listed.add(d);
        listed.add("name");
        return List.copyOf(listed);
    }

    private static int points(String v, String token) {
        if (!v.matches("\\d{1,3}")) throw new IllegalArgumentException("'" + token + "' needs a whole number of points (0-999)");
        return Integer.parseInt(v);
    }

    /** Points for the team that won a series {@code winnerGames}-{@code loserGames}. */
    public int winnerPoints(int winnerGames, int loserGames) {
        int[] s = scores.get(winnerGames + "-" + loserGames);
        return s != null ? s[0] : win;
    }

    /** Points for the team that lost a series {@code winnerGames}-{@code loserGames}. */
    public int loserPoints(int winnerGames, int loserGames) {
        int[] s = scores.get(winnerGames + "-" + loserGames);
        return s != null ? s[1] : loss;
    }

    /** Points for each team when a series ends level. */
    public int drawPoints() {
        return draw;
    }

    /** The tiebreak order after points, never empty and ending with "name" (default: wins, gd, gf, name). */
    public List<String> tiebreak() {
        return tiebreak;
    }
}
package jongrai;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Adds, replaces and removes one game draft in a drafts CSV for the admin page. Like {@link MatchEditor} it
 * touches only the one row: every other line, comment and line ending stays exactly as it was.
 *
 * A match's drafts live next to its match file: pro-matches.csv goes with pro-drafts.csv, and a national
 * event's matches.csv with its drafts.csv. Both use the same columns.
 */
public final class DraftEditor {

    private DraftEditor() {}

    /** Picks are stored in this lane order. */
    public static final List<String> LANES = List.of("EXP", "Jungle", "Mid", "Roam", "Gold");

    private static final Pattern DURATION = Pattern.compile("\\d{1,2}:[0-5]\\d");
    private static final Pattern PATCH = Pattern.compile("\\d+(\\.\\d+){1,3}");

    /**
     * What a draft is checked against: its match (id, the two teams, best-of), the hero roster (lower-case name
     * to the roster's spelling) and the arena maps.
     */
    public record Match(String id, String leagueId, String season, String team1, String team2, int bestOf,
                        Map<String, String> heroes, Set<String> maps) {}

    /** The drafts file that goes with a match file. */
    public static Path draftsFile(Path matchFile) {
        String name = matchFile.getFileName().toString();
        return matchFile.resolveSibling(name.equals("pro-matches.csv") ? "pro-drafts.csv" : "drafts.csv");
    }

    /** The match's drafts in the file, as column name to value, in file order. */
    public static List<Map<String, String>> rows(String text, String matchId) {
        List<Map<String, String>> out = new ArrayList<>();
        List<String> header = null;
        for (String line : text.split("\r?\n", -1)) {
            String t = line.replace("\uFEFF", "").trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            List<String> cells = Csv.split(t);
            if (header == null) { header = cells.stream().map(String::trim).toList(); continue; }
            int at = header.indexOf("match_id");
            if (at >= 0 && at < cells.size() && cells.get(at).trim().equals(matchId)) out.add(asMap(header, cells));
        }
        return out;
    }

    /**
     * Checks a draft sent from the admin page and returns the full row to store, in the file's column order.
     * Hero and map names are matched without regard to case and stored in the roster's spelling.
     */
    public static Map<String, String> clean(Match m, Map<String, String> req, List<String> header, String keepBlueSide)
            throws MatchEditor.Rejected {
        if (isOpen(m.team1()) || isOpen(m.team2())) throw new MatchEditor.Rejected("Set both teams of the match before adding its drafts.");
        for (Map.Entry<String, String> e : req.entrySet()) {
            if (e.getValue() != null && (e.getValue().contains("\n") || e.getValue().contains("\r"))) {
                throw new MatchEditor.Rejected("Line breaks are not allowed in " + e.getKey() + ".");
            }
        }
        int game = number(req.get("game_number"), "Game number");
        int most = m.bestOf() > 0 ? m.bestOf() : 9;
        if (game < 1 || game > most) throw new MatchEditor.Rejected("Game number must be between 1 and " + most + " for this match.");

        String blue = text(req, "blue_team_id"), red = text(req, "red_team_id");
        Set<String> sides = Set.of(m.team1(), m.team2());
        if (!sides.contains(blue) || !sides.contains(red) || blue.equals(red)) {
            throw new MatchEditor.Rejected("Blue and red must be the match's two teams (" + m.team1() + " and " + m.team2() + "), one on each side.");
        }

        // No winner yet means the game is still being drafted or played: it may be saved with picks missing.
        // Once a winner is set, both sides need all five picks.
        String winner = text(req, "winner_team_id");
        if (!winner.isEmpty() && !winner.equals(blue) && !winner.equals(red)) throw new MatchEditor.Rejected("The winner must be one of the two teams.");
        int picks = winner.isEmpty() ? 0 : 5;
        Set<String> used = new HashSet<>();
        List<String> blueBans = heroes(m, req, "blue_bans", "Blue bans", 0, 5, used);
        List<String> redBans = heroes(m, req, "red_bans", "Red bans", 0, 5, used);
        List<String> bluePicks = heroes(m, req, "blue_picks", "Blue picks", picks, 5, used);
        List<String> redPicks = heroes(m, req, "red_picks", "Red picks", picks, 5, used);

        String asked = text(req, "map");
        String map = asked.isEmpty() ? "" : asked.equalsIgnoreCase("Default Map") ? "Default Map"
                : m.maps().stream().filter(x -> x.equalsIgnoreCase(asked)).findFirst().orElse(null);
        if (map == null) throw new MatchEditor.Rejected("'" + asked + "' is not an arena map.");
        String duration = text(req, "duration");
        if (!duration.isEmpty() && !DURATION.matcher(duration).matches()) throw new MatchEditor.Rejected("Duration must look like 16:31 (minutes:seconds).");
        String patch = text(req, "patch");
        if (!patch.isEmpty() && !PATCH.matcher(patch).matches()) throw new MatchEditor.Rejected("Patch must look like 2.2.36.");

        Map<String, String> values = new LinkedHashMap<>();
        values.put("draft_id", m.id() + "_g" + game);
        values.put("match_id", m.id());
        values.put("league_id", m.leagueId());
        values.put("season", m.season());
        values.put("game_number", String.valueOf(game));
        values.put("blue_team_id", blue);
        values.put("red_team_id", red);
        values.put("blue_bans", String.join(";", blueBans));
        values.put("red_bans", String.join(";", redBans));
        values.put("blue_picks", String.join(";", bluePicks));
        values.put("red_picks", String.join(";", redPicks));
        values.put("blue_side", keepBlueSide == null ? "" : keepBlueSide);
        values.put("winner_team_id", winner);
        values.put("patch", patch);
        values.put("map", map);
        values.put("duration", duration);
        values.put("mvp", text(req, "mvp"));

        Map<String, String> row = new LinkedHashMap<>();
        for (String col : header) row.put(col, values.getOrDefault(col, ""));
        for (String col : values.keySet()) {
            if (!header.contains(col) && !col.equals("blue_side")) throw new MatchEditor.Rejected("The drafts file has no '" + col + "' column.");
        }
        return row;
    }

    /**
     * The file text with the draft stored: a row with the same draft_id is replaced in place; a new row goes
     * among the match's drafts in game order (after its last earlier game, else before its first one), or at
     * the end of the file for a match's first draft. The file's own line ending is used.
     */
    public static String upsert(String text, Map<String, String> row) {
        String eol = text.contains("\r\n") ? "\r\n" : "\n";
        String id = row.get("draft_id"), match = row.get("match_id");
        int game = gameNumber(row.get("game_number"));
        String line = String.join(",", row.values().stream().map(MatchEditor::cell).toList());
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        List<String> header = null;
        int replace = -1, afterEarlier = -1, firstLater = -1;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).replace("\uFEFF", "").trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            List<String> cells = Csv.split(t);
            if (header == null) { header = cells.stream().map(String::trim).toList(); continue; }
            if (cells.get(0).trim().equals(id)) replace = i;
            int at = header.indexOf("match_id"), gn = header.indexOf("game_number");
            if (at < 0 || at >= cells.size() || !cells.get(at).trim().equals(match)) continue;
            int other = gn >= 0 && gn < cells.size() ? gameNumber(cells.get(gn)) : 0;
            if (other < game) afterEarlier = i;
            else if (firstLater < 0) firstLater = i;
        }
        if (replace >= 0) {
            lines.set(replace, line);
        } else if (afterEarlier >= 0) {
            lines.add(afterEarlier + 1, line);
        } else if (firstLater >= 0) {
            lines.add(firstLater, line);
        } else {
            int end = lines.size();
            while (end > 0 && lines.get(end - 1).isEmpty()) end--;     // keep the file's trailing newline(s) last
            lines.add(end, line);
        }
        return String.join(eol, lines);
    }

    /** The file text without the given draft. */
    public static String delete(String text, String draftId) throws MatchEditor.Rejected {
        String eol = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        boolean header = false;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).replace("\uFEFF", "").trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            if (!header) { header = true; continue; }
            if (Csv.split(t).get(0).trim().equals(draftId)) {
                lines.remove(i);
                return String.join(eol, lines);
            }
        }
        throw new MatchEditor.Rejected("Draft " + draftId + " is not in this file any more.");
    }

    /** The column names of a drafts file. */
    public static List<String> header(String text) {
        for (String line : text.split("\r?\n", -1)) {
            String t = line.replace("\uFEFF", "").trim();
            if (!t.isEmpty() && !t.startsWith("#")) return Csv.split(t).stream().map(String::trim).toList();
        }
        return List.of();
    }

    private static List<String> heroes(Match m, Map<String, String> req, String col, String what, int min, int max, Set<String> used)
            throws MatchEditor.Rejected {
        List<String> out = new ArrayList<>();
        for (String raw : text(req, col).split(";", -1)) {
            String name = raw.trim();
            if (name.isEmpty()) continue;
            String hero = m.heroes().get(name.toLowerCase(Locale.ROOT));
            if (hero == null) throw new MatchEditor.Rejected(what + ": '" + name + "' is not a hero.");
            if (!used.add(hero)) throw new MatchEditor.Rejected(hero + " appears twice in this draft. A hero can be picked or banned only once.");
            out.add(hero);
        }
        if (out.size() < min || out.size() > max) {
            throw new MatchEditor.Rejected(what + " need " + (min == max ? "exactly " + min : "at most " + max) + " heroes, found " + out.size()
                    + (min == max ? ". A game with a winner needs all five picks on both sides." : "."));
        }
        return out;
    }

    private static int gameNumber(String v) {
        try { return Integer.parseInt(v == null ? "" : v.trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static boolean isOpen(String team) {
        return team == null || team.isBlank() || team.equalsIgnoreCase("TBD") || team.equalsIgnoreCase("TBA");
    }

    private static String text(Map<String, String> req, String key) {
        String v = req.get(key);
        return v == null ? "" : v.trim();
    }

    private static int number(String v, String what) throws MatchEditor.Rejected {
        try {
            return Integer.parseInt(v == null ? "" : v.trim());
        } catch (NumberFormatException e) {
            throw new MatchEditor.Rejected(what + " must be a whole number.");
        }
    }

    private static Map<String, String> asMap(List<String> header, List<String> cells) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < header.size(); i++) m.put(header.get(i), i < cells.size() ? cells.get(i).trim() : "");
        return m;
    }
}

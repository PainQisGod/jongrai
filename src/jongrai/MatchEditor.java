package jongrai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Changes one match row inside a match CSV for the admin page, touching nothing else in the file:
 * other rows, comments, blank lines and line endings stay byte for byte as they were.
 *
 * Match files are every pro-matches.csv under data/*-seasons/ (templates excluded) and every
 * matches.csv under data/national-events/. They all share the same columns, named by the header row.
 */
public final class MatchEditor {

    private MatchEditor() {}

    /** The statuses the site understands for a match. */
    public static final List<String> STATUSES = List.of("scheduled", "live", "finished", "forfeit", "postponed", "cancelled");

    /** The columns the admin page may change. */
    public static final Set<String> EDITABLE = Set.of("team1_id", "team2_id", "team1_score", "team2_score", "status", "scheduled_time", "mvp");

    /** A match found in a data file: which file (relative to the data folder's parent, with "/") and its current cells by column name. */
    public record Found(Path file, String repoPath, Map<String, String> cells) {}

    /** Thrown for a change the admin made that cannot be saved; the message is shown to them as it is. */
    public static final class Rejected extends Exception {
        private static final long serialVersionUID = 1L;

        public Rejected(String message) { super(message); }
    }

    /** Every match file under home/data, in a stable order. */
    public static List<Path> matchFiles(Path home) throws IOException {
        Path data = home.resolve("data");
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(data)) {
            for (Path dir : s.filter(Files::isDirectory).sorted().toList()) {
                String name = dir.getFileName().toString();
                if (name.endsWith("-seasons")) {
                    try (Stream<Path> seasons = Files.list(dir)) {
                        seasons.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().equals("template")).sorted()
                                .map(p -> p.resolve("pro-matches.csv")).filter(Files::isRegularFile).forEach(files::add);
                    }
                } else if (name.equals("national-events")) {
                    try (Stream<Path> w = Files.walk(dir, 3)) {
                        w.filter(p -> p.getFileName().toString().equals("matches.csv")).filter(Files::isRegularFile).sorted().forEach(files::add);
                    }
                }
            }
        }
        return files;
    }

    /** The repository path of a file under home, with forward slashes ("data/pro-seasons/2026-split-2/pro-matches.csv"). */
    public static String repoPath(Path home, Path file) {
        return home.relativize(file).toString().replace('\\', '/');
    }

    /** Finds a match by id in any match file, or null. */
    public static Found find(Path home, String matchId) throws IOException {
        if (matchId == null || matchId.isBlank()) return null;
        for (Path file : matchFiles(home)) {
            Map<String, String> cells = row(Files.readString(file), matchId);
            if (cells != null) return new Found(file, repoPath(home, file), cells);
        }
        return null;
    }

    /** The row for matchId in a file's text as column name to value, or null if the file has no such row. */
    public static Map<String, String> row(String text, String matchId) {
        List<String> header = null;
        for (String line : text.split("\r?\n", -1)) {
            String t = line.replace("\uFEFF", "").trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            List<String> cells = Csv.split(t);
            if (header == null) { header = cells.stream().map(String::trim).toList(); continue; }
            if (cells.get(0).trim().equals(matchId)) {
                Map<String, String> m = new LinkedHashMap<>();
                for (int i = 0; i < header.size(); i++) m.put(header.get(i), i < cells.size() ? cells.get(i).trim() : "");
                return m;
            }
        }
        return null;
    }

    /**
     * The file text with the given columns of one match row replaced. Every other line is returned exactly
     * as it was, and the changed row keeps the file's line ending. Throws Rejected if the row is missing or a
     * column name is unknown.
     */
    public static String apply(String text, String matchId, Map<String, String> changes) throws Rejected {
        List<String> header = null;
        StringBuilder out = new StringBuilder(text.length() + 32);
        boolean done = false;
        int start = 0;
        while (start < text.length()) {
            int nl = text.indexOf('\n', start);
            int end = nl < 0 ? text.length() : nl + 1;
            String full = text.substring(start, end);
            String eol = full.endsWith("\r\n") ? "\r\n" : full.endsWith("\n") ? "\n" : "";
            String line = full.substring(0, full.length() - eol.length());
            String t = line.replace("\uFEFF", "").trim();
            if (!done && !t.isEmpty() && !t.startsWith("#")) {
                List<String> cells = new ArrayList<>(Csv.split(line.replace("\uFEFF", "")));
                if (header == null) {
                    header = cells.stream().map(String::trim).toList();
                } else if (cells.get(0).trim().equals(matchId)) {
                    for (Map.Entry<String, String> c : changes.entrySet()) {
                        int i = header.indexOf(c.getKey());
                        if (i < 0) throw new Rejected("This file has no '" + c.getKey() + "' column.");
                        while (cells.size() <= i) cells.add("");
                        cells.set(i, c.getValue());
                    }
                    String bom = line.startsWith("\uFEFF") ? "\uFEFF" : "";
                    out.append(bom).append(String.join(",", cells.stream().map(MatchEditor::cell).toList())).append(eol);
                    done = true;
                    start = end;
                    continue;
                }
            }
            out.append(full);
            start = end;
        }
        if (!done) throw new Rejected("Match " + matchId + " is not in this file any more.");
        return out.toString();
    }

    /** A CSV field, quoted only when it has to be. */
    static String cell(String v) {
        return v.contains(",") || v.contains("\"") ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }

    /**
     * Checks a requested change against the match's current row and the team ids allowed for its season, and
     * returns the cleaned column values to write. Only columns that actually change are returned.
     */
    public static Map<String, String> clean(Map<String, String> current, Map<String, String> requested, Set<String> teamIds) throws Rejected {
        Map<String, String> merged = new LinkedHashMap<>(current);
        Map<String, String> changes = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : requested.entrySet()) {
            if (!EDITABLE.contains(e.getKey())) continue;
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (v.contains("\n") || v.contains("\r")) throw new Rejected("Line breaks are not allowed in " + e.getKey() + ".");
            if (e.getKey().equals("status")) v = v.toLowerCase(Locale.ROOT);
            merged.put(e.getKey(), v);
        }

        String status = merged.getOrDefault("status", "");
        if (!STATUSES.contains(status)) throw new Rejected("Status must be one of " + String.join(", ", STATUSES) + ".");
        for (String col : List.of("team1_id", "team2_id")) {
            String id = merged.getOrDefault(col, "");
            boolean open = id.equalsIgnoreCase("TBD") || id.equalsIgnoreCase("TBA");
            if (!open && !teamIds.contains(id)) throw new Rejected("'" + id + "' is not a team in this season.");
        }
        String t1 = merged.getOrDefault("team1_id", ""), t2 = merged.getOrDefault("team2_id", "");
        if (t1.equals(t2) && !t1.equalsIgnoreCase("TBD") && !t1.equalsIgnoreCase("TBA")) throw new Rejected("A team cannot play itself.");

        int bo = number(merged.getOrDefault("best_of", ""), 0, "best_of");
        int s1 = number(merged.getOrDefault("team1_score", ""), 0, "Team 1 score");
        int s2 = number(merged.getOrDefault("team2_score", ""), 0, "Team 2 score");
        int need = bo > 0 ? bo / 2 + 1 : 99;          // games needed to win the series (BO2 can end 1-1)
        if (s1 > need || s2 > need || (bo > 0 && s1 + s2 > bo)) throw new Rejected("A best-of-" + bo + " cannot end " + s1 + "-" + s2 + ".");
        if (bo > 0 && Math.max(s1, s2) == need && Math.min(s1, s2) == need) throw new Rejected("Both teams cannot win the series.");
        boolean undecided = t1.equalsIgnoreCase("TBD") || t1.equalsIgnoreCase("TBA") || t2.equalsIgnoreCase("TBD") || t2.equalsIgnoreCase("TBA");
        if (status.equals("finished")) {
            if (undecided) throw new Rejected("Pick both teams before marking the match finished.");
            boolean over = bo % 2 == 1 ? Math.max(s1, s2) == need : (Math.max(s1, s2) == need || s1 + s2 == bo);
            if (bo > 0 && !over) throw new Rejected("A finished best-of-" + bo + " needs a winner (" + need + " wins)" + (bo % 2 == 0 ? " or all " + bo + " games played" : "") + ".");
        }
        if (status.equals("live") && undecided) throw new Rejected("Pick both teams before marking the match live.");
        merged.put("team1_score", String.valueOf(s1));
        merged.put("team2_score", String.valueOf(s2));
        if (status.equals("scheduled") && s1 == 0 && s2 == 0) {     // a scheduled match keeps the file's own blank-or-zero style
            merged.put("team1_score", current.getOrDefault("team1_score", "0").isBlank() ? "" : "0");
            merged.put("team2_score", current.getOrDefault("team2_score", "0").isBlank() ? "" : "0");
        }

        for (String col : EDITABLE) {
            if (!merged.containsKey(col) || !current.containsKey(col)) continue;
            if (!merged.get(col).equals(current.get(col))) changes.put(col, merged.get(col));
        }
        return changes;
    }

    private static int number(String v, int ifBlank, String what) throws Rejected {
        if (v.isBlank()) return ifBlank;
        try {
            int n = Integer.parseInt(v.trim());
            if (n < 0 || n > 9) throw new Rejected(what + " must be between 0 and 9.");
            return n;
        } catch (NumberFormatException e) {
            throw new Rejected(what + " must be a whole number.");
        }
    }
}

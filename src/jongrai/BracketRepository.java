package jongrai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loads optional, data-defined tournament brackets. Match records remain authoritative for scores
 * and results; this class only describes the bracket structure and resolves its participant slots.
 */
public final class BracketRepository {
    private final List<Bracket> brackets;
    private final Map<String, BracketMatch> bracketMatches;

    private BracketRepository(List<Bracket> brackets, Map<String, BracketMatch> bracketMatches) {
        this.brackets = List.copyOf(brackets);
        this.bracketMatches = Map.copyOf(bracketMatches);
    }

    /** Team id used in data for a slot whose team is not known yet. */
    public static final String TBA = "TBA";

    /** A source match from the event/league CSV. Scores are -1 when not recorded. */
    public record SourceMatch(String id, String scopeId, String season, String team1Id, String team2Id,
                              int team1Score, int team2Score, String status) {}
    /** A team and its optional group, used to validate fixed and group-qualified slots. */
    public record Team(String id, String groupId) {}
    /** Group standings are ordered best first; omit a group until its standings are final. */
    public record GroupRanking(String groupId, List<String> teamIds) {
        public GroupRanking { teamIds = List.copyOf(teamIds); }
    }
    public record Slot(String type, String id, String matchId, String groupId, int rank) {}
    public record BracketMatch(String matchId, String bracketId, String roundId, String roundName,
                               Slot team1, Slot team2) {}
    public record Round(String id, String name, int column, String lane, List<BracketMatch> matches) {
        public Round { matches = List.copyOf(matches); }
    }
    public record Bracket(String id, String name, String type, List<Round> rounds) {
        public Bracket { rounds = List.copyOf(rounds); }
    }
    public record Participant(String teamId, boolean bye, boolean resolved) {
        public static Participant unresolved() { return new Participant("", false, false); }
        public static Participant byeSlot() { return new Participant("", true, true); }
    }
    public record ResolvedMatch(BracketMatch definition, Participant team1, Participant team2,
                                SourceMatch result) {}

    /**
     * Missing files are intentionally handled by the caller: no config means no Bracket tab.
     * All structural and source-data errors are reported together as an IOException.
     */
    public static BracketRepository load(Path file, String scopeId, String season,
                                         List<SourceMatch> sourceMatches, List<Team> teams) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException(file + ": bracket config does not exist");
        final Object parsed;
        try {
            parsed = Json.parse(Files.readString(file));
        } catch (RuntimeException e) {
            throw new IOException(file + ": invalid bracket JSON: " + e.getMessage(), e);
        }
        List<String> errors = new ArrayList<>();
        Map<String, SourceMatch> source = new LinkedHashMap<>();
        for (SourceMatch m : sourceMatches) {
            if (source.putIfAbsent(m.id(), m) != null) errors.add("duplicate source match id '" + m.id() + "'");
        }
        Map<String, Team> teamMap = new LinkedHashMap<>();
        for (Team t : teams) {
            if (teamMap.putIfAbsent(t.id(), t) != null) errors.add("duplicate team id '" + t.id() + "'");
        }

        Map<String, Object> root = object(parsed, "root", errors);
        if (root != null) {
            allowed(root, Set.of("version", "brackets", "image", "imageTitle", "imageAlt"), "root", errors);
            if (!(root.get("version") instanceof Number n) || n.intValue() != 1 || n.doubleValue() != 1.0) {
                errors.add("root.version must be 1");
            }
            // These presentation fields are also declared in brackets.schema.json and consumed by
            // the web renderer. Validate them here so CI accepts the same config format as the UI.
            if (root.containsKey("image")) {
                Object image = root.get("image");
                if (!(image instanceof String path)
                        || !path.matches("/bracket/[A-Za-z0-9._/-]+\\.(?i:png|jpe?g|webp)")) {
                    errors.add("root.image must be a /bracket/ PNG, JPEG, or WebP path");
                }
            }
            for (String key : List.of("imageTitle", "imageAlt")) {
                if (root.containsKey(key)
                        && (!(root.get(key) instanceof String value) || value.isBlank())) {
                    errors.add("root." + key + " must be a non-empty string");
                }
            }
        }
        List<Object> rawBrackets = array(root == null ? null : root.get("brackets"), "root.brackets", errors);
        if (rawBrackets.isEmpty()) errors.add("root.brackets must contain at least one bracket");

        List<Bracket> brackets = new ArrayList<>();
        Map<String, BracketMatch> allMatches = new LinkedHashMap<>();
        Set<String> bracketIds = new HashSet<>();
        for (int bi = 0; bi < rawBrackets.size(); bi++) {
            String bp = "brackets[" + bi + "]";
            Map<String, Object> b = object(rawBrackets.get(bi), bp, errors);
            if (b == null) continue;
            allowed(b, Set.of("id", "name", "type", "rounds", "connectors"), bp, errors);
            String bid = requiredString(b, "id", bp, errors);
            String bname = requiredString(b, "name", bp, errors);
            String type = optionalString(b, "type", "custom");
            validId(bid, bp + ".id", errors);
            if (!bracketIds.add(bid)) errors.add(bp + ": duplicate bracket id '" + bid + "'");
            List<Object> rawRounds = array(b.get("rounds"), bp + ".rounds", errors);
            if (rawRounds.isEmpty()) errors.add(bp + ".rounds must contain at least one round");
            List<Round> rounds = new ArrayList<>();
            Set<String> roundIds = new HashSet<>();
            for (int ri = 0; ri < rawRounds.size(); ri++) {
                String rp = bp + ".rounds[" + ri + "]";
                Map<String, Object> r = object(rawRounds.get(ri), rp, errors);
                if (r == null) continue;
                allowed(r, Set.of("id", "name", "column", "lane", "matches"), rp, errors);
                String rid = requiredString(r, "id", rp, errors);
                String rname = requiredString(r, "name", rp, errors);
                int column = 0;
                if (r.containsKey("column")) {
                    if (r.get("column") instanceof Number n && n.doubleValue() == n.intValue() && n.intValue() >= 1) {
                        column = n.intValue();
                    } else errors.add(rp + ".column must be a positive integer");
                }
                String lane = optionalString(r, "lane", "");
                if (!lane.isEmpty() && !Set.of("upper", "lower", "qualifier", "final").contains(lane)) {
                    errors.add(rp + ".lane must be upper, lower, qualifier, or final");
                }
                validId(rid, rp + ".id", errors);
                if (!roundIds.add(rid)) errors.add(rp + ": duplicate round id '" + rid + "'");
                List<Object> rawMatches = array(r.get("matches"), rp + ".matches", errors);
                List<BracketMatch> matches = new ArrayList<>();
                for (int mi = 0; mi < rawMatches.size(); mi++) {
                    String mp = rp + ".matches[" + mi + "]";
                    Map<String, Object> m = object(rawMatches.get(mi), mp, errors);
                    if (m == null) continue;
                    allowed(m, Set.of("match_id", "team1", "team2", "label"), mp, errors);   // label: optional caption shown above the match
                    String mid = requiredString(m, "match_id", mp, errors);
                    validId(mid, mp + ".match_id", errors);
                    Slot one = parseSlot(m.get("team1"), mp + ".team1", errors);
                    Slot two = parseSlot(m.get("team2"), mp + ".team2", errors);
                    BracketMatch bm = new BracketMatch(mid, bid, rid, rname, one, two);
                    if (allMatches.putIfAbsent(mid, bm) != null) errors.add(mp + ": duplicate bracket match id '" + mid + "'");
                    matches.add(bm);
                    SourceMatch sm = source.get(mid);
                    if (sm == null) errors.add(mp + ": source match '" + mid + "' does not exist");
                    else if (!sm.scopeId().equals(scopeId) || !sm.season().equals(season)) {
                        errors.add(mp + ": source match '" + mid + "' belongs to " + sm.scopeId() + "/" + sm.season()
                                + ", expected " + scopeId + "/" + season);
                    }
                }
                rounds.add(new Round(rid, rname, column, lane, matches));
            }
            brackets.add(new Bracket(bid, bname, type, rounds));
        }

        for (BracketMatch m : allMatches.values()) {
            validateSlot(m.team1(), m.matchId() + ".team1", allMatches, source, teamMap, errors);
            validateSlot(m.team2(), m.matchId() + ".team2", allMatches, source, teamMap, errors);
        }
        Map<String, Integer> visit = new HashMap<>();
        for (String id : allMatches.keySet()) detectCycle(id, allMatches, visit, new ArrayList<>(), errors);
        if (!errors.isEmpty()) throw new IOException(file + ": invalid bracket config:\n - " + String.join("\n - ", errors));
        return new BracketRepository(brackets, allMatches);
    }

    public List<Bracket> brackets() { return brackets; }
    public List<BracketMatch> matches() { return List.copyOf(bracketMatches.values()); }
    public BracketMatch match(String id) { return bracketMatches.get(id); }

    /** Resolve all slots against the latest source results and optional finalized group tables. */
    public List<ResolvedMatch> resolve(List<SourceMatch> sourceMatches, List<GroupRanking> rankings) {
        Map<String, SourceMatch> source = new HashMap<>();
        sourceMatches.forEach(m -> source.put(m.id(), m));
        Map<String, List<String>> groups = new HashMap<>();
        rankings.forEach(g -> groups.put(g.groupId(), g.teamIds()));
        List<ResolvedMatch> result = new ArrayList<>();
        for (Bracket bracket : brackets) for (Round round : bracket.rounds()) for (BracketMatch match : round.matches()) {
            SourceMatch sourceMatch = source.get(match.matchId());
            result.add(new ResolvedMatch(match, resolveSlot(match.team1(), source, groups),
                    resolveSlot(match.team2(), source, groups), sourceMatch));
        }
        return List.copyOf(result);
    }

    private static Participant resolveSlot(Slot slot, Map<String, SourceMatch> source,
                                           Map<String, List<String>> groups) {
        if (slot == null) return Participant.unresolved();
        return switch (slot.type()) {
            case "bye" -> Participant.byeSlot();
            case "team" -> new Participant(slot.id(), false, true);
            case "group_rank" -> {
                List<String> table = groups.get(slot.groupId());
                yield table != null && table.size() >= slot.rank()
                        ? new Participant(table.get(slot.rank() - 1), false, true) : Participant.unresolved();
            }
            case "winner", "loser" -> {
                SourceMatch m = source.get(slot.matchId());
                if (!completed(m) || m.team1Score() == m.team2Score()) yield Participant.unresolved();
                boolean firstWon = m.team1Score() > m.team2Score();
                String id = slot.type().equals("winner")
                        ? (firstWon ? m.team1Id() : m.team2Id())
                        : (firstWon ? m.team2Id() : m.team1Id());
                yield id == null || id.isBlank() ? Participant.unresolved() : new Participant(id, false, true);
            }
            default -> Participant.unresolved();
        };
    }

    private static void validateSlot(Slot slot, String path, Map<String, BracketMatch> definitions,
                                     Map<String, SourceMatch> source, Map<String, Team> teams, List<String> errors) {
        if (slot == null) return;
        switch (slot.type()) {
            case "team" -> {
                // "TBA" is the placeholder for a team that is not known yet; it shows as TBA until the data names the team.
                if (!slot.id().equalsIgnoreCase(TBA) && !teams.containsKey(slot.id())) errors.add(path + ": unknown team '" + slot.id() + "'");
            }
            case "winner", "loser" -> {
                if (!definitions.containsKey(slot.matchId())) errors.add(path + ": references unknown bracket match '" + slot.matchId() + "'");
                if (!source.containsKey(slot.matchId())) errors.add(path + ": referenced source match '" + slot.matchId() + "' does not exist");
            }
            case "group_rank" -> {
                if (teams.values().stream().noneMatch(t -> slot.groupId().equals(t.groupId()))) {
                    errors.add(path + ": unknown or empty group '" + slot.groupId() + "'");
                }
                long groupSize = teams.values().stream().filter(t -> slot.groupId().equals(t.groupId())).count();
                if (slot.rank() > groupSize) errors.add(path + ": rank " + slot.rank() + " exceeds group '" + slot.groupId() + "' size " + groupSize);
            }
            case "bye" -> { }
            default -> errors.add(path + ": unsupported slot type '" + slot.type() + "'");
        }
    }

    private static void detectCycle(String id, Map<String, BracketMatch> definitions, Map<String, Integer> visit,
                                    List<String> stack, List<String> errors) {
        int state = visit.getOrDefault(id, 0);
        if (state == 2) return;
        if (state == 1) {
            errors.add("bracket progression contains a cycle: " + String.join(" -> ", stack) + " -> " + id);
            return;
        }
        visit.put(id, 1);
        stack.add(id);
        BracketMatch m = definitions.get(id);
        if (m != null) for (Slot slot : new Slot[]{m.team1(), m.team2()}) {
            if (slot != null && (slot.type().equals("winner") || slot.type().equals("loser"))
                    && definitions.containsKey(slot.matchId())) {
                detectCycle(slot.matchId(), definitions, visit, stack, errors);
            }
        }
        stack.remove(stack.size() - 1);
        visit.put(id, 2);
    }

    private static boolean completed(SourceMatch m) {
        return m != null && m.status() != null && Set.of("finished", "completed", "forfeit").contains(m.status().toLowerCase());
    }
    private static Slot parseSlot(Object value, String path, List<String> errors) {
        Map<String, Object> s = object(value, path, errors);
        if (s == null) return null;
        String type = requiredString(s, "type", path, errors);
        return switch (type) {
            case "team" -> {
                allowed(s, Set.of("type", "id"), path, errors);
                String id = requiredString(s, "id", path, errors);
                validId(id, path + ".id", errors);
                yield new Slot(type, id, "", "", 0);
            }
            case "winner", "loser" -> {
                allowed(s, Set.of("type", "match_id"), path, errors);
                String id = requiredString(s, "match_id", path, errors);
                validId(id, path + ".match_id", errors);
                yield new Slot(type, "", id, "", 0);
            }
            case "group_rank" -> {
                allowed(s, Set.of("type", "group_id", "rank"), path, errors);
                String group = requiredString(s, "group_id", path, errors);
                validId(group, path + ".group_id", errors);
                int rank = s.get("rank") instanceof Number n && n.doubleValue() == n.intValue() ? n.intValue() : 0;
                if (rank < 1) errors.add(path + ".rank must be a positive integer");
                yield new Slot(type, "", "", group, rank);
            }
            case "bye" -> {
                allowed(s, Set.of("type"), path, errors);
                yield new Slot(type, "", "", "", 0);
            }
            default -> {
                errors.add(path + ".type is unsupported: '" + type + "'");
                yield null;
            }
        };
    }
    private static Map<String, Object> object(Object v, String path, List<String> errors) {
        if (v instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, value) -> { if (k instanceof String key) out.put(key, value); });
            return out;
        }
        errors.add(path + " must be an object");
        return null;
    }
    private static List<Object> array(Object v, String path, List<String> errors) {
        if (v instanceof List<?> list) return new ArrayList<>(list);
        errors.add(path + " must be an array");
        return List.of();
    }
    private static String requiredString(Map<String, Object> map, String key, String path, List<String> errors) {
        Object value = map.get(key);
        if (value instanceof String s && !s.isBlank()) return s;
        errors.add(path + "." + key + " must be a non-empty string");
        return "";
    }
    private static String optionalString(Map<String, Object> map, String key, String fallback) {
        Object value = map.get(key);
        return value instanceof String s && !s.isBlank() ? s : fallback;
    }
    private static void allowed(Map<String, Object> map, Set<String> allowed, String path, List<String> errors) {
        for (String key : map.keySet()) if (!allowed.contains(key)) errors.add(path + ": unknown property '" + key + "'");
    }
    private static void validId(String id, String path, List<String> errors) {
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]*")) errors.add(path + " is not a valid id: '" + id + "'");
    }
}

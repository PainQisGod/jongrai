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
 * National-team events: {@code data/national-events/events.csv} lists every event, and each row's data_path names the
 * folder that holds its {@code teams.csv}, {@code matches.csv}, {@code drafts.csv} and optional {@code brackets.json}.
 * Matches and drafts use the club column layouts, so they load into the same records and standings use the same
 * calculation as club competitions ({@link ProLeagueRepository#table}). The national event id plays the role of the
 * club competition id.
 *
 * <p>The files are re-read when any of them changes ({@link #current(Path)}), so editing an event's CSV shows up on the
 * next page load without restarting the server, as it always has for national events.
 */
public final class NationalRepository {

    private static final Set<String> STATUSES = Set.of("scheduled", "ongoing", "active", "live", "completed", "cancelled", "postponed");

    private final List<NationalEvent> events;
    private final Map<String, List<NationalTeam>> teams;
    private final Map<String, List<ProLeagueRepository.ProMatch>> matches;
    private final Map<String, List<ProLeagueRepository.ProDraft>> drafts;
    private final Map<String, Path> brackets;
    private final Map<String, String> eventErrors;     // event id -> why its teams or matches could not be read
    private final List<String> problems;               // every data problem found, for the startup warnings

    private NationalRepository(List<NationalEvent> events, Map<String, List<NationalTeam>> teams,
                               Map<String, List<ProLeagueRepository.ProMatch>> matches,
                               Map<String, List<ProLeagueRepository.ProDraft>> drafts, Map<String, Path> brackets,
                               Map<String, String> eventErrors, List<String> problems) {
        this.events = events;
        this.teams = teams;
        this.matches = matches;
        this.drafts = drafts;
        this.brackets = brackets;
        this.eventErrors = eventErrors;
        this.problems = problems;
    }

    /** One national event: a row of events.csv. */
    public record NationalEvent(String id, String group, String name, String edition, String host, String startDate,
                                String endDate, String status, String dataPath, String logo, String pointsRule) {}

    /** One national team entered in one event: a row of that event's teams.csv. */
    public record NationalTeam(String id, String eventId, String countryCode, String countryName, String teamName,
                               String coach, String status, String group) {

        /** The name shown and sorted on: the country, else the team name, else the id. */
        public String displayName() {
            return !countryName.isBlank() ? countryName : !teamName.isBlank() ? teamName : id;
        }
    }

    // ---- loading -------------------------------------------------------------------------------------------------

    /**
     * Loads every event under {@code root} (the data/national-events folder). A broken events.csv fails the whole load
     * with "file:line: reason". A problem inside one event's folder is kept to that event: bad teams or matches mark the
     * event as broken ({@link #eventError}), bad drafts leave it without drafts, and a game length that cannot be read
     * is left blank. Every such problem is listed by {@link #problems()}.
     */
    public static NationalRepository load(Path root) throws IOException {
        root = root.normalize();
        List<NationalEvent> events = new ArrayList<>();
        Map<String, List<NationalTeam>> teams = new LinkedHashMap<>();
        Map<String, List<ProLeagueRepository.ProMatch>> matches = new LinkedHashMap<>();
        Map<String, List<ProLeagueRepository.ProDraft>> drafts = new LinkedHashMap<>();
        Map<String, Path> brackets = new LinkedHashMap<>();
        Map<String, String> eventErrors = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        Set<String> ids = new HashSet<>(), paths = new HashSet<>(), matchIds = new HashSet<>();
        Path index = root.resolve("events.csv");
        if (!Files.isRegularFile(index)) return new NationalRepository(List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), List.of());

        for (Csv.Row r : rows(index, 9, "event_id")) {
            NationalEvent e = new NationalEvent(r.text(0), r.text(1), r.text(2), r.text(3), r.text(4), r.text(5),
                    r.text(6), r.text(7).toLowerCase(Locale.ROOT), r.text(8), r.text(9), r.text(10));
            if (e.id().isBlank()) throw r.fail("event_id is blank");
            if (!ids.add(e.id())) throw r.fail("duplicate event_id '" + e.id() + "'");
            if (!STATUSES.contains(e.status())) throw r.fail("unknown status '" + r.text(7) + "' (use one of " + String.join(", ", STATUSES) + ")");
            try {
                PointsRule.parse(e.pointsRule());
            } catch (IllegalArgumentException ex) {
                throw r.fail("column 11 (points_rule): " + ex.getMessage());
            }
            Path folder = root.resolve(e.dataPath()).normalize();
            if (e.dataPath().isBlank() || Path.of(e.dataPath()).isAbsolute() || !folder.startsWith(root) || folder.equals(root)
                    || !Files.isDirectory(folder)) {
                throw r.fail("data_path '" + e.dataPath() + "' of event " + e.id() + " is not a folder under " + root);
            }
            if (!paths.add(folder.toString())) throw r.fail("data_path '" + e.dataPath() + "' is already used by another event");
            events.add(e);

            try {
                teams.put(e.id(), loadTeams(folder, e));
                matches.put(e.id(), loadMatches(folder, e, matchIds));
            } catch (IOException ex) {
                teams.put(e.id(), List.of());
                matches.put(e.id(), List.of());
                eventErrors.put(e.id(), ex.getMessage());
                problems.add("national event " + e.id() + ": " + ex.getMessage());
            }
            try {
                drafts.put(e.id(), loadDrafts(folder, e, problems));
            } catch (IOException ex) {
                drafts.put(e.id(), List.of());
                problems.add("national event " + e.id() + " drafts not loaded: " + ex.getMessage());
            }

            Path bracket = folder.resolve("brackets.json");
            if (Files.isRegularFile(bracket)) brackets.put(e.id(), bracket);
        }
        return new NationalRepository(List.copyOf(events), teams, matches, drafts, brackets, eventErrors, List.copyOf(problems));
    }

    private static List<NationalTeam> loadTeams(Path folder, NationalEvent e) throws IOException {
        List<NationalTeam> eventTeams = new ArrayList<>();
        Set<String> teamIds = new HashSet<>();
        for (Csv.Row t : rows(required(folder.resolve("teams.csv")), 4, "team_id")) {
            NationalTeam team = new NationalTeam(t.text(0), t.text(1).isBlank() ? e.id() : t.text(1),
                    t.text(2).toUpperCase(Locale.ROOT), t.text(3), t.text(4), t.text(5),
                    t.text(6).isBlank() ? "active" : t.text(6), t.text(7));
            if (team.id().isBlank()) throw t.fail("team_id is blank");
            if (!team.eventId().equals(e.id())) throw t.fail("event_id '" + team.eventId() + "' should be " + e.id());
            if (!teamIds.add(team.id())) throw t.fail("duplicate team_id '" + team.id() + "'");
            eventTeams.add(team);
        }
        return List.copyOf(eventTeams);
    }

    private static List<ProLeagueRepository.ProMatch> loadMatches(Path folder, NationalEvent e, Set<String> matchIds) throws IOException {
        List<ProLeagueRepository.ProMatch> eventMatches = new ArrayList<>();
        for (Csv.Row m : Csv.read(required(folder.resolve("matches.csv")), 13)) {
            ProLeagueRepository.ProMatch match = new ProLeagueRepository.ProMatch(m.text(0), m.text(1), m.text(2),
                    m.integer(3, 0), m.integer(4, 0), m.text(5), m.text(6), m.integer(7, -1), m.integer(8, -1),
                    m.text(9).toLowerCase(Locale.ROOT), m.text(10), m.text(11), m.text(12), m.integer(13, 0), m.text(14),
                    m.text(15), m.text(16));
            if (match.id().isBlank()) throw m.fail("match_id is blank");
            if (!match.leagueId().equals(e.id())) throw m.fail("league_id must match event_id " + e.id());
            if (!matchIds.add(match.id())) throw m.fail("duplicate match '" + match.id() + "'");
            eventMatches.add(match);
        }
        eventMatches.sort(Comparator.comparing(ProLeagueRepository.ProMatch::scheduledTime));
        return List.copyOf(eventMatches);
    }

    private static List<ProLeagueRepository.ProDraft> loadDrafts(Path folder, NationalEvent e, List<String> problems) throws IOException {
        List<ProLeagueRepository.ProDraft> eventDrafts = new ArrayList<>();
        Path draftFile = folder.resolve("drafts.csv");
        if (!Files.isRegularFile(draftFile) || Files.size(draftFile) == 0) return List.of();
        for (Csv.Row d : Csv.read(draftFile, 16)) {
            int duration;
            try {
                duration = ProLeagueRepository.duration(d, 15);
            } catch (IOException ex) {                          // keep the game; only its length is unreadable
                duration = -1;
                problems.add(ex.getMessage());
            }
            ProLeagueRepository.ProDraft draft = new ProLeagueRepository.ProDraft(d.text(0), d.text(1), d.text(2),
                    d.text(3), d.integer(4, 0), d.text(5), d.text(6), d.list(7), d.list(8), d.list(9), d.list(10),
                    d.text(11).equals("1"), d.text(12), d.text(13), d.text(14), duration, d.text(16));
            if (!draft.leagueId().equals(e.id())) throw d.fail("league_id must match event_id " + e.id());
            eventDrafts.add(draft);
        }
        return List.copyOf(eventDrafts);
    }

    private static Path required(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException(file + ": missing required file");
        return file;
    }

    /**
     * Reads a file that has a column-name row (the current format). Older national files kept their column names in
     * a "#" comment, so a file whose first row is data is still read the old way.
     */
    private static List<Csv.Row> rows(Path file, int required, String headerName) throws IOException {
        for (String line : Files.readAllLines(file)) {
            String l = line.startsWith("﻿") ? line.substring(1) : line;
            if (l.isBlank() || l.startsWith("#")) continue;
            List<String> cells = Csv.split(l);
            boolean header = !cells.isEmpty() && cells.get(0).trim().equalsIgnoreCase(headerName);
            return header ? Csv.read(file, required) : Csv.readRows(file, required, headerName);
        }
        return List.of();
    }

    // ---- change-aware cache ------------------------------------------------------------------------------------

    private static final Object LOCK = new Object();
    private static Path cachedRoot;
    private static String cachedStamp;
    private static NationalRepository cached;

    /** The repository for {@code root}, re-read only when a file under it was added, removed or changed. */
    public static NationalRepository current(Path root) throws IOException {
        String stamp = stamp(root);
        synchronized (LOCK) {
            if (cached == null || !root.equals(cachedRoot) || !stamp.equals(cachedStamp)) {
                NationalRepository fresh = load(root);
                cached = fresh;
                cachedRoot = root;
                cachedStamp = stamp;
            }
            return cached;
        }
    }

    private static String stamp(Path root) throws IOException {
        if (!Files.isDirectory(root)) return "";
        StringBuilder sb = new StringBuilder();
        try (var walk = Files.walk(root, 4)) {
            for (Path p : walk.filter(Files::isRegularFile).sorted().toList()) {
                sb.append(p).append('|').append(Files.getLastModifiedTime(p).toMillis()).append('|').append(Files.size(p)).append('\n');
            }
        }
        return sb.toString();
    }

    // ---- queries -------------------------------------------------------------------------------------------------

    /** Why an event's teams or matches could not be read, or null when they loaded. */
    public String eventError(String eventId) {
        return eventErrors.get(eventId);
    }

    /** Every problem found while loading, one line each ("file:line: reason"). */
    public List<String> problems() {
        return problems;
    }

    /** Every event, in events.csv order. */
    public List<NationalEvent> events() {
        return events;
    }

    public NationalEvent event(String id) {
        return events.stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
    }

    /**
     * The event for a competition and season as the club pages name them: the event group (for example "iesf")
     * and the edition ("2025 (Men)"). This lets national events answer on the same endpoints as club
     * competitions; null when no event matches.
     */
    public NationalEvent event(String group, String edition) {
        return events.stream().filter(e -> e.group().equals(group) && e.edition().equals(edition)).findFirst().orElse(null);
    }

    public List<NationalTeam> teams(String eventId) {
        return teams.getOrDefault(eventId, List.of());
    }

    /** One event's series, in scheduled-time order. */
    public List<ProLeagueRepository.ProMatch> matches(String eventId) {
        return matches.getOrDefault(eventId, List.of());
    }

    public List<ProLeagueRepository.ProDraft> drafts(String eventId) {
        return drafts.getOrDefault(eventId, List.of());
    }

    /** Every recorded game of every national event. */
    public List<ProLeagueRepository.ProDraft> allDrafts() {
        return drafts.values().stream().flatMap(List::stream).toList();
    }

    /** The event's brackets.json, or null when it has none. */
    public Path bracketFile(String eventId) {
        return brackets.get(eventId);
    }

    /** The extra standings stages of an event (the distinct non-blank stage values of its matches). */
    public List<String> stages(String eventId) {
        return ProLeagueRepository.stagesOf(matches(eventId));
    }

    /** One standings stage of an event; "" is the main group table. Same rules as the club tables. */
    public List<ProLeagueRepository.ProStanding> standings(String eventId, String stage) {
        return standings(eventId, stage, 0);
    }

    /** One event standings stage as it stood after {@code throughWeek}; a non-positive value includes all weeks. */
    public List<ProLeagueRepository.ProStanding> standings(String eventId, String stage, int throughWeek) {
        NationalEvent e = event(eventId);
        if (e == null) return List.of();
        String season = matches(eventId).isEmpty() ? "" : matches(eventId).get(0).season();
        List<ProLeagueRepository.Entrant> entrants = teams(eventId).stream()
                .map(t -> new ProLeagueRepository.Entrant(t.id(), t.displayName(), t.group())).toList();
        List<ProLeagueRepository.ProMatch> eventMatches = matches(eventId);
        if (throughWeek > 0) eventMatches = eventMatches.stream().filter(m -> m.week() <= throughWeek).toList();
        return ProLeagueRepository.table(eventId, season, entrants, eventMatches, PointsRule.parse(e.pointsRule()), stage);
    }

    /** The main table plus every stage table, in that order. */
    public List<ProLeagueRepository.ProStanding> allStandings(String eventId) {
        List<ProLeagueRepository.ProStanding> rows = new ArrayList<>(standings(eventId, ""));
        for (String stage : stages(eventId)) rows.addAll(standings(eventId, stage));
        return rows;
    }

    /**
     * Warnings for data that does not add up: matches or drafts naming a team the event does not list, drafts for a
     * match that does not exist, and unknown heroes. Bracket files are checked by WebServer.validateBracketConfigs.
     */
    public List<String> validate(Set<String> heroKeys) {
        List<String> warnings = new ArrayList<>(problems);
        for (NationalEvent e : events) {
            Set<String> teamIds = new HashSet<>();
            teams(e.id()).forEach(t -> teamIds.add(t.id()));
            Set<String> matchIds = new HashSet<>();
            for (ProLeagueRepository.ProMatch m : matches(e.id())) {
                matchIds.add(m.id());
                for (String id : List.of(m.team1Id(), m.team2Id())) {
                    if (!ProLeagueRepository.isUnresolvedTeamId(id) && !teamIds.contains(id)) {
                        warnings.add("national match " + m.id() + " names unknown team '" + id + "'");
                    }
                }
            }
            for (ProLeagueRepository.ProDraft d : drafts(e.id())) {
                if (!matchIds.contains(d.matchId())) warnings.add("national draft " + d.id() + " is for unknown match '" + d.matchId() + "'");
                if (heroKeys != null) {
                    for (List<String> part : List.of(d.blueBans(), d.redBans(), d.bluePicks(), d.redPicks())) {
                        for (String hero : part) {
                            if (!heroKeys.contains(hero.toLowerCase(Locale.ROOT))) {
                                warnings.add("national draft " + d.id() + " names unknown hero '" + hero + "'");
                            }
                        }
                    }
                }
            }
        }
        return warnings;
    }

    /** The event's bracket, linked to its matches and teams; null when the event has no brackets.json. */
    public BracketRepository loadBracket(String eventId) throws IOException {
        Path config = bracketFile(eventId);
        if (config == null) return null;
        List<BracketRepository.SourceMatch> source = matches(eventId).stream()
                .map(m -> new BracketRepository.SourceMatch(m.id(), m.leagueId(), m.season(),
                        m.team1Id(), m.team2Id(), m.team1Score(), m.team2Score(), m.status())).toList();
        List<BracketRepository.Team> bracketTeams = teams(eventId).stream()
                .map(t -> new BracketRepository.Team(t.id(), t.group())).toList();
        String season = source.isEmpty() ? "" : source.get(0).season();
        return BracketRepository.load(config, eventId, season, source, bracketTeams);
    }
}

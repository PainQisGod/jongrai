package jongrai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Global map-based ELO ratings for national teams, linked across events by ISO country code. */
public final class NationEloRankingService {
    private final Path dataRoot;

    public NationEloRankingService(Path home) {
        this.dataRoot = home.resolve("data/national-events");
    }

    public Result calculate(Instant now) throws IOException {
        Map<String, Nation> nations = new LinkedHashMap<>();
        Map<String, Map<String, NationRegistration>> registrations = new LinkedHashMap<>();
        List<TimedMatch> ordered = new ArrayList<>();
        int skipped = 0;

        for (Csv.Row event : readRecords(dataRoot.resolve("events.csv"), 10)) {
            String eventId = event.text(0);
            String eventName = event.text(2);
            String dataPath = event.text(8);
            if (dataPath.isBlank() || Path.of(dataPath).isAbsolute() || dataPath.contains("..")) {
                throw event.fail("invalid data_path for event " + eventId);
            }
            Path folder = dataRoot.resolve(dataPath).normalize();
            Map<String, NationRegistration> eventTeams = new LinkedHashMap<>();
            for (Csv.Row row : readRecords(folder.resolve("teams.csv"), 8)) {
                String teamId = row.text(0), countryCode = row.text(2).toUpperCase(Locale.ROOT);
                String countryName = row.text(3);
                if (teamId.isBlank() || countryCode.length() != 2 || countryName.isBlank()) {
                    throw row.fail("team requires team_id, two-letter country_code and country_name");
                }
                Nation nation = nations.computeIfAbsent(countryCode, key -> new Nation(key, countryName));
                if (!nation.name.equals(countryName) && !nation.name.equalsIgnoreCase(countryName)) {
                    throw row.fail("country_code " + countryCode + " has inconsistent country names");
                }
                NationRegistration registration = new NationRegistration(nation, row.text(4).isBlank() ? countryName : row.text(4));
                if (eventTeams.putIfAbsent(teamId, registration) != null) throw row.fail("duplicate team_id " + teamId);
            }
            registrations.put(eventId, eventTeams);

            for (Csv.Row row : Csv.read(folder.resolve("matches.csv"), 15)) {
                String leagueId = row.text(1);
                if (!leagueId.equals(eventId)) throw row.fail("league_id must match event_id " + eventId);
                NationRegistration a = eventTeams.get(row.text(5)), b = eventTeams.get(row.text(6));
                Instant at = EloRankingService.parseTimestamp(row.text(11));
                if (at == null) at = EloRankingService.parseTimestamp(row.text(10));
                int first = row.integer(7, -1), second = row.integer(8, -1), bestOf = row.integer(13, 0);
                String status = row.text(9).toLowerCase(Locale.ROOT);
                boolean valid = (status.equals("finished") || status.equals("completed"))
                        && a != null && b != null && a.nation != b.nation && at != null
                        && first >= 0 && second >= 0 && first + second > 0 && first + second <= 7
                        && (bestOf <= 0 ? Math.max(first, second) <= 4
                        : first <= (bestOf == 2 ? 2 : (bestOf + 1) / 2)
                        && second <= (bestOf == 2 ? 2 : (bestOf + 1) / 2) && first + second <= bestOf);
                if (!valid) { skipped++; continue; }
                ordered.add(new TimedMatch(row.text(0), eventId, eventName, at, a.nation, b.nation, first, second));
            }
        }
        ordered.sort(Comparator.comparing(TimedMatch::at).thenComparing(TimedMatch::matchId));
        Map<String, State> states = new LinkedHashMap<>();
        Map<String, List<HistoryEntry>> history = new LinkedHashMap<>();
        for (TimedMatch match : ordered) {
            State a = states.computeIfAbsent(match.a.code, ignored -> new State());
            State b = states.computeIfAbsent(match.b.code, ignored -> new State());
            double beforeA = effectiveAt(a, match.at), beforeB = effectiveAt(b, match.at);
            int maps = match.scoreA + match.scoreB;
            double expectedA = EloRankingService.expectedScore(beforeA, beforeB);
            double changeA = EloRankingService.K_FACTOR * (match.scoreA - maps * expectedA);
            double afterA = beforeA + changeA, afterB = beforeB - changeA;
            a.rating = afterA; b.rating = afterB;
            a.lastMatch = match.at; b.lastMatch = match.at;
            a.mapWins += match.scoreA; a.mapLosses += match.scoreB;
            b.mapWins += match.scoreB; b.mapLosses += match.scoreA;
            a.mapsPlayed += maps; b.mapsPlayed += maps;
            a.seriesPlayed++; b.seriesPlayed++;
            history.computeIfAbsent(match.a.code, ignored -> new ArrayList<>()).add(
                    new HistoryEntry(match.matchId, match.at, match.b.name, match.eventName, match.eventId,
                            match.scoreA + "-" + match.scoreB, beforeA, afterA, afterA - beforeA, match.scoreA, match.scoreB));
            history.computeIfAbsent(match.b.code, ignored -> new ArrayList<>()).add(
                    new HistoryEntry(match.matchId, match.at, match.a.name, match.eventName, match.eventId,
                            match.scoreB + "-" + match.scoreA, beforeB, afterB, afterB - beforeB, match.scoreB, match.scoreA));
        }

        List<CountryRating> ratings = new ArrayList<>();
        // Only countries that actually participated in an included completed match belong
        // on the ranking. Event registrations without a rated match are not ELO entries.
        for (Map.Entry<String, State> entry : states.entrySet()) {
            Nation nation = nations.get(entry.getKey());
            State state = entry.getValue();
            double current = effectiveAt(state, now);
            long inactiveDays = state.lastMatch == null ? Long.MAX_VALUE : Math.max(0, Duration.between(state.lastMatch, now).toDays());
            String status = state.lastMatch == null ? "unranked" : inactiveDays >= EloRankingService.INACTIVE_AFTER_DAYS ? "inactive" : "active";
            ratings.add(new CountryRating(nation.code, nation.name, current, state.mapWins, state.mapLosses,
                    state.mapsPlayed, state.seriesPlayed, state.mapsPlayed == 0 ? 0 : (double) state.mapWins / state.mapsPlayed,
                    state.lastMatch == null ? "" : state.lastMatch.toString(), status,
                    state.mapsPlayed >= EloRankingService.MINIMUM_RATED_MAPS, 0));
        }
        ratings.sort(Comparator.comparing(CountryRating::qualified).reversed()
                .thenComparing(CountryRating::rating, Comparator.reverseOrder())
                .thenComparing(CountryRating::mapsPlayed, Comparator.reverseOrder())
                .thenComparing(CountryRating::countryName, String.CASE_INSENSITIVE_ORDER));
        int rank = 0;
        List<CountryRating> ranked = new ArrayList<>();
        for (CountryRating country : ratings) ranked.add(new CountryRating(country.countryCode, country.countryName,
                country.rating, country.mapWins, country.mapLosses, country.mapsPlayed, country.seriesPlayed,
                country.mapWinRate, country.lastMatch, country.status, country.qualified,
                country.qualified ? ++rank : 0));
        Map<String, List<HistoryEntry>> immutable = new LinkedHashMap<>();
        history.forEach((key, entries) -> immutable.put(key, List.copyOf(entries)));
        return new Result(now, List.copyOf(ranked), Map.copyOf(immutable), ordered.size(), skipped);
    }

    /** Event index and national team files use commented headers, so retain their first data row. */
    private static List<Csv.Row> readRecords(Path file, int required) throws IOException {
        List<Csv.Row> rows = new ArrayList<>();
        int width = -1;
        List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i == 0 && line.startsWith("\uFEFF")) line = line.substring(1);
            if (line.isBlank() || line.startsWith("#")) continue;
            List<String> cells = Csv.split(line);
            Csv.Row row = new Csv.Row(file, i + 1, List.copyOf(cells));
            if (cells.size() < required) throw row.fail("expected at least " + required + " fields, found " + cells.size());
            if (width < 0) width = cells.size();
            if (cells.size() != width) throw row.fail("expected " + width + " fields, found " + cells.size());
            rows.add(row);
        }
        return rows;
    }

    private static double effectiveAt(State state, Instant at) {
        if (state.lastMatch == null) return state.rating;
        double days = Math.max(0, Duration.between(state.lastMatch, at).toMillis() / 86_400_000.0);
        return EloRankingService.decayRating(state.rating, days);
    }

    private static final class Nation {
        final String code, name;
        Nation(String code, String name) { this.code = code; this.name = name; }
    }
    private record NationRegistration(Nation nation, String teamName) {}
    private record TimedMatch(String matchId, String eventId, String eventName, Instant at,
                              Nation a, Nation b, int scoreA, int scoreB) {}
    private static final class State {
        double rating = EloRankingService.STARTING_RATING;
        int mapWins, mapLosses, mapsPlayed, seriesPlayed;
        Instant lastMatch;
    }
    public record CountryRating(String countryCode, String countryName, double rating, int mapWins, int mapLosses,
                                int mapsPlayed, int seriesPlayed, double mapWinRate, String lastMatch,
                                String status, boolean qualified, int rank) {}
    public record HistoryEntry(String matchId, Instant date, String opponent, String eventName, String eventId,
                               String score, double ratingBefore, double ratingAfter, double change,
                               int mapsWon, int mapsLost) {}
    public record Result(Instant generatedAt, List<CountryRating> countries,
                         Map<String, List<HistoryEntry>> history, int includedMatches, int skippedMatches) {}
}

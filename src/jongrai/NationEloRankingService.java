package jongrai;

import java.io.IOException;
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
        return calculate(NationalRepository.current(dataRoot), now);
    }

    /** The ratings from already-loaded national event data. */
    public Result calculate(NationalRepository data, Instant now) throws IOException {
        Map<String, Nation> nations = new LinkedHashMap<>();
        List<TimedMatch> ordered = new ArrayList<>();
        int skipped = 0;

        for (NationalRepository.NationalEvent event : data.events()) {
            String eventId = event.id();
            String eventName = event.name();
            if (data.eventError(eventId) != null) {     // never rate from a half-read event
                throw new IOException("national event " + eventId + ": " + data.eventError(eventId));
            }
            Map<String, NationRegistration> eventTeams = new LinkedHashMap<>();
            for (NationalRepository.NationalTeam team : data.teams(eventId)) {
                String countryCode = team.countryCode(), countryName = team.countryName();
                if (countryCode.length() != 2 || countryName.isBlank()) {
                    throw new IOException("national event " + eventId + ", team " + team.id()
                            + ": team requires a two-letter country_code and a country_name");
                }
                Nation nation = nations.computeIfAbsent(countryCode, key -> new Nation(key, countryName));
                if (!nation.name.equalsIgnoreCase(countryName)) {
                    throw new IOException("national event " + eventId + ", team " + team.id()
                            + ": country_code " + countryCode + " has inconsistent country names");
                }
                eventTeams.put(team.id(), new NationRegistration(nation, team.teamName().isBlank() ? countryName : team.teamName()));
            }

            for (ProLeagueRepository.ProMatch row : data.matches(eventId)) {
                NationRegistration a = eventTeams.get(row.team1Id()), b = eventTeams.get(row.team2Id());
                Instant at = EloRankingService.parseTimestamp(row.completedTime());
                if (at == null) at = EloRankingService.parseTimestamp(row.scheduledTime());
                int first = row.team1Score(), second = row.team2Score(), bestOf = row.bestOf();
                String status = row.status();
                boolean valid = (status.equals("finished") || status.equals("completed"))
                        && a != null && b != null && a.nation != b.nation && at != null
                        && first >= 0 && second >= 0 && first + second > 0 && first + second <= 9
                        && (bestOf <= 0 ? Math.max(first, second) <= 4
                        : first <= (bestOf == 2 ? 2 : (bestOf + 1) / 2)
                        && second <= (bestOf == 2 ? 2 : (bestOf + 1) / 2) && first + second <= bestOf);
                if (!valid) { skipped++; continue; }
                ordered.add(new TimedMatch(row.id(), eventId, eventName, at, a.nation, b.nation, first, second));
            }
        }
        ordered.sort(Comparator.comparing(TimedMatch::at).thenComparing(TimedMatch::matchId));
        Map<String, State> states = new LinkedHashMap<>();
        Map<String, List<HistoryEntry>> history = new LinkedHashMap<>();
        for (TimedMatch match : ordered) {
            State a = states.computeIfAbsent(match.a.code, ignored -> new State());
            State b = states.computeIfAbsent(match.b.code, ignored -> new State());
            double beforeA = a.rating, beforeB = b.rating;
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
            double current = state.rating;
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
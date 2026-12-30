package jongrai;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static java.util.Map.entry;

/** Reproducible global, map-based ELO ratings derived from all archived professional matches. */
public final class EloRankingService {
    public static final double STARTING_RATING = 1500.0;
    /** Clubs never registered in a professional league or international event start lower, so academy and
        open-circuit teams that mostly play each other cannot drift above the professional field. */
    public static final double DEVELOPING_STARTING_RATING = 1400.0;
    /** K per map for professional and international play; other tiers use {@link CompetitionTier#defaultK()}. */
    public static final double K_FACTOR = 16.0;
    public static final double RATING_SCALE = 400.0;
    public static final int MINIMUM_RATED_MAPS = 10;
    public static final long INACTIVE_AFTER_DAYS = 365;
    private static final Pattern LOCAL_MATCH_TIME = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2})\\s*-?\\s*(\\d{1,2}:\\d{2})(?:\\s+([A-Z]{2,4}))$");
    private static final DateTimeFormatter LOCAL_MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd H:mm", Locale.ROOT);
    private static final DateTimeFormatter LOCAL_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd H:mm:ss", Locale.ROOT);
    private static final Map<String, ZoneOffset> TIME_ZONES = Map.ofEntries(
        entry("ICT", ZoneOffset.ofHours(7)),
        entry("WIB", ZoneOffset.ofHours(7)),
        entry("JST", ZoneOffset.ofHours(9)),
        entry("ULAT", ZoneOffset.ofHours(8)),
        entry("PHT", ZoneOffset.ofHours(8)),
        entry("MYT", ZoneOffset.ofHours(8)),
        entry("SGT", ZoneOffset.ofHours(8)),
        entry("CST", ZoneOffset.ofHours(8)),
        entry("MMT", ZoneOffset.ofHoursMinutes(6, 30)),
        entry("TRT", ZoneOffset.ofHours(3)),
        entry("AST", ZoneOffset.ofHours(3)),
        entry("CT", ZoneOffset.ofHours(-6)),
        entry("CEST", ZoneOffset.ofHours(2)),
        entry("KZT", ZoneOffset.ofHours(5)),
        entry("MSK", ZoneOffset.ofHours(3)));

    public Result calculate(ProLeagueRepository repository, Instant now) {
        Map<String, ProLeagueRepository.ProLeague> leagues = new LinkedHashMap<>();
        repository.allCompetitions().forEach(l -> leagues.putIfAbsent(l.id(), l));
        Map<String, ProLeagueRepository.ProTeam> registrations = new LinkedHashMap<>();
        Map<String, ProLeagueRepository.ProTeam> clubs = new LinkedHashMap<>();
        Map<String, Set<String>> clubCompetitions = new LinkedHashMap<>();   // the club's own leagues (any tier but international)
        Map<String, Set<String>> clubEvents = new LinkedHashMap<>();         // international events it entered
        Map<String, Set<String>> clubThirdParty = new LinkedHashMap<>();
        Map<String, ProLeagueRepository.ProTeam> clubHome = new LinkedHashMap<>(); // its first own-league registration
        Map<String, String> registrationClubs = new LinkedHashMap<>();
        Map<String, CompetitionTier> clubTier = new LinkedHashMap<>();   // the highest tier a club is registered in
        // When each registration last has a match, so a club is shown under its latest name and logo.
        Map<String, Instant> lastListed = new LinkedHashMap<>();
        for (ProLeagueRepository.ProMatch match : repository.allMatches()) {
            Instant at = matchInstant(match);
            if (at == null) continue;
            for (String teamId : new String[] {match.team1Id(), match.team2Id()}) {
                lastListed.merge(registrationKey(match.leagueId(), match.season(), teamId), at,
                        (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        Map<String, Instant> shownAt = new LinkedHashMap<>();
        for (ProLeagueRepository.ProTeam team : repository.allTeams()) {
            ProLeagueRepository.ProLeague league = leagues.get(team.leagueId());
            CompetitionTier tier = league == null ? CompetitionTier.PRO : league.tier();
            if (!tier.rated()) continue;                                    // unrated events never create or move a rating
            String registration = registrationKey(team.leagueId(), team.season(), team.id());
            String club = teamKey(team.clubId(), team.leagueId(), team.id());
            registrations.put(registration, team);
            registrationClubs.put(registration, club);
            Instant listed = lastListed.getOrDefault(registration, Instant.MIN);
            if (!clubs.containsKey(club) || listed.isAfter(shownAt.get(club))) {
                clubs.put(club, team);
                shownAt.put(club, listed);
            }
            clubTier.merge(club, tier, (a, b) -> a.ordinal() <= b.ordinal() ? a : b);
            String competitionName = league == null ? team.leagueId() : league.name();
            Map<String, Set<String>> names = tier == CompetitionTier.INTERNATIONAL ? clubEvents
                    : tier == CompetitionTier.THIRD_PARTY ? clubThirdParty : clubCompetitions;
            names.computeIfAbsent(club, ignored -> new LinkedHashSet<>()).add(competitionName);
            if (names == clubCompetitions) clubHome.putIfAbsent(club, team);
        }

        List<TimedMatch> ordered = new ArrayList<>();
        int skipped = 0, unrated = 0;
        for (ProLeagueRepository.ProMatch match : repository.allMatches()) {
            ProLeagueRepository.ProLeague competition = leagues.get(match.leagueId());
            if (competition != null && !competition.tier().rated()) {
                unrated++;
                continue;
            }
            Instant at = matchInstant(match);
            String registrationA = registrationKey(match.leagueId(), match.season(), match.team1Id());
            String registrationB = registrationKey(match.leagueId(), match.season(), match.team2Id());
            if (!eligible(match) || at == null || !registrationClubs.containsKey(registrationA)
                    || !registrationClubs.containsKey(registrationB)) {
                skipped++;
                continue;
            }
            ordered.add(new TimedMatch(match, at));
        }
        ordered.sort(Comparator.comparing(TimedMatch::at).thenComparing(t -> t.match().id()));

        Map<String, RatingState> states = new LinkedHashMap<>();
        Map<String, List<HistoryEntry>> history = new LinkedHashMap<>();
        for (TimedMatch timed : ordered) {
            ProLeagueRepository.ProMatch match = timed.match();
            String keyA = registrationClubs.get(registrationKey(match.leagueId(), match.season(), match.team1Id()));
            String keyB = registrationClubs.get(registrationKey(match.leagueId(), match.season(), match.team2Id()));
            RatingState a = states.computeIfAbsent(keyA, key -> new RatingState(startingRating(clubTier.get(key))));
            RatingState b = states.computeIfAbsent(keyB, key -> new RatingState(startingRating(clubTier.get(key))));
            ProLeagueRepository.ProLeague matchLeague = leagues.get(match.leagueId());
            double k = matchLeague == null ? K_FACTOR : matchLeague.effectiveK();
            double beforeA = a.rating;
            double beforeB = b.rating;
            int totalMaps = match.team1Score() + match.team2Score();
            double expectedA = expectedScore(beforeA, beforeB);
            double changeA = k * (match.team1Score() - totalMaps * expectedA);
            double afterA = beforeA + changeA;
            double afterB = beforeB - changeA;

            a.rating = afterA;
            b.rating = afterB;
            a.lastMatch = timed.at();
            b.lastMatch = timed.at();
            a.mapWins += match.team1Score();
            a.mapLosses += match.team2Score();
            b.mapWins += match.team2Score();
            b.mapLosses += match.team1Score();
            a.mapsPlayed += totalMaps;
            b.mapsPlayed += totalMaps;
            a.seriesPlayed++;
            b.seriesPlayed++;

            String nameA = clubs.get(keyA).name();
            String nameB = clubs.get(keyB).name();
            String competition = matchLeague == null ? match.leagueId() : matchLeague.name();
            String tierId = matchLeague == null ? CompetitionTier.PRO.id() : matchLeague.tier().id();
            history.computeIfAbsent(keyA, ignored -> new ArrayList<>()).add(new HistoryEntry(match.id(), timed.at(), nameB,
                    competition, match.season(), match.leagueId(), match.team1Score() + "-" + match.team2Score(), beforeA, afterA, afterA - beforeA,
                    match.team1Score(), match.team2Score(), tierId, k));
            history.computeIfAbsent(keyB, ignored -> new ArrayList<>()).add(new HistoryEntry(match.id(), timed.at(), nameA,
                    competition, match.season(), match.leagueId(), match.team2Score() + "-" + match.team1Score(), beforeB, afterB, afterB - beforeB,
                    match.team2Score(), match.team1Score(), tierId, k));
        }

        List<TeamRating> result = new ArrayList<>();
        for (Map.Entry<String, ProLeagueRepository.ProTeam> entry : clubs.entrySet()) {
            String key = entry.getKey();
            ProLeagueRepository.ProTeam team = entry.getValue();
            CompetitionTier tier = clubTier.getOrDefault(key, CompetitionTier.PRO);
            RatingState state = states.getOrDefault(key, new RatingState(startingRating(tier)));
            double current = state.rating;
            long inactiveDays = state.lastMatch == null ? Long.MAX_VALUE
                    : Math.max(0, Duration.between(state.lastMatch, now).toDays());
            String status = state.lastMatch == null ? "unranked"
                    : inactiveDays >= INACTIVE_AFTER_DAYS ? "inactive" : "active";
            // The League column names the club's own leagues; international events only when it has none,
            // and third-party events only when it has neither.
            Set<String> own = clubCompetitions.getOrDefault(key, Set.of());
            if (own.isEmpty()) own = clubEvents.getOrDefault(key, Set.of());
            if (own.isEmpty()) own = clubThirdParty.getOrDefault(key, Set.of());
            String competitionNames = String.join(" · ", own);
            ProLeagueRepository.ProTeam home = clubHome.getOrDefault(key, team);
            ProLeagueRepository.ProLeague league = leagues.get(home.leagueId());
            result.add(new TeamRating(key, team.id(), home.leagueId(), competitionNames.isBlank()
                    ? (league == null ? home.leagueId() : league.name()) : competitionNames,
                    league == null ? "" : league.region(), league == null ? "" : league.country(),
                    team.name(), team.shortName(), team.logo(), current, state.mapWins, state.mapLosses,
                    state.mapsPlayed, state.seriesPlayed,
                    state.mapsPlayed == 0 ? 0.0 : (double) state.mapWins / state.mapsPlayed,
                    state.lastMatch == null ? "" : state.lastMatch.toString(), status,
                    state.mapsPlayed >= MINIMUM_RATED_MAPS, 0, clubLevel(tier)));
        }
        result.sort(Comparator.comparing(TeamRating::qualified).reversed()
                .thenComparing(TeamRating::rating, Comparator.reverseOrder())
                .thenComparing(TeamRating::mapsPlayed, Comparator.reverseOrder())
                .thenComparing(TeamRating::name, String.CASE_INSENSITIVE_ORDER));
        int rank = 0;
        List<TeamRating> ranked = new ArrayList<>();
        for (TeamRating team : result) {
            int position = team.qualified() ? ++rank : 0;
            ranked.add(new TeamRating(team.teamKey(), team.teamId(), team.leagueId(), team.leagueName(), team.region(),
                    team.country(), team.name(), team.shortName(), team.logo(), team.rating(), team.mapWins(),
                    team.mapLosses(), team.mapsPlayed(), team.seriesPlayed(), team.mapWinRate(), team.lastMatch(),
                    team.status(), team.qualified(), position, team.level()));
        }
        Map<String, List<HistoryEntry>> immutableHistory = new LinkedHashMap<>();
        history.forEach((key, entries) -> immutableHistory.put(key, List.copyOf(entries)));
        return new Result(now, List.copyOf(ranked), Map.copyOf(immutableHistory), ordered.size(), skipped, unrated);
    }

    /** 1500 for clubs that play professional or international events, 1400 for everyone else. */
    static double startingRating(CompetitionTier highestTier) {
        return highestTier == null || highestTier.topTier() ? STARTING_RATING : DEVELOPING_STARTING_RATING;
    }

    /** The level shown on the ranking: "pro" (professional or international), "development" or "third-party". */
    static String clubLevel(CompetitionTier highestTier) {
        if (highestTier == null || highestTier.topTier()) return "pro";
        return highestTier.id();
    }

    private static String registrationKey(String leagueId, String season, String teamId) {
        return leagueId + "::" + season + "::" + teamId;
    }

    /** Explicit club IDs link registrations across competitions; blank IDs stay safely competition-scoped. */
    public static String teamKey(String clubId, String leagueId, String teamId) {
        return clubId == null || clubId.isBlank()
                ? leagueId + "::" + teamId
                : "club::" + clubId.trim().toLowerCase(Locale.ROOT);
    }

    public static double expectedScore(double ratingA, double ratingB) {
        return 1.0 / (1.0 + Math.pow(10.0, (ratingB - ratingA) / RATING_SCALE));
    }

    private static boolean eligible(ProLeagueRepository.ProMatch match) {
        String status = match.status().toLowerCase(Locale.ROOT);
        if (!(status.equals("finished") || status.equals("completed"))) return false;
        if (match.team1Id().isBlank() || match.team2Id().isBlank()
                || match.team1Id().equalsIgnoreCase("TBD") || match.team2Id().equalsIgnoreCase("TBD")
                || match.team1Id().equals(match.team2Id())) return false;
        int first = match.team1Score(), second = match.team2Score();
        if (first < 0 || second < 0 || first + second <= 0 || first + second > 9) return false;
        int bestOf = match.bestOf();
        if (bestOf > 0) {
            int maximumWins = bestOf == 2 ? 2 : (bestOf + 1) / 2;
            if (first > maximumWins || second > maximumWins || first + second > bestOf) return false;
        } else if (Math.max(first, second) > 4) {
            return false;
        }
        return true;
    }

    private static Instant matchInstant(ProLeagueRepository.ProMatch match) {
        Instant completed = parseTimestamp(match.completedTime());
        return completed != null ? completed : parseTimestamp(match.scheduledTime());
    }

    static Instant parseTimestamp(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String value = raw.trim();
        try { return Instant.parse(value); } catch (DateTimeParseException ignored) { /* try offset/local forms */ }
        try { return OffsetDateTime.parse(value).toInstant(); } catch (DateTimeParseException ignored) { /* try league local time */ }
        Matcher matcher = LOCAL_MATCH_TIME.matcher(value);
        if (!matcher.matches()) return null;
        ZoneOffset offset = TIME_ZONES.get(matcher.group(3));
        if (offset == null) return null;
        String dateTime = matcher.group(1) + " " + matcher.group(2);
        try {
            LocalDateTime local = LocalDateTime.parse(dateTime, LOCAL_MINUTES);
            return local.toInstant(offset);
        } catch (DateTimeParseException ignored) {
            try {
                LocalDateTime local = LocalDateTime.parse(dateTime, LOCAL_SECONDS);
                return local.toInstant(offset);
            } catch (DateTimeParseException alsoIgnored) {
                return null;
            }
        }
    }

    private static final class RatingState {
        private double rating;
        private RatingState(double start) { rating = start; }
        private int mapWins;
        private int mapLosses;
        private int mapsPlayed;
        private int seriesPlayed;
        private Instant lastMatch;
    }

    private record TimedMatch(ProLeagueRepository.ProMatch match, Instant at) {}

    public record TeamRating(String teamKey, String teamId, String leagueId, String leagueName,
                             String region, String country, String name, String shortName, String logo,
                             double rating, int mapWins, int mapLosses, int mapsPlayed, int seriesPlayed,
                             double mapWinRate, String lastMatch, String status, boolean qualified, int rank,
                             String level) {}

    public record HistoryEntry(String matchId, Instant date, String opponent,
                               String leagueName, String season, String leagueId, String score,
                               double ratingBefore, double ratingAfter, double change,
                               int mapsWon, int mapsLost, String tier, double kFactor) {}

    /** unratedMatches: series from unrated tiers (Cambodian events), left out on purpose rather than skipped as invalid. */
    public record Result(Instant generatedAt, List<TeamRating> teams,
                         Map<String, List<HistoryEntry>> history,
                         int includedMatches, int skippedMatches, int unratedMatches) {}
}

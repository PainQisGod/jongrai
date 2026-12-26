package jongrai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Win chance for a match that has not been played, from the Club ELO result.
 *
 * <p>The chance of winning one map is a weighted mix of four separate chances: current form (50%),
 * head-to-head (25%), Elo rating (15%) and League Reputation (10%). A factor with nothing to say (the clubs
 * never met, or share a league) is left out and the others keep their proportions. The series chance then
 * follows from the match length.</p>
 */
public final class MatchPredictor {

    static final double FORM_WEIGHT = 0.50;
    static final double H2H_WEIGHT = 0.25;
    static final double ELO_WEIGHT = 0.15;
    static final double LEAGUE_WEIGHT = 0.10;
    /** Raw Elo odds are too cautious for single maps, so the rating gap counts double. */
    static final double RATING_GAP_SCALE = 2.0;
    /** Added to both sides of a reputation comparison, so a league with no points is not a certain loser. */
    static final double REPUTATION_PRIOR = 5.0;
    static final int FORM_SERIES = 5;
    static final int H2H_SERIES = 6;

    /**
     * Chances of team 1 winning the series, a level series (even best-of only) and team 2 winning it.
     * The form strings are the last series, oldest first, as W, L or D.
     */
    public record Prediction(double team1, double draw, double team2, double rating1, double rating2,
                             String form1, String form2, int h2hWins1, int h2hWins2, int h2hDraws, boolean limited,
                             LeagueReputationService.Standing league1, LeagueReputationService.Standing league2) {}

    private final ProLeagueRepository repository;
    private final EloRankingService.Result elo;

    private final Map<String, LeagueReputationService.Standing> leagues;

    public MatchPredictor(ProLeagueRepository repository, EloRankingService.Result elo) {
        this.leagues = new LeagueReputationService().byClub(repository);
        this.repository = repository;
        this.elo = elo;
    }

    /** Null when the match is not an upcoming one between two clubs that the ranking knows. */
    public Prediction predict(ProLeagueRepository.ProMatch match) {
        if (!match.status().toLowerCase(Locale.ROOT).equals("scheduled") || match.bestOf() < 1) return null;
        EloRankingService.TeamRating a = club(match, match.team1Id());
        EloRankingService.TeamRating b = club(match, match.team2Id());
        if (a == null || b == null || a.teamKey().equals(b.teamKey())) return null;

        List<EloRankingService.HistoryEntry> historyA = elo.history().getOrDefault(a.teamKey(), List.of());
        List<EloRankingService.HistoryEntry> historyB = elo.history().getOrDefault(b.teamKey(), List.of());
        Set<String> playedByB = historyB.stream().map(EloRankingService.HistoryEntry::matchId).collect(Collectors.toSet());
        List<EloRankingService.HistoryEntry> meetings =
                last(historyA.stream().filter(h -> playedByB.contains(h.matchId())).toList(), H2H_SERIES);

        LeagueReputationService.Standing leagueA = leagues.get(a.teamKey());
        LeagueReputationService.Standing leagueB = leagues.get(b.teamKey());
        double gap = (a.rating() - b.rating()) * Math.log(10) / 400.0;
        double sum = ELO_WEIGHT / (1.0 + Math.exp(-RATING_GAP_SCALE * gap)), weight = ELO_WEIGHT;

        // log5: the chance that one share of maps won beats another.
        double formA = share(last(historyA, FORM_SERIES)), formB = share(last(historyB, FORM_SERIES));
        sum += FORM_WEIGHT * formA * (1 - formB) / (formA * (1 - formB) + formB * (1 - formA));
        weight += FORM_WEIGHT;
        if (!meetings.isEmpty()) {
            sum += H2H_WEIGHT * share(meetings);
            weight += H2H_WEIGHT;
        }
        if (leagueA != null && leagueB != null && !leagueA.leagueId().equals(leagueB.leagueId())) {
            sum += LEAGUE_WEIGHT * (leagueA.score() + REPUTATION_PRIOR)
                    / (leagueA.score() + leagueB.score() + 2 * REPUTATION_PRIOR);
            weight += LEAGUE_WEIGHT;
        }
        double map = sum / weight;

        double[] series = series(map, match.bestOf());
        int wins = 0, losses = 0;
        for (EloRankingService.HistoryEntry h : meetings) {
            if (h.mapsWon() > h.mapsLost()) wins++;
            else if (h.mapsWon() < h.mapsLost()) losses++;
        }
        return new Prediction(series[0], series[1], series[2], a.rating(), b.rating(),
                letters(last(historyA, FORM_SERIES)), letters(last(historyB, FORM_SERIES)),
                wins, losses, meetings.size() - wins - losses, !a.qualified() || !b.qualified(), leagueA, leagueB);
    }

    private EloRankingService.TeamRating club(ProLeagueRepository.ProMatch match, String teamId) {
        for (ProLeagueRepository.ProTeam team : repository.teamsInLeague(match.leagueId(), match.season())) {
            if (!team.id().equals(teamId)) continue;
            String key = EloRankingService.teamKey(team.clubId(), team.leagueId(), team.id());
            return elo.teams().stream().filter(t -> t.teamKey().equals(key)).findFirst().orElse(null);
        }
        return null;
    }

    /** Share of maps won, pulled towards a half when there are few maps to go on. */
    private static double share(List<EloRankingService.HistoryEntry> entries) {
        int won = 0, played = 0;
        for (EloRankingService.HistoryEntry h : entries) {
            won += h.mapsWon();
            played += h.mapsWon() + h.mapsLost();
        }
        return (won + 1.0) / (played + 2.0);
    }

    private static <T> List<T> last(List<T> list, int count) {
        return new ArrayList<>(list.subList(Math.max(0, list.size() - count), list.size()));
    }

    private static String letters(List<EloRankingService.HistoryEntry> entries) {
        return entries.stream().map(h -> h.mapsWon() > h.mapsLost() ? "W" : h.mapsWon() < h.mapsLost() ? "L" : "D")
                .collect(Collectors.joining());
    }

    /** Turns a one-map win chance into {series win, level series, series loss}. */
    static double[] series(double map, int bestOf) {
        double win = 0, draw = 0, choose = 1;   // choose = C(bestOf, k), k = maps won by team 1
        for (int k = 0; k <= bestOf; k++) {
            double chance = choose * Math.pow(map, k) * Math.pow(1 - map, bestOf - k);
            if (k * 2 > bestOf) win += chance;
            else if (k * 2 == bestOf) draw += chance;
            choose = choose * (bestOf - k) / (k + 1);
        }
        return new double[] {win, draw, Math.max(0, 1 - win - draw)};
    }
}

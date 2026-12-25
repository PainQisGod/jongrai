package jongrai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Win chance for a match that has not been played, from the Club ELO result.
 *
 * <p>The chance of winning one map comes from the two ratings, nudged by each club's recent run and their
 * past meetings; the series chance follows from the match length. Both nudges measure results against what
 * the ratings expected, so a strength Elo already knows about is not counted twice.</p>
 *
 * <p>The three weights were picked by replaying about 1,000 finished series in date order (December 2026).
 * Ratings do most of the work, the recent run helps a little and head-to-head hardly at all.</p>
 */
public final class MatchPredictor {

    /** Raw Elo odds are too cautious for single maps, so the rating gap counts double. */
    static final double RATING_WEIGHT = 2.0;
    static final double FORM_WEIGHT = 0.75;
    static final double H2H_WEIGHT = 0.25;
    static final int FORM_SERIES = 5;
    static final int H2H_SERIES = 6;

    /**
     * Chances of team 1 winning the series, a level series (even best-of only) and team 2 winning it.
     * The form strings are the last series, oldest first, as W, L or D.
     */
    public record Prediction(double team1, double draw, double team2, double rating1, double rating2,
                             String form1, String form2, int h2hWins1, int h2hWins2, int h2hDraws, boolean limited) {}

    private final ProLeagueRepository repository;
    private final EloRankingService.Result elo;

    public MatchPredictor(ProLeagueRepository repository, EloRankingService.Result elo) {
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

        double gap = (a.rating() - b.rating()) * Math.log(10) / 400.0;
        double form = run(last(historyA, FORM_SERIES)) - run(last(historyB, FORM_SERIES));
        double map = 1.0 / (1.0 + Math.exp(-(RATING_WEIGHT * gap + FORM_WEIGHT * form + H2H_WEIGHT * run(meetings))));

        double[] series = series(map, match.bestOf());
        int wins = 0, losses = 0;
        for (EloRankingService.HistoryEntry h : meetings) {
            if (h.mapsWon() > h.mapsLost()) wins++;
            else if (h.mapsWon() < h.mapsLost()) losses++;
        }
        return new Prediction(series[0], series[1], series[2], a.rating(), b.rating(),
                letters(last(historyA, FORM_SERIES)), letters(last(historyB, FORM_SERIES)),
                wins, losses, meetings.size() - wins - losses, !a.qualified() || !b.qualified());
    }

    private EloRankingService.TeamRating club(ProLeagueRepository.ProMatch match, String teamId) {
        for (ProLeagueRepository.ProTeam team : repository.teamsInLeague(match.leagueId(), match.season())) {
            if (!team.id().equals(teamId)) continue;
            String key = EloRankingService.teamKey(team.clubId(), team.leagueId(), team.id());
            return elo.teams().stream().filter(t -> t.teamKey().equals(key)).findFirst().orElse(null);
        }
        return null;
    }

    /** Share of maps won above what the ratings expected, pulled towards zero when there are few series. */
    private static double run(List<EloRankingService.HistoryEntry> entries) {
        double sum = 0;
        for (EloRankingService.HistoryEntry h : entries) sum += h.change() / (h.kFactor() * (h.mapsWon() + h.mapsLost()));
        return sum / (entries.size() + 2);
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

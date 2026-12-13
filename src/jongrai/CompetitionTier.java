package jongrai;

import java.util.Locale;

/**
 * The kinds of club competition Jongrai tracks. Each tier has its own registry file, season folder and
 * bracket folder under data/, and its own weight in the Club ELO ranking.
 *
 * <ul>
 *   <li>Professional leagues and international events count fully (K 16 per map).</li>
 *   <li>Development leagues (K 8) and third-party events (K 12) count, but move ratings less.</li>
 *   <li>Cambodian events are shown on the site but never rated.</li>
 * </ul>
 * A competition row may override its tier's K in the optional k_factor column of its registry.
 */
public enum CompetitionTier {
    PRO("pro", "pro-leagues.csv", "pro-seasons", "pro-brackets", 16.0, true),
    INTERNATIONAL("international", "international-tournaments.csv", "international-seasons", "international-brackets", 16.0, true),
    DEVELOPMENT("development", "development-leagues.csv", "development-seasons", "development-brackets", 8.0, true),
    THIRD_PARTY("third-party", "third-party-events.csv", "third-party-seasons", "third-party-brackets", 12.0, true),
    CAMBODIA("cambodia", "cambodia-events.csv", "cambodia-seasons", "cambodia-brackets", 0.0, false);

    private final String id;
    private final String registryFile;
    private final String seasonsDir;
    private final String bracketsDir;
    private final double defaultK;
    private final boolean rated;

    CompetitionTier(String id, String registryFile, String seasonsDir, String bracketsDir, double defaultK, boolean rated) {
        this.id = id;
        this.registryFile = registryFile;
        this.seasonsDir = seasonsDir;
        this.bracketsDir = bracketsDir;
        this.defaultK = defaultK;
        this.rated = rated;
    }

    /** Short id used in JSON and URLs: "pro", "international", "development", "third-party", "cambodia". */
    public String id() { return id; }

    /** Registry file under data/, one row per competition season or edition. */
    public String registryFile() { return registryFile; }

    /** Folder under data/ holding one sub-folder per split with teams, matches and drafts. */
    public String seasonsDir() { return seasonsDir; }

    /** Folder under data/ holding optional bracket files, data/&lt;dir&gt;/&lt;competition id&gt;/&lt;season&gt;.json. */
    public String bracketsDir() { return bracketsDir; }

    /** Club ELO K-factor per map, before any per-competition k_factor override. */
    public double defaultK() { return defaultK; }

    /** False for tiers whose matches never change a Club ELO rating. */
    public boolean rated() { return rated; }

    /** Professional and international play: the field everything else is measured against. */
    public boolean topTier() { return this == PRO || this == INTERNATIONAL; }

    /** Hero meta (map stats, pick and ban rates) is built from top-tier drafts only. */
    public boolean countsForMeta() { return topTier(); }

    public static CompetitionTier fromId(String raw) {
        String key = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        for (CompetitionTier tier : values()) if (tier.id.equals(key)) return tier;
        throw new IllegalArgumentException("unknown competition tier '" + raw + "'");
    }
}

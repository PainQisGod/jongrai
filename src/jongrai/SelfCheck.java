package jongrai;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plain checks against the real data files, no test framework: java -cp out jongrai.SelfCheck
 * Run from the project folder, or pass -Djongrai.home=<folder>. Reports all independent failures.
 */
public final class SelfCheck {

    private static int checks;
    private static final List<String> failures = new ArrayList<>();

    @FunctionalInterface
    private interface CheckSection { void run() throws Exception; }

    private static void section(String name, CheckSection action) {
        try {
            action.run();
        } catch (Throwable error) {
            failures.add(name + ": unexpected " + error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : " — " + error.getMessage()));
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) failures.add(what);
    }

    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getProperty("jongrai.home", ".")).toAbsolutePath();
        Map<String, Hero> pool = null;
        ItemRepository gear = null;
        try {
            pool = HeroRepository.loadCsv(home.resolve("data/heroes.csv"));
            gear = ItemRepository.load(home.resolve("data/items.csv"), home.resolve("data/hero-builds.csv"));
        } catch (Throwable error) {
            failures.add("Core data loading: " + error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : " — " + error.getMessage()));
        }

        section("CSV", () -> csv(home));
        if (pool != null && gear != null) {
            final Map<String, Hero> heroes = pool;
            final ItemRepository items = gear;
            section("Hero and item data", () -> data(heroes, items));
            section("Draft rules", () -> draftRules(heroes));
            section("Draft analysis", () -> analysis(heroes));
            section("Sessions", () -> sessions(heroes));
        }
        section("JSON", SelfCheck::json);
        section("Authentication", SelfCheck::auth);
        section("National events", () -> nationalEvents(home));
        section("National event index", () -> nationalIndex(home));
        section("National repository", () -> nationalRepository(home));
        section("Drafts belong to their match", () -> draftTeams(home));
        section("Competition tiers", SelfCheck::tiers);
        section("Standings stages", SelfCheck::stageGroups);
        section("Bracket configs", () -> {
            // every league, international and national bracket file must load cleanly, the same check the server runs at startup
            List<String> problems = WebServer.validateBracketConfigs(home, ProLeagueRepository.load(home.resolve("data")));
            problems.forEach(p -> System.err.println("  bracket: " + p));
            check(problems.isEmpty(), "every bracket config loads without errors (" + problems.size() + " problem(s))");
        });
        section("Nation ELO", () -> nationElo(home));
        section("Professional competitions", () -> pro(home));
        section("Admin match editor", () -> matchEditor(home));
        section("Admin draft editor", () -> draftEditor(home));

        if (failures.isEmpty()) {
            System.out.println("SelfCheck: " + checks + " checks passed");
        } else {
            System.err.println("SelfCheck: FAILED — " + failures.size() + " issue(s) across " + checks + " checks");
            failures.forEach(problem -> System.err.println("  [FAIL] " + problem));
            throw new AssertionError("SelfCheck found " + failures.size() + " issue(s)");
        }
    }

    private static void csv(Path home) throws Exception {
        check(Csv.split("a,\"b,c\",\"d\"\"e\"").equals(List.of("a", "b,c", "d\"e")), "Csv.split honours quotes and doubled quotes");
        Path tmp = Files.createTempFile("jongrai", ".csv");
        try {
            Files.writeString(tmp, "name,tip\nAamon,wait, then burst\n");
            boolean failed = false;
            try {
                Csv.read(tmp, 1);
            } catch (java.io.IOException e) {
                failed = e.getMessage().contains(":2:");
            }
            check(failed, "a row wider than the header fails with file:line");
        } finally {
            Files.delete(tmp);
        }
    }

    private static void data(Map<String, Hero> pool, ItemRepository gear) {
        check(!pool.isEmpty(), "hero dataset loads at least one hero");
        String tip = pool.get("aamon").tip();
        check(tip != null && tip.startsWith("Your job is to wait") && tip.endsWith("slip away."), "Aamon's tip loads in full, comma included");

        Map<String, Item> bySlug = new HashMap<>();
        gear.items().forEach(i -> check(bySlug.put(i.slug(), i) == null, "item slug is unique: " + i.slug()));
        check(!gear.items().isEmpty(), "item dataset loads at least one item");
        for (Item i : gear.items()) {
            if (i.name().contains("'")) check(bySlug.get(i.slug()) == i && !i.slug().contains("-s-"), "/items/" + i.slug() + " resolves to " + i.name());
        }
        for (HeroBuild b : gear.builds("Aamon")) {
            for (String name : b.items()) check(gear.item(name) != null && bySlug.containsKey(gear.item(name).slug()), "build item links resolve: " + name);
        }
        check(gear.builds("Aamon").get(0).totalCost() == 11710, "Aamon build 1 totals 11710 gold");
    }

    private static void json() {
        Object parsed = Json.parse("{\"m\":" + Json.str("a\nb \"q\" \\ <x>") + "}");
        check("a\nb \"q\" \\ <x>".equals(Json.at(parsed, "m")), "Json.str output parses back to the same text");
        check("null".equals(Json.str(null)), "Json.str(null) is the JSON null");
    }

    private static void draftRules(Map<String, Hero> pool) {
        Draft draft = new Draft(pool);
        Draft.Side[] order = {Draft.Side.BLUE, Draft.Side.RED, Draft.Side.RED, Draft.Side.BLUE, Draft.Side.BLUE,
                Draft.Side.RED, Draft.Side.RED, Draft.Side.BLUE, Draft.Side.BLUE, Draft.Side.RED};
        List<Hero> heroes = List.copyOf(pool.values());
        for (int i = 0; i < order.length; i++) {
            check(draft.nextPick().orElseThrow() == order[i], "pick " + (i + 1) + " belongs to " + order[i]);
            draft.pick(order[i], heroes.get(i).name());
        }
        check(draft.nextPick().isEmpty() && draft.isComplete(), "no pick is left after ten");

        boolean immutable = false;
        try {
            draft.team(Draft.Side.BLUE).picks().add(heroes.get(20));
        } catch (UnsupportedOperationException e) {
            immutable = true;
        }
        check(immutable, "a team's pick list cannot be changed from outside");
        check(new SuggestionEngine().suggest(draft, Draft.Side.BLUE, 3).isEmpty(), "no pick suggestions for a full team");

        long before = draft.version();
        draft.reset();
        check(draft.version() > before && draft.team(Draft.Side.BLUE).picks().isEmpty(), "reset clears the board and bumps the version");
        for (int i = 0; i < Team.MAX_BANS; i++) draft.ban(Draft.Side.BLUE, heroes.get(i).name());
        check(new SuggestionEngine().suggestBans(draft, Draft.Side.BLUE, 3).isEmpty(), "no ban suggestions once the bans are full");
    }

    private static void analysis(Map<String, Hero> pool) {
        DraftAnalyzer analyzer = new DraftAnalyzer();
        Draft draft = new Draft(pool);
        check(analyzer.coordination(draft).blue().spikeTiming().equals("NONE"), "an empty team has spike timing NONE");

        draft.pick(Draft.Side.BLUE, "Fredrinn");   // FIGHTER/TANK
        DraftAnalyzer.TeamSide blue = analyzer.coordination(draft).blue();
        check(blue.hasTank() && !blue.missingRoles().contains("TANK"), "a FIGHTER/TANK hero counts as a tank everywhere");

        // Pro drafts store picks as EXP, Jungle, Mid, Roam, Gold: the rated board keeps each pick in that lane.
        List<String> bluePicks = List.of("Yu Zhong", "Ling", "Valentina", "Tigreal", "Claude");
        List<String> redPicks = List.of("Esmeralda", "Fredrinn", "Xavier", "Chou", "Moskov");
        Draft board = DraftAnalyzer.proBoard(pool, bluePicks, redPicks).orElse(null);
        check(board != null && board.isComplete()
                        && board.team(Draft.Side.BLUE).laneOf(pool.get("ling")) == Lane.JUNGLE
                        && board.team(Draft.Side.RED).laneOf(pool.get("chou")) == Lane.ROAM
                        && board.team(Draft.Side.BLUE).coveredLanes().size() == 5,
                "a recorded pro draft is rated with every pick in its stored lane");
        DraftAnalyzer.Analysis rated = board == null ? null : analyzer.analyze(board);
        check(rated != null && rated.categories().size() == 5 && rated.blueEdge() + rated.redEdge() == 100
                        && rated.categories().get(0).blue() >= 0 && rated.categories().get(1).blue() > 0,
                "a rated pro draft has an overall edge and the raw numbers behind each category");
        check(DraftAnalyzer.proBoard(pool, bluePicks, redPicks.subList(0, 4)).isEmpty()
                        && DraftAnalyzer.proBoard(pool, bluePicks, List.of("Esmeralda", "Fredrinn", "Xavier", "Chou", "Esmeralda")).isEmpty()
                        && DraftAnalyzer.proBoard(pool, bluePicks, List.of("Esmeralda", "Fredrinn", "Xavier", "Chou", "Nobody")).isEmpty(),
                "a pro draft missing a pick, repeating a hero or naming an unknown hero is not rated");
    }

    private static void sessions(Map<String, Hero> pool) {
        long[] now = {1000};
        Sessions s = new Sessions(pool, 100, 3, () -> now[0]);
        Sessions.Session a = s.create();
        Sessions.Session b = s.create();
        a.draft.pick(Draft.Side.BLUE, "Fredrinn");
        check(b.draft.team(Draft.Side.BLUE).picks().isEmpty(), "one visitor's picks never show on another visitor's board");
        check(s.find(a.id) == a && s.find(b.id) == b, "a session is found again by its id");
        check(!a.id.equals(b.id) && a.id.length() == 43, "session ids are 43 characters and distinct");
        check(s.find(null) == null && s.find("nope") == null && s.find("A".repeat(43)) == null,
                "a missing, malformed or unknown id gives no session");
        now[0] += 60;
        check(s.find(a.id) == a, "using a session keeps it alive");
        now[0] += 101;
        check(s.find(a.id) == null && s.find(b.id) == null, "a session idle past the limit expires");

        Sessions capped = new Sessions(pool, 1_000_000, 2, () -> ++now[0]);
        Sessions.Session first = capped.create();
        Sessions.Session second = capped.create();
        capped.find(first.id);           // first is now more recent than second
        capped.create();
        check(capped.size() == 2 && capped.find(second.id) == null && capped.find(first.id) == first,
                "a full table drops the least recently used session");

        check("abc".equals(Sessions.idFrom("theme=dark; jsid=abc; x=1")) && Sessions.idFrom("a=1") == null
                && Sessions.idFrom(null) == null, "the jsid cookie is picked out of a Cookie header");
        Sessions.Session probe = new Sessions(pool).create();
        String cookie = new Sessions(pool).setCookie(probe, false);
        check(cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax") && !cookie.contains("Secure"),
                "the session cookie is HttpOnly and SameSite=Lax");
        check(new Sessions(pool).setCookie(probe, true).endsWith("; Secure"), "the Secure flag is added behind HTTPS");
        check(Sessions.clearCookie(false).contains("Max-Age=0"), "signing out clears the cookie");

        // signing in: same board, new id, old id dead, longer life
        long[] t0 = {1000};
        Sessions login = new Sessions(pool, 100, 1000, 5, () -> t0[0]);
        Sessions.Session anon = login.create();
        anon.draft.pick(Draft.Side.RED, "Fredrinn");
        Auth.User user = new Auth.User("sub1", "a@example.com", "A", "", true);
        Sessions.Session in = login.login(anon, user);
        check(in.draft == anon.draft && in.user == user, "signing in keeps the visitor's board and records who they are");
        check(!in.id.equals(anon.id) && login.find(anon.id) == null && login.find(in.id) == in,
                "signing in gives a new session id and the old one stops working");
        t0[0] += 500;
        check(login.find(in.id) == in, "a signed-in session outlives an anonymous one");
        t0[0] += 1001; // past the signed-in limit, counted from the last use
        check(login.find(in.id) == null, "a signed-in session still expires when idle long enough");
        login.remove(login.create());
        check(login.size() == 0, "signing out removes the session");

        Sessions mixed = new Sessions(pool, 1_000_000, 1_000_000, 2, () -> ++t0[0]);
        Sessions.Session member = mixed.login(mixed.create(), user);
        Sessions.Session guest = mixed.create();
        mixed.create();
        check(mixed.find(member.id) == member && mixed.find(guest.id) == null,
                "when the table is full, a guest is dropped before a signed-in visitor");
    }

    private static String jwt(String payloadJson) {
        Base64.Encoder e = Base64.getUrlEncoder().withoutPadding();
        return e.encodeToString("{\"alg\":\"RS256\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + e.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    private static boolean rejected(String jwt, String nonce, long now) {
        try {
            Auth.validateIdToken(jwt, "client-1", nonce, now);
            return false;
        } catch (Auth.AuthException e) {
            return true;
        }
    }

    private static void auth() throws Exception {
        check(Auth.pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk").equals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"),
                "PKCE S256 matches the RFC 7636 example");
        check(Auth.safeNext("/league?x=1").equals("/league?x=1") && Auth.safeNext("/").equals("/"), "a path on this site is kept after sign-in");
        for (String bad : new String[]{null, "", "//evil.com", "https://evil.com", "/\\evil.com", "evil", "/a\nb"}) {
            check(Auth.safeNext(bad).equals("/"), "an unsafe next address is replaced by /: " + bad);
        }

        String ok = "{\"iss\":\"https://accounts.google.com\",\"aud\":\"client-1\",\"exp\":2000,\"nonce\":\"n1\","
                + "\"sub\":\"123\",\"email\":\"A@Example.com\",\"email_verified\":true,\"name\":\"Ann\",\"picture\":\"https://x.test/p.png\"}";
        Auth.Claims c = Auth.validateIdToken(jwt(ok), "client-1", "n1", 1500);
        check(c.sub().equals("123") && c.email().equals("A@Example.com") && c.name().equals("Ann") && c.picture().startsWith("https://"),
                "a good ID token gives the visitor's claims");
        check(rejected(jwt(ok.replace("client-1", "other")), "n1", 1500), "an ID token for another app is refused");
        check(rejected(jwt(ok), "n2", 1500), "an ID token with the wrong nonce is refused");
        check(rejected(jwt(ok), "n1", 2061), "an expired ID token is refused");
        check(!rejected(jwt(ok), "n1", 2059), "a minute of clock drift is tolerated");
        check(rejected(jwt(ok.replace("https://accounts.google.com", "https://evil.test")), "n1", 1500), "an ID token from another issuer is refused");
        check(rejected(jwt(ok.replace("\"email_verified\":true", "\"email_verified\":false")), "n1", 1500), "an unverified email is refused");
        check(rejected(jwt(ok.replace("\"email\":\"A@Example.com\",", "")), "n1", 1500), "an ID token without an email is refused");
        check(rejected("not.a.jwt", "n1", 1500) && rejected("a.b", "n1", 1500) && rejected(null, "n1", 1500), "a malformed ID token is refused");
        check(Auth.validateIdToken(jwt(ok.replace("https://x.test/p.png", "http://x.test/p.png")), "client-1", "n1", 1500).picture().isEmpty(),
                "a non-https picture address is dropped");

        Path dir = Files.createTempDirectory("jongrai-auth");
        try {
            Files.writeString(dir.resolve("auth-config.txt"),
                    "JONGRAI_GOOGLE_CLIENT_ID=id\nJONGRAI_GOOGLE_CLIENT_SECRET=secret\nJONGRAI_ADMIN_EMAILS= Boss@Example.com , other@example.com\n");
            Auth.init(dir, 8080);
            check(Auth.configured() && Auth.isAdmin("boss@example.com") && Auth.isAdmin("OTHER@example.com") && !Auth.isAdmin("x@example.com")
                    && !Auth.isAdmin(null), "admins are the listed emails, compared without case");
            check(Auth.publicUrl().equals("http://localhost:8080") && !Auth.secureCookies(), "the public address defaults to this computer");
            String url = Auth.beginLogin("sess", "/league");
            check(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?") && url.contains("code_challenge_method=S256")
                    && url.contains("response_type=code") && url.contains("scope=openid+email+profile") && url.contains("client_id=id"),
                    "the sign-in address asks Google for a PKCE code flow");
            boolean refused = false;
            try {
                Auth.finishLogin("sess", "code", "never-issued");
            } catch (Auth.AuthException e) {
                refused = true;
            }
            check(refused, "a state we never issued is refused");
            Files.writeString(dir.resolve("auth-config.txt"), "JONGRAI_GOOGLE_CLIENT_ID=id\n");
            boolean half = false;
            try {
                Auth.init(dir, 8080);
            } catch (IllegalArgumentException e) {
                half = true;
            }
            check(half, "a client id without a secret is a configuration error");
            Files.writeString(dir.resolve("auth-config.txt"), "JONGRAI_PUBLIC_URL=http://example.com\n");
            boolean plain = false;
            try {
                Auth.init(dir, 8080);
            } catch (IllegalArgumentException e) {
                plain = true;
            }
            check(plain, "a public address over plain http is refused unless it is this computer");
            Files.writeString(dir.resolve("auth-config.txt"), "JONGRAI_PUBLIC_URL=https://jongrai.example.com/\n");
            Auth.init(dir, 8080);
            check(Auth.secureCookies() && Auth.publicAuthority().equals("jongrai.example.com") && !Auth.configured(),
                    "an https public address turns on Secure cookies; without a client id sign-in stays off");
        } finally {
            Files.deleteIfExists(dir.resolve("auth-config.txt"));
            Files.deleteIfExists(dir);
            Auth.init(Path.of(System.getProperty("java.io.tmpdir")), 8080); // leave the shared settings off
        }
    }

    /** The tiebreak= setting: parsing, bad input, and each criterion reordering a hand-made table. */
    private static void tiebreaks() {
        check(PointsRule.parse("").tiebreak().equals(List.of("wins", "gd", "gf", "name")),
                "no tiebreak= keeps the old order: wins, gd, gf, name");
        check(PointsRule.parse("win=3;tiebreak=h2h>gd").tiebreak().equals(List.of("h2h", "gd", "wins", "gf", "name")),
                "unlisted default criteria follow the listed ones, then name");
        check(PointsRule.parse("tiebreak= buchholz > h2h ").tiebreak().equals(List.of("buchholz", "h2h", "wins", "gd", "gf", "name")),
                "tiebreak= ignores spaces and case");
        check(PointsRule.parse("tiebreak=h2h>name").tiebreak().equals(List.of("h2h", "name")),
                "a tiebreak that ends with name stops there");
        for (String bad : List.of("tiebreak=", "tiebreak=bogus", "tiebreak=gd>gd", "tiebreak=name>gd", "tiebreak=h2h>>gd",
                "tiebreak=points", "tiebreak=h2h;tiebreak=gd")) {
            boolean failed = false;
            try { PointsRule.parse(bad); } catch (IllegalArgumentException e) { failed = true; }
            check(failed, "points_rule '" + bad + "' is rejected");
        }

        // Round robin of A-D. A and B both finish on 2 wins; B won the series between them, A has the better game difference.
        // C and D both finish on 1 win; D won the series between them.
        List<TableRanker.Game> rr = List.of(
                new TableRanker.Game("A", "B", 1, 2), new TableRanker.Game("A", "C", 2, 0), new TableRanker.Game("A", "D", 2, 0),
                new TableRanker.Game("B", "C", 0, 2), new TableRanker.Game("B", "D", 2, 1), new TableRanker.Game("C", "D", 0, 2));
        check(rankOf(rr, "").equals("A,B,D,C"), "default tiebreak puts A over B on game difference: " + rankOf(rr, ""));
        check(rankOf(rr, "tiebreak=h2h").equals("B,A,D,C"), "h2h puts B over A, who lost to B: " + rankOf(rr, "tiebreak=h2h"));
        check(rankOf(rr, "tiebreak=h2hgd").equals("B,A,D,C"), "h2hgd puts B over A: " + rankOf(rr, "tiebreak=h2hgd"));

        // Swiss-style: X, Y and W all finish on 1 win. X played the strong team S and W; Y played S and the winless Z.
        List<TableRanker.Game> swiss = List.of(
                new TableRanker.Game("X", "W", 2, 1), new TableRanker.Game("Y", "Z", 2, 0), new TableRanker.Game("W", "Z", 2, 0),
                new TableRanker.Game("S", "X", 2, 0), new TableRanker.Game("S", "Y", 2, 0));
        check(rankOf(swiss, "").equals("S,W,Y,X,Z"), "default tiebreak orders X, Y, W by game difference: " + rankOf(swiss, ""));
        check(rankOf(swiss, "tiebreak=buchholz").equals("S,X,Y,W,Z"),
                "buchholz ranks X over Y over W by opponents' points: " + rankOf(swiss, "tiebreak=buchholz"));

        // A real 8-team Swiss table (tiebreakers: match difference, Buchholz, head-to-head); Vendetta, Night Horde, LYON and
        // Retaliation all have 3 wins, and Nopa/STMN share a 1-3 record.
        List<TableRanker.Game> sw8 = List.of(
                new TableRanker.Game("VEN", "NOP", 2, 0), new TableRanker.Game("ND", "U2", 2, 0), new TableRanker.Game("LYO", "B2G", 0, 2),
                new TableRanker.Game("RET", "STM", 2, 1), new TableRanker.Game("VEN", "ND", 2, 0), new TableRanker.Game("LYO", "STM", 2, 0),
                new TableRanker.Game("RET", "B2G", 2, 0), new TableRanker.Game("NOP", "U2", 2, 1), new TableRanker.Game("VEN", "RET", 3, 0),
                new TableRanker.Game("ND", "B2G", 2, 0), new TableRanker.Game("LYO", "NOP", 2, 0), new TableRanker.Game("STM", "U2", 3, 1),
                new TableRanker.Game("ND", "RET", 3, 2), new TableRanker.Game("LYO", "NOP", 3, 0), new TableRanker.Game("B2G", "STM", 3, 0),
                new TableRanker.Game("RET", "B2G", 3, 1));
        check(rankOf(sw8, "").equals("VEN,LYO,ND,RET,B2G,STM,NOP,U2"), "default tiebreak sorts LYON over Night Horde on game difference: " + rankOf(sw8, ""));
        check(rankOf(sw8, "tiebreak=md>buchholz>h2h").equals("VEN,ND,LYO,RET,B2G,NOP,STM,U2"),
                "tiebreak=md>buchholz>h2h reproduces the official Swiss table: " + rankOf(sw8, "tiebreak=md>buchholz>h2h"));
        check(rankOf(sw8, "tiebreak=md>buchholzwr>h2h>name").equals("VEN,ND,LYO,RET,B2G,NOP,STM,U2"),
                "buchholzwr ties Nopa and STMN (both 1.75), which then fall to name: " + rankOf(sw8, "tiebreak=md>buchholzwr>h2h>name"));
        check(PointsRule.parse("tiebreak=md>buchholz>h2h").tiebreak().equals(List.of("md", "buchholz", "h2h", "wins", "gd", "gf", "name")),
                "md is a tiebreak criterion");

        // A three-way cycle (P beat Q, Q beat R, R beat P, all 2-1) cannot be split by h2h, so the next criterion decides.
        List<TableRanker.Game> cycle = List.of(
                new TableRanker.Game("P", "Q", 2, 1), new TableRanker.Game("Q", "R", 2, 1), new TableRanker.Game("R", "P", 2, 1));
        check(rankOf(cycle, "tiebreak=h2h").equals("P,Q,R"), "a head-to-head cycle falls through to name: " + rankOf(cycle, "tiebreak=h2h"));
    }

    /** Ranks the teams of a hand-made list of series under a points_rule, as "A,B,C". */
    private static String rankOf(List<TableRanker.Game> games, String ruleText) {
        PointsRule rule = PointsRule.parse(ruleText);
        Map<String, int[]> row = new LinkedHashMap<>();
        for (TableRanker.Game g : games) {
            int[] a = row.computeIfAbsent(g.a(), k -> new int[6]);
            int[] b = row.computeIfAbsent(g.b(), k -> new int[6]);
            a[2] += g.sa(); a[3] += g.sb(); b[2] += g.sb(); b[3] += g.sa();
            boolean aWon = g.sa() > g.sb();
            int hi = Math.max(g.sa(), g.sb()), lo = Math.min(g.sa(), g.sb());
            a[aWon ? 0 : 1]++; b[aWon ? 1 : 0]++;
            a[5] += aWon ? rule.winnerPoints(hi, lo) : rule.loserPoints(hi, lo);
            b[5] += aWon ? rule.loserPoints(hi, lo) : rule.winnerPoints(hi, lo);
        }
        return String.join(",", TableRanker.rank(new java.util.ArrayList<>(row.keySet()), id -> "", id -> id, row, games, rule));
    }

    /**
     * Club ELO weights each tier: professional K 16, development K 8 (clubs start at 1400), third-party K 12 or the
     * event's own k_factor, and Cambodian events are never rated. Built on a small throwaway data set.
     */
    private static void tiers() throws Exception {
        Path dir = Files.createTempDirectory("jongrai-tiers");
        try {
            String teamHead = "team_id,league_id,season,name,short_name,logo,founded,city,coach,status,group,club_id\n";
            String matchHead = "match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp\n";
            String draftHead = "draft_id,match_id,league_id,season,game_number,blue_team_id,red_team_id,blue_bans,red_bans,blue_picks,red_picks,blue_side,winner_team_id,patch,map,duration,mvp\n";
            String registryHead = "league_id,name,region,country,season,year,status,logo,points_rule,k_factor\n";
            java.util.function.BiFunction<String, String, String> team = (id, league) ->
                    id + "," + league + ",S1," + id.toUpperCase(java.util.Locale.ROOT) + "," + id + ",,0,,,active,," + id + "\n";
            java.util.function.Function<String[], String> match = m ->
                    m[0] + "," + m[1] + ",S1,1,1," + m[2] + "," + m[3] + "," + m[4] + "," + m[5] + ",completed," + m[6] + ",,regular,3,\n";
            Files.writeString(dir.resolve("pro-leagues.csv"), registryHead + "p1,Pro One,SEA,KH,S1,2026,completed,,,\n");
            Files.writeString(dir.resolve("development-leagues.csv"), registryHead + "d1,Dev One,SEA,KH,S1,2026,completed,,,\n");
            Files.writeString(dir.resolve("third-party-events.csv"), registryHead
                    + "t1,Open Cup,SEA,KH,S1,2026,completed,,,\n" + "t2,Major Cup,SEA,KH,S1,2026,completed,,,20\n");
            Files.writeString(dir.resolve("cambodia-events.csv"), registryHead + "k1,Phnom Penh Cup,Cambodia,KH,S1,2026,completed,,,\n");
            String[][] folders = {
                    {"pro-seasons", "p1", "a", "b", "p1_1,p1,a,b,2,0,2026-01-01 - 10:00 ICT"},
                    {"development-seasons", "d1", "c", "d", "d1_1,d1,c,d,2,0,2026-01-02 - 10:00 ICT"},
                    {"third-party-seasons", "t1", "b", "d", "t1_1,t1,b,d,2,1,2026-01-03 - 10:00 ICT"},
                    {"cambodia-seasons", "k1", "a", "e", "k1_1,k1,a,e,0,2,2026-01-04 - 10:00 ICT"}};
            for (String[] f : folders) {
                Path season = dir.resolve(f[0]).resolve("2026-split-1");
                Files.createDirectories(season);
                String teams = teamHead + team.apply(f[2], f[1]) + team.apply(f[3], f[1]);
                String matches = matchHead + match.apply(f[4].split(","));
                if (f[1].equals("t1")) {   // the k_factor event lives in the same third-party folder
                    teams += team.apply("b", "t2") + team.apply("d", "t2");
                    matches += match.apply("t2_1,t2,b,d,2,0,2026-01-05 - 10:00 ICT".split(","));
                }
                Files.writeString(season.resolve("pro-teams.csv"), teams);
                Files.writeString(season.resolve("pro-matches.csv"), matches);
                Files.writeString(season.resolve("pro-drafts.csv"), draftHead);
            }
            ProLeagueRepository repo = ProLeagueRepository.load(dir);
            check(repo.tierOf("d1") == CompetitionTier.DEVELOPMENT && repo.tierOf("k1") == CompetitionTier.CAMBODIA
                    && repo.competition("t2", "S1").effectiveK() == 20 && repo.competition("t1", "S1").effectiveK() == 12
                    && repo.competition("k1", "S1").effectiveK() == 0,
                    "each registry loads into its tier, with k_factor overriding the tier's K");
            EloRankingService.Result elo = new EloRankingService().calculate(repo, java.time.Instant.parse("2026-02-01T00:00:00Z"));
            Map<String, EloRankingService.TeamRating> byKey = new java.util.HashMap<>();
            elo.teams().forEach(t -> byKey.put(t.teamKey(), t));
            EloRankingService.TeamRating a = byKey.get("club::a"), c = byKey.get("club::c");
            check(a != null && Math.abs(a.rating() - 1516) < 1e-9 && "pro".equals(a.level()),
                    "a professional 2-0 between equal clubs moves 16 per map, and an unrated loss changes nothing: " + (a == null ? "-" : a.rating()));
            check(c != null && Math.abs(c.rating() - 1408) < 1e-9 && "development".equals(c.level()),
                    "a development club starts at 1400 and a development 2-0 moves 8 per map: " + (c == null ? "-" : c.rating()));
            check(!byKey.containsKey("club::e") && elo.unratedMatches() == 1,
                    "Cambodian events add no clubs and no rated series (unrated " + elo.unratedMatches() + ")");
            List<EloRankingService.HistoryEntry> bHistory = elo.history().getOrDefault("club::b", List.of());
            check(bHistory.stream().anyMatch(h -> h.leagueId().equals("t1") && h.kFactor() == 12 && h.tier().equals("third-party"))
                            && bHistory.stream().anyMatch(h -> h.leagueId().equals("t2") && h.kFactor() == 20),
                    "third-party series use K 12, or the event's own k_factor");
            MatchPredictor predictor = new MatchPredictor(repo, elo);
            MatchPredictor.Prediction odds = predictor.predict(new ProLeagueRepository.ProMatch("p1_9", "p1", "S1", 1, 3,
                    "a", "b", -1, -1, "scheduled", "2026-02-02 - 10:00 ICT", "", "regular", 3, "", "", ""));
            check(odds != null && odds.team1() > 0.5 && odds.draw() == 0 && Math.abs(odds.team1() + odds.team2() - 1) < 1e-9
                            && odds.h2hWins1() >= 1 && odds.form1().contains("W"),
                    "an upcoming series favours the higher-rated club that won the last meeting");
            double[] even = MatchPredictor.series(0.5, 2);
            check(even[0] == 0.25 && even[1] == 0.5 && even[2] == 0.25 && Math.abs(MatchPredictor.series(0.6, 3)[0] - 0.648) < 1e-9,
                    "a map chance turns into the right series chance, with draws in an even best-of");
            check(new LeagueReputationService().calculate(repo).stream().allMatch(l -> l.score() >= 0),
                    "league reputation never goes below zero");
            Path proMatches = dir.resolve("pro-seasons").resolve("2026-split-1").resolve("pro-matches.csv");
            Files.writeString(proMatches, Files.readString(proMatches)
                    + "p1_2,p1,S1,1,2,a,b,3,5,completed,2026-01-06 - 10:00 ICT,,grand final,9,\n");
            EloRankingService.Result bo9 = new EloRankingService().calculate(ProLeagueRepository.load(dir),
                    java.time.Instant.parse("2026-02-01T00:00:00Z"));
            check(bo9.history().getOrDefault("club::a", List.of()).stream().anyMatch(h -> h.matchId().equals("p1_2")),
                    "a best-of-9 grand final that goes 3-5 is rated");
            Files.writeString(dir.resolve("cambodia-events.csv"), registryHead + "p1,Copy,Cambodia,KH,S1,2026,completed,,,\n");
            boolean rejected = false;
            try { ProLeagueRepository.load(dir); } catch (java.io.IOException e) { rejected = e.getMessage().contains("one tier"); }
            check(rejected, "a competition id used in two tiers stops the data load");
        } finally {
            try (var paths = Files.walk(dir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /**
     * A named stage with stage groups: its tables split by the stage_group of its matches, start from zero, and
     * leave the main table alone. Built on a small throwaway data set.
     */
    private static void stageGroups() throws Exception {
        Path dir = Files.createTempDirectory("jongrai-stages");
        try {
            Path season = dir.resolve("pro-seasons/2026-split-1");
            Files.createDirectories(season);
            Files.writeString(dir.resolve("pro-leagues.csv"),
                    "league_id,name,region,country,season,year,status,logo,points_rule\nx1,Stage Cup,SEA,KH,S1,2026,completed,,\n");
            StringBuilder teams = new StringBuilder("team_id,league_id,season,name,short_name,logo,founded,city,coach,status,group,club_id\n");
            for (String id : List.of("a", "b", "c", "d")) {
                teams.append(id).append(",x1,S1,").append(id.toUpperCase(java.util.Locale.ROOT)).append(',').append(id)
                        .append(",,0,,,active,").append(id.compareTo("c") < 0 ? "1" : "2").append(',').append(id).append('\n');
            }
            Files.writeString(season.resolve("pro-teams.csv"), teams.toString());
            Files.writeString(season.resolve("pro-matches.csv"),
                    "match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp,stage,stage_group\n"
                    + "x1_1,x1,S1,1,1,a,b,2,0,completed,2026-01-01 - 10:00 ICT,,group,3,\n"
                    + "x1_2,x1,S1,1,1,c,d,2,1,completed,2026-01-01 - 12:00 ICT,,group,3,\n"
                    + "x1_3,x1,S1,2,1,a,c,0,2,completed,2026-01-02 - 10:00 ICT,,second round,3,,Second Round,A\n"
                    + "x1_4,x1,S1,2,1,b,d,2,1,completed,2026-01-02 - 12:00 ICT,,second round,3,,Second Round,B\n");
            Files.writeString(season.resolve("pro-drafts.csv"),
                    "draft_id,match_id,league_id,season,game_number,blue_team_id,red_team_id,blue_bans,red_bans,blue_picks,red_picks,blue_side,winner_team_id,patch,map,duration,mvp\n");
            ProLeagueRepository repo = ProLeagueRepository.load(dir);
            List<ProLeagueRepository.ProStanding> main = repo.standings("x1", "S1");
            List<ProLeagueRepository.ProStanding> second = repo.standings("x1", "S1", "Second Round");
            check(repo.stages("x1", "S1").equals(List.of("Second Round"))
                            && main.stream().allMatch(r -> r.played() == 1 && r.stage().isEmpty()),
                    "matches with a stage stay out of the main group tables");
            check(second.size() == 4 && second.stream().allMatch(r -> r.played() == 1 && r.position() == (r.won() == 1 ? 1 : 2))
                            && second.stream().filter(r -> r.group().equals("A")).map(ProLeagueRepository.ProStanding::teamId).toList().equals(List.of("c", "a"))
                            && second.stream().filter(r -> r.group().equals("B")).map(ProLeagueRepository.ProStanding::teamId).toList().equals(List.of("b", "d")),
                    "a stage splits into its stage_group tables (A: C, A; B: B, D), each starting from zero");
        } finally {
            try (var paths = Files.walk(dir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The points_rule column: parsing, bad input, and a rule changing a real season's table. */
    private static void pointsRules(Path home) throws Exception {
        PointsRule d = PointsRule.parse("");
        check(d.winnerPoints(2, 0) == 1 && d.loserPoints(2, 1) == 0 && d.drawPoints() == 0, "a blank points_rule is 1 point per win");
        PointsRule three = PointsRule.parse("win=3");
        check(three.winnerPoints(2, 1) == 3 && three.loserPoints(2, 1) == 0, "win=3 gives 3 points for any win");
        PointsRule split = PointsRule.parse("2-0=3:0; 2-1=2:1 ;draw=1");
        check(split.winnerPoints(2, 0) == 3 && split.winnerPoints(2, 1) == 2 && split.loserPoints(2, 1) == 1
                && split.loserPoints(2, 0) == 0 && split.winnerPoints(3, 0) == 1 && split.drawPoints() == 1,
                "a score override beats win/loss, other scores keep the default, draw= applies");
        for (String bad : List.of("win", "win=x", "2-2=1:1", "1-2=1:0", "2-1=2", "color=3", "win=1;win=2", "2-1=2:1:0")) {
            boolean failed = false;
            try { PointsRule.parse(bad); } catch (IllegalArgumentException e) { failed = true; }
            check(failed, "points_rule '" + bad + "' is rejected");
        }
        // the same MPL KH S11 results under a 3/2/1/0 rule: vgr won 5 series 2-0 and 4 series 2-1
        Path dir = Files.createTempDirectory("jongrai-rules");
        Path seasonDir = dir.resolve("pro-seasons/2026-split-2");
        Files.createDirectories(seasonDir);
        try {
            Files.copy(home.resolve("data/pro-leagues.csv"), dir.resolve("pro-leagues.csv"));
            Files.copy(home.resolve("data/international-tournaments.csv"), dir.resolve("international-tournaments.csv"));
            for (String f : List.of("pro-teams.csv", "pro-matches.csv", "pro-drafts.csv")) {
                Files.copy(home.resolve("data/pro-seasons/2026-split-2").resolve(f), seasonDir.resolve(f));
            }
            String leagues = Files.readString(dir.resolve("pro-leagues.csv"));
            // the MPL KH Season 11 row, whatever its status is now (active, completed, ...)
            String s11Row = "(?m)^(mpl_kh,[^\\r\\n]*Season 11,[^\\r\\n]*)$";
            String changed = leagues.replaceFirst(s11Row, "$1,2-0=3:0;2-1=2:1");
            check(!changed.equals(leagues), "the MPL KH S11 row is in pro-leagues.csv for the points rule check");
            Files.writeString(dir.resolve("pro-leagues.csv"), changed);
            ProLeagueRepository custom = ProLeagueRepository.load(dir);
            ProLeagueRepository.ProStanding top = custom.standings("mpl_kh", "Season 11").get(0);
            check(top.teamId().equals("vgr") && top.won() == 9 && top.points() == 23,
                    "a 2-0=3:0;2-1=2:1 rule gives vgr 23 points: " + top);
            Files.writeString(dir.resolve("pro-leagues.csv"), leagues.replaceFirst(s11Row, "$1,2-0=oops"));
            boolean rejected = false;
            try { ProLeagueRepository.load(dir); } catch (java.io.IOException e) { rejected = e.getMessage().contains("points_rule"); }
            check(rejected, "a bad points_rule stops the data load and names the column");
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }


    /** events.csv is the single source of national event details; every folder it names holds the event's data. */
    private static void nationalIndex(Path home) throws Exception {
        Path root = home.resolve("data/national-events").normalize();
        List<Csv.Row> events = Csv.readRows(root.resolve("events.csv"), 10, "event_id");
        check(!events.isEmpty(), "national events.csv lists at least one event");
        java.util.Set<String> ids = new java.util.HashSet<>(), paths = new java.util.HashSet<>();
        java.util.Set<String> statuses = java.util.Set.of("scheduled", "ongoing", "active", "live", "completed", "cancelled", "postponed");
        for (Csv.Row e : events) {
            String id = e.text(0), path = e.text(8);
            check(ids.add(id), "national event id " + id + " is listed once");
            check(paths.add(path), "national event folder " + path + " is used by one event only");
            check(statuses.contains(e.text(7).toLowerCase(java.util.Locale.ROOT)),
                    "national event " + id + " has a known status (" + e.text(7) + ")");
            Path dir = root.resolve(path).normalize();
            boolean folder = !path.isBlank() && dir.startsWith(root) && Files.isDirectory(dir);
            check(folder, "national event " + id + ": data_path " + path + " is a folder");
            if (!folder) continue;
            for (String file : List.of("teams.csv", "matches.csv", "drafts.csv")) {
                check(Files.isRegularFile(dir.resolve(file)), "national event " + id + " has " + file);
            }
            check(!Files.exists(dir.resolve("event.csv")) && !Files.exists(dir.resolve("events.csv")),
                    "national event " + id + " keeps its details only in data/national-events/events.csv");
            if (Files.isRegularFile(dir.resolve("matches.csv"))) {
                List<Csv.Row> matches = Csv.read(dir.resolve("matches.csv"), 13);
                check(matches.stream().allMatch(m -> m.text(1).equals(id)),
                        "every match of " + id + " names the event id in league_id");
                check(matches.stream().map(m -> m.text(2)).distinct().count() <= 1,
                        "the matches of " + id + " share one season value");
            }
        }
        try (var walk = Files.walk(root, 3)) {
            for (Path matches : walk.filter(p -> p.getFileName().toString().equals("matches.csv")).toList()) {
                String rel = root.relativize(matches.getParent()).toString().replace('\\', '/');
                check(paths.contains(rel), "national folder " + rel + " is listed in events.csv");
            }
        }
    }

    /**
     * The server's national data: every real event loads, standings match the teams, the files keep a column-name
     * row, the old commented-header format still reads, a stage with stage groups splits, and an edited file is
     * picked up without a restart.
     */
    private static void nationalRepository(Path home) throws Exception {
        Path root = home.resolve("data/national-events");
        NationalRepository real = NationalRepository.load(root);
        check(!real.events().isEmpty() && real.events().stream().allMatch(e -> real.eventError(e.id()) == null),
                "every national event's teams and matches load (" + real.events().stream()
                        .filter(e -> real.eventError(e.id()) != null).map(e -> e.id() + ": " + real.eventError(e.id())).toList() + ")");
        check(real.events().stream().allMatch(e -> real.standings(e.id(), "").size() == real.teams(e.id()).size()),
                "each national main table lists every team of its event");
        check(real.standings("caec_2026", "").stream().filter(r -> r.group().equals("A")).findFirst()
                        .map(r -> r.position() == 1 && r.played() > 0).orElse(false),
                "China-ASEAN 2026 group A has a ranked leader with games played");
        for (String file : List.of("events.csv", "asian-games/2026/teams.csv", "asian-games/2026/matches.csv", "asian-games/2026/drafts.csv")) {
            String first = Files.readAllLines(root.resolve(file)).stream()
                    .filter(l -> !l.isBlank() && !l.startsWith("#")).findFirst().orElse("");
            check(first.matches("(event|team|match|draft)_id,.*"), "national " + file + " starts with a column-name row");
        }

        Path dir = Files.createTempDirectory("jongrai-national");
        try {
            Path event = Files.createDirectories(dir.resolve("cup/2026"));
            // the old format: column names only in comments, so the first row is already data
            Files.writeString(dir.resolve("events.csv"),
                    "# event_id,event_group,event_name,edition,host,start_date,end_date,status,data_path,logo,points_rule\n"
                    + "cup_2026,cup,Test Cup,2026,Cambodia,2026-01-01,2026-01-02,completed,cup/2026,,\n");
            Files.writeString(event.resolve("teams.csv"), "# team_id, event_id, country_code, country_name, team_name, coach, status, group\n"
                    + "a,cup_2026,KH,Cambodia,,,active,1\nb,cup_2026,PH,Philippines,,,active,1\n"
                    + "c,cup_2026,ID,Indonesia,,,active,2\nd,cup_2026,MY,Malaysia,,,active,2\n");
            Files.writeString(event.resolve("matches.csv"),
                    "match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp,stage,stage_group\n"
                    + "cup_1,cup_2026,2026,1,1,a,b,2,0,completed,2026-01-01 - 10:00 ICT,,group,3,\n"
                    + "cup_2,cup_2026,2026,1,2,c,d,2,1,completed,2026-01-01 - 12:00 ICT,,group,3,\n"
                    + "cup_3,cup_2026,2026,2,1,a,c,0,2,completed,2026-01-02 - 10:00 ICT,,group,3,,Second Round,X\n"
                    + "cup_4,cup_2026,2026,2,2,b,d,2,1,completed,2026-01-02 - 12:00 ICT,,group,3,,Second Round,Y\n");
            Files.writeString(event.resolve("drafts.csv"), "");
            NationalRepository old = NationalRepository.current(dir);
            check(old.events().size() == 1 && old.teams("cup_2026").size() == 4 && old.matches("cup_2026").size() == 4,
                    "the old commented-header national format still loads (1 event, 4 teams, 4 matches)");
            check(old.standings("cup_2026", "").stream().allMatch(r -> r.played() == 1)
                            && old.stages("cup_2026").equals(List.of("Second Round")),
                    "national stage matches stay out of the main group table");
            check(old.standings("cup_2026", "Second Round").stream().map(r -> r.group() + r.position() + r.teamId()).toList()
                            .equals(List.of("X1c", "X2a", "Y1b", "Y2d")),
                    "a national stage splits into its stage_group tables, each ranked from zero");

            Thread.sleep(20);
            Files.writeString(event.resolve("matches.csv"), Files.readString(event.resolve("matches.csv"))
                    .replace("cup_1,cup_2026,2026,1,1,a,b,2,0", "cup_1,cup_2026,2026,1,1,a,b,0,2"));
            NationalRepository edited = NationalRepository.current(dir);
            check(edited != old && edited.standings("cup_2026", "").stream()
                            .anyMatch(r -> r.teamId().equals("b") && r.position() == 1 && r.group().equals("1")),
                    "an edited national file is picked up on the next request, without a restart");

            Files.writeString(event.resolve("matches.csv"), Files.readString(event.resolve("matches.csv"))
                    .replace("cup_2,", "cup_1,"));
            NationalRepository broken = NationalRepository.current(dir);
            check(broken.eventError("cup_2026") != null && broken.eventError("cup_2026").contains("duplicate match")
                            && broken.matches("cup_2026").isEmpty(),
                    "a broken national event is reported on its own instead of half-loading");
        } finally {
            try (var paths = Files.walk(dir)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /**
     * Every recorded game is filed under a match between the same two teams. A draft filed under the wrong match
     * shows on the wrong match card and counts toward the wrong series in hero statistics.
     */
    private static void draftTeams(Path home) throws Exception {
        List<String> wrong = new ArrayList<>();
        ProLeagueRepository pro = ProLeagueRepository.load(home.resolve("data"));
        for (CompetitionTier tier : CompetitionTier.values()) {
            for (ProLeagueRepository.ProLeague league : pro.competitions(tier)) {
                checkDraftTeams(pro.matches(league.id(), league.season()), pro.drafts(league.id(), league.season()), wrong);
            }
        }
        NationalRepository national = NationalRepository.load(home.resolve("data/national-events"));
        for (NationalRepository.NationalEvent event : national.events()) {
            checkDraftTeams(national.matches(event.id()), national.drafts(event.id()), wrong);
        }
        check(wrong.isEmpty(), "every draft's teams are the teams of its match " + (wrong.isEmpty() ? "" : wrong));
    }

    private static void checkDraftTeams(List<ProLeagueRepository.ProMatch> matches, List<ProLeagueRepository.ProDraft> drafts,
                                        List<String> wrong) {
        Map<String, ProLeagueRepository.ProMatch> byId = new HashMap<>();
        matches.forEach(m -> byId.put(m.id(), m));
        for (ProLeagueRepository.ProDraft d : drafts) {
            ProLeagueRepository.ProMatch m = byId.get(d.matchId());
            if (m == null) continue;                              // unknown matches are reported by the server
            if (!java.util.Set.copyOf(List.of(d.blueTeamId(), d.redTeamId())).equals(java.util.Set.copyOf(List.of(m.team1Id(), m.team2Id())))) {
                wrong.add(d.id() + " (" + d.blueTeamId() + " vs " + d.redTeamId() + ", match is "
                        + m.team1Id() + " vs " + m.team2Id() + ")");
            }
        }
    }

    /** National event matches and drafts share the professional CSV column layouts. */
    private static void nationalEvents(Path home) throws Exception {
        Path dir = home.resolve("data/national-events/asian-games/2026");
        Path matchesFile = dir.resolve("matches.csv");
        Path draftsFile = dir.resolve("drafts.csv");
        List<String> matchHeader = Csv.split(Files.readAllLines(matchesFile).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow());
        List<String> draftHeader = Csv.split(Files.readAllLines(draftsFile).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#")).findFirst().orElseThrow());
        check(matchHeader.equals(List.of("match_id", "league_id", "season", "week", "day", "team1_id",
                "team2_id", "team1_score", "team2_score", "status", "scheduled_time", "completed_time",
                "match_type", "best_of", "mvp", "stage", "stage_group")), "national matches use the exact pro-matches.csv columns");
        check(draftHeader.equals(List.of("draft_id", "match_id", "league_id", "season", "game_number",
                "blue_team_id", "red_team_id", "blue_bans", "red_bans", "blue_picks", "red_picks",
                "blue_side", "winner_team_id", "patch", "map", "duration", "mvp")),
                "national drafts use the exact pro-drafts.csv columns");
        List<Csv.Row> matches = Csv.read(matchesFile, 14);
        check(!matches.isEmpty(), "Asian Games matches load using the shared match schema");
        check(matches.stream().allMatch(r -> r.text(1).equals("asian_games_2026")
                && java.util.Set.of("group", "playoff", "quarterfinal", "semifinal", "grand final", "third place").contains(r.text(12).toLowerCase(java.util.Locale.ROOT))),
                "national match rows identify the event and supported group/playoff stage in shared fields");
        List<Csv.Row> drafts = Csv.read(draftsFile, 16);
        check(!drafts.isEmpty() && drafts.stream().allMatch(r ->
                r.text(0).equals(r.text(1) + "_g" + r.text(4))
                        && r.text(2).equals("asian_games_2026")),
                "national draft CSV loads using the shared draft schema");
    }


    /** Data-defined brackets resolve participants from source matches without copying their results. */
    private static void brackets(Path home) throws Exception {
        Path asian = home.resolve("data/national-events/asian-games/2026");
        List<BracketRepository.SourceMatch> matches = new java.util.ArrayList<>();
        for (Csv.Row r : Csv.read(asian.resolve("matches.csv"), 14)) {
            matches.add(new BracketRepository.SourceMatch(r.text(0), r.text(1), r.text(2),
                    r.text(5), r.text(6), r.integer(7, -1), r.integer(8, -1), r.text(9)));
        }
        List<BracketRepository.Team> teams = new java.util.ArrayList<>();
        for (Csv.Row r : Csv.read(asian.resolve("teams.csv"), 7)) {
            teams.add(new BracketRepository.Team(r.text(0), r.text(7)));
        }
        BracketRepository repo = BracketRepository.load(asian.resolve("brackets.json"),
                "asian_games_2026", "2026", matches, teams);
        check(repo.brackets().size() == 1 && repo.matches().size() == 7,
                "Asian Games bracket config loads its seven linked playoff matches");
        List<BracketRepository.ResolvedMatch> resolved = repo.resolve(matches, List.of());
        BracketRepository.ResolvedMatch finalMatch = resolved.stream()
                .filter(m -> m.definition().matchId().equals("asian_games_2026_po_7")).findFirst().orElseThrow();
        check(finalMatch.team1().resolved() && finalMatch.team1().teamId().equals("mya")
                        && finalMatch.team2().resolved() && finalMatch.team2().teamId().equals("idn"),
                "winner slots resolve through quarterfinals, semifinals and the grand final");
        List<BracketRepository.SourceMatch> live = matches.stream().map(m ->
                m.id().equals("asian_games_2026_po_1")
                        ? new BracketRepository.SourceMatch(m.id(), m.scopeId(), m.season(), m.team1Id(), m.team2Id(),
                                m.team1Score(), m.team2Score(), "live") : m).toList();
        BracketRepository.ResolvedMatch semi = repo.resolve(live, List.of()).stream()
                .filter(m -> m.definition().matchId().equals("asian_games_2026_po_5")).findFirst().orElseThrow();
        check(!semi.team1().resolved() && semi.team2().resolved(),
                "a live upstream match never resolves its winner slot from an in-progress score");

        Path caec = home.resolve("data/national-events/china-asean/2026");
        List<BracketRepository.SourceMatch> caecMatches = new java.util.ArrayList<>();
        for (Csv.Row r : Csv.read(caec.resolve("matches.csv"), 14)) {
            caecMatches.add(new BracketRepository.SourceMatch(r.text(0), r.text(1), r.text(2),
                    r.text(5), r.text(6), r.integer(7, -1), r.integer(8, -1), r.text(9)));
        }
        List<BracketRepository.Team> caecTeams = new java.util.ArrayList<>();
        for (Csv.Row r : Csv.read(caec.resolve("teams.csv"), 7)) {
            caecTeams.add(new BracketRepository.Team(r.text(0), r.text(7)));
        }
        BracketRepository caecRepo = BracketRepository.load(caec.resolve("brackets.json"),
                "caec_2026", "2026", caecMatches, caecTeams);
        check(caecRepo.matches().size() == 4, "CAEC bracket config loads its semifinals and placement matches");
        BracketRepository.ResolvedMatch third = caecRepo.resolve(caecMatches, List.of()).stream()
                .filter(m -> m.definition().matchId().equals("caec_2026_po_3")).findFirst().orElseThrow();
        check(third.team1().resolved() && third.team2().resolved(),
                "loser slots resolve for a completed third-place match");

        for (String relative : List.of(
                "iesf/2025-women", "iesf/2025-men",
                "sea-games/2025-women", "sea-games/2025-men",
                "iesf/2026-women", "iesf/2026-men")) {
            Path eventDir = home.resolve("data/national-events").resolve(relative);
            Csv.Row event = Csv.readRows(home.resolve("data/national-events/events.csv"), 10, "event_id").stream()
                    .filter(e -> e.text(8).equals(relative)).findFirst().orElseThrow();
            List<BracketRepository.SourceMatch> eventMatches = new java.util.ArrayList<>();
            for (Csv.Row r : Csv.read(eventDir.resolve("matches.csv"), 14)) {
                eventMatches.add(new BracketRepository.SourceMatch(r.text(0), r.text(1), r.text(2),
                        r.text(5), r.text(6), r.integer(7, -1), r.integer(8, -1), r.text(9)));
            }
            List<BracketRepository.Team> eventTeams = new java.util.ArrayList<>();
            for (Csv.Row r : Csv.readRows(eventDir.resolve("teams.csv"), 7, "team_id")) {
                eventTeams.add(new BracketRepository.Team(r.text(0), r.text(7)));
            }
            BracketRepository eventBracket = BracketRepository.load(eventDir.resolve("brackets.json"),
                    event.text(0), eventMatches.isEmpty() ? "" : eventMatches.get(0).season(), eventMatches, eventTeams);
            check(!eventBracket.matches().isEmpty(),
                    relative + " national playoff bracket loads and links to existing matches");
        }

        Path invalid = Files.createTempFile("jongrai-bracket-cycle", ".json");
        try {
            Files.writeString(invalid, """
                    {"version":1,"brackets":[{"id":"main","name":"Main","rounds":[
                      {"id":"one","name":"One","matches":[
                        {"match_id":"cycle_a","team1":{"type":"team","id":"a"},
                         "team2":{"type":"winner","match_id":"cycle_b"}},
                        {"match_id":"cycle_b","team1":{"type":"loser","match_id":"cycle_a"},
                         "team2":{"type":"team","id":"b"}}
                      ]}
                    ]}]}
                    """);
            List<BracketRepository.SourceMatch> cycleMatches = List.of(
                    new BracketRepository.SourceMatch("cycle_a", "test", "1", "a", "b", -1, -1, "scheduled"),
                    new BracketRepository.SourceMatch("cycle_b", "test", "1", "a", "b", -1, -1, "scheduled"));
            boolean cycleRejected = false;
            try {
                BracketRepository.load(invalid, "test", "1", cycleMatches,
                        List.of(new BracketRepository.Team("a", ""), new BracketRepository.Team("b", "")));
            } catch (java.io.IOException e) {
                cycleRejected = e.getMessage().contains("cycle");
            }
            check(cycleRejected, "a circular winner/loser dependency is rejected with a clear validation error");
        } finally {
            Files.deleteIfExists(invalid);
        }
    }

    private static void nationElo(Path home) throws Exception {
        NationEloRankingService.Result result = new NationEloRankingService(home)
                .calculate(java.time.Instant.parse("2026-12-03T00:00:00Z"));
        java.util.Set<String> rankedCountries = result.countries().stream()
                .map(NationEloRankingService.CountryRating::countryCode)
                .collect(java.util.stream.Collectors.toSet());
        check(rankedCountries.equals(result.history().keySet()),
                "Nation ELO ranks exactly the countries that appear in included match history");
        check(result.includedMatches() > 0, "Nation ELO processes completed national matches");
        int historyEntries = result.history().values().stream().mapToInt(List::size).sum();
        check(historyEntries == result.includedMatches() * 2,
                "each included national match creates one history entry for each country");
        NationEloRankingService.CountryRating cambodia = result.countries().stream()
                .filter(c -> c.countryCode().equals("KH")).findFirst().orElseThrow();
        List<NationEloRankingService.HistoryEntry> cambodiaHistory = result.history().get("KH");
        java.util.Set<String> cambodiaEvents = cambodiaHistory.stream()
                .map(NationEloRankingService.HistoryEntry::eventId)
                .collect(java.util.stream.Collectors.toSet());
        int cambodiaMaps = cambodiaHistory.stream()
                .mapToInt(h -> h.mapsWon() + h.mapsLost()).sum();
        check(cambodia.seriesPlayed() == cambodiaHistory.size()
                        && cambodia.mapsPlayed() == cambodiaMaps,
                "Cambodia's ELO totals match its actual match history (series="
                        + cambodia.seriesPlayed() + "/" + cambodiaHistory.size()
                        + ", maps=" + cambodia.mapsPlayed() + "/" + cambodiaMaps + ")");
        check(cambodiaEvents.contains("asian_games_2026") && cambodiaEvents.contains("caec_2026"),
                "Cambodia's Nation ELO history combines Asian Games and CAEC: " + cambodiaEvents);
        check(result.countries().stream().allMatch(c -> c.rating() >= 1000 && c.rating() <= 2000),
                "Nation ELO ratings remain finite and within a reasonable range for current archived results");
    }

    private static void pro(Path home) throws Exception {
        ProLeagueRepository pro = ProLeagueRepository.load(home.resolve("data"));

        Path seasonDir = home.resolve("data/pro-seasons/2026-split-2");
        List<BracketRepository.SourceMatch> bracketSources = new java.util.ArrayList<>();
        for (Csv.Row row : Csv.read(seasonDir.resolve("pro-matches.csv"), 14)) {
            bracketSources.add(new BracketRepository.SourceMatch(row.text(0), row.text(1), row.text(2),
                    row.text(5), row.text(6), row.integer(7, -1), row.integer(8, -1), row.text(9)));
        }
        Map<String, String> bracketSeasons = Map.of(
                "mpl_kh", "Season 11", "mpl_ph", "Season 18", "mpl_my", "Season 18",
                "mpl_id", "Season 18", "msl_mm", "Season 4", "mtc", "Season 8",
                "mpl_mena", "Season 10", "mpl_sg", "Season 12", "cnm", "Season 3");
        Map<String, Integer> bracketMatchCounts = Map.of(
                "mpl_kh", 8, "mpl_ph", 8, "mpl_my", 8, "mpl_id", 8, "msl_mm", 10,
                "mtc", 10, "mpl_mena", 8, "mpl_sg", 8, "cnm", 8);
        for (Map.Entry<String, String> entry : bracketSeasons.entrySet()) {
            Path config = home.resolve("data/pro-brackets").resolve(entry.getKey())
                    .resolve(entry.getValue() + ".json");
            List<BracketRepository.Team> leagueTeams = new java.util.ArrayList<>();
            for (Csv.Row row : Csv.read(seasonDir.resolve("pro-teams.csv"), 7)) {
                if (row.text(1).equals(entry.getKey()) && row.text(2).equals(entry.getValue())) {
                    leagueTeams.add(new BracketRepository.Team(row.text(0), row.text(10)));
                }
            }
            BracketRepository bracket = BracketRepository.load(config, entry.getKey(),
                    entry.getValue(), bracketSources, leagueTeams);
            check(bracket.matches().size() == bracketMatchCounts.get(entry.getKey()),
                    entry.getKey() + " " + entry.getValue() + " playoff bracket loads every archived match");
            check(bracket.brackets().stream().flatMap(b -> b.rounds().stream())
                            .allMatch(round -> round.column() > 0 && !round.lane().isBlank()),
                    entry.getKey() + " " + entry.getValue() + " playoff rounds define a valid visual lane");
            if (entry.getKey().equals("mpl_kh")) {
                // Regression guard: the Java validator must accept the static-image metadata that
                // brackets.schema.json allows and the web bracket renderer uses. Tested on a copy of
                // the real bracket with an image added, so the site itself shows the drawn bracket.
                String withImage = Files.readString(config).replaceFirst("\\{",
                        "{ \"image\": \"/bracket/Test_Bracket.png\", \"imageTitle\": \"Test bracket\", \"imageAlt\": \"Test bracket image\",");
                Path imageConfig = Files.createTempFile("jongrai-bracket-image", ".json");
                try {
                    Files.writeString(imageConfig, withImage);
                    BracketRepository imageBracket = BracketRepository.load(imageConfig, entry.getKey(),
                            entry.getValue(), bracketSources, leagueTeams);
                    Map<?, ?> parsed = (Map<?, ?>) Json.parse(withImage);
                    check(imageBracket.matches().size() == bracketMatchCounts.get(entry.getKey())
                                    && "/bracket/Test_Bracket.png".equals(parsed.get("image"))
                                    && "Test bracket".equals(parsed.get("imageTitle")),
                            "static bracket image metadata is accepted by the Java bracket loader");
                } finally {
                    Files.deleteIfExists(imageConfig);
                }
                BracketRepository.BracketMatch lower = bracket.match("mpl_kh_s11_po_5");
                BracketRepository.BracketMatch grand = bracket.match("mpl_kh_s11_po_8");
                check(lower.team1().type().equals("loser") && lower.team2().type().equals("loser")
                                && grand.team1().type().equals("winner") && grand.team2().type().equals("winner"),
                        "MPL KH S11 double-elimination progression uses winner/loser sources");
            }
        }
        check(!pro.leagues().isEmpty() && pro.allCompetitions().size() == java.util.Arrays.stream(CompetitionTier.values())
                        .mapToInt(t -> pro.competitions(t).size()).sum(),
                "every competition tier loads from its own registry");
        check(pro.currentDrafts().size() <= pro.allDrafts().size(),
                "current-edition drafts are a subset of all archived drafts");
        check(EloRankingService.teamKey("flash", "mpl_kh", "flkh")
                        .equals(EloRankingService.teamKey("flash", "mct_ea", "flash")),
                "the same club_id shares one Club ELO identity across domestic and international competitions");
        ProLeagueRepository.ProStanding mtcTop = pro.standings("mtc", "Season 8").get(0);
        check(mtcTop.teamId().equals("aur") && mtcTop.won() == 13 && mtcTop.points() == 37,
                "MTC S8 applies 3 points for 2-0 and 2 points for 2-1 wins: " + mtcTop);
        List<ProLeagueRepository.ProStanding> table = pro.standings("mpl_kh", "Season 11");
        check(table.size() == 10, "the MPL KH S11 table lists all 10 teams");
        List<ProLeagueRepository.ProTeam> sgTeams = pro.teamsInLeague("mpl_sg", "Season 12");
        check(sgTeams.size() == 10 && sgTeams.stream().filter(t -> t.group().equals("A")).count() == 5
                && sgTeams.stream().filter(t -> t.group().equals("B")).count() == 5,
                "MPL Singapore S12 has five teams in each regular-season group");
        List<ProLeagueRepository.ProStanding> sgStandings = pro.standings("mpl_sg", "Season 12");
        check(sgStandings.size() == 10 && sgStandings.stream().filter(s -> s.position() <= 5).count() == 10,
                "MPL Singapore group standings rank independently");
        List<String> amerNorth = pro.standings("mct_amer", "2026 Sao Paulo").stream().limit(8).map(ProLeagueRepository.ProStanding::teamId).toList();
        check(amerNorth.equals(List.of("vnd", "nh", "lyon", "rto", "b2g", "tuna", "stmn", "u2")),
                "MCT Americas North Swiss table follows its tiebreakers (match difference, Buchholz, head-to-head): " + amerNorth);
        List<String> amerSouth = pro.standings("mct_amer", "2026 Sao Paulo").stream().skip(8).limit(8).map(ProLeagueRepository.ProStanding::teamId).toList();
        check(amerSouth.equals(List.of("9z", "octa", "dmx", "a7", "e7", "infi", "drbr", "tec")),
                "MCT Americas South Swiss table puts Infinity over Dragon Empire on Buchholz win rate: " + amerSouth);
        List<ProLeagueRepository.ProStanding> mctSeaStandings = pro.standings("mct_sea", "2026");
        Map<String, ProLeagueRepository.ProStanding> mctSeaByTeam = new LinkedHashMap<>();
        mctSeaStandings.forEach(row -> mctSeaByTeam.put(row.teamId(), row));
        check(mctSeaStandings.size() == 12
                        && mctSeaStandings.stream().mapToInt(ProLeagueRepository.ProStanding::played).sum() == 24,
                "MCT SEA group-stage standings include its twelve finished matches and all twelve teams");
        List<ProLeagueRepository.ProStanding> lastChance = pro.standings("mct_sea", "2026", "Last Chance");
        check(pro.stages("mct_sea", "2026").equals(List.of("Last Chance")) && lastChance.size() == 3
                        && lastChance.get(0).teamId().equals("3v") && lastChance.get(0).points() == 2
                        && lastChance.stream().allMatch(r -> r.played() == 2 && r.stage().equals("Last Chance")),
                "MCT SEA's Last Chance is its own single round-robin table (3 teams, 3V first), kept out of the group tables");
        check(mctSeaByTeam.get("fcon") != null && mctSeaByTeam.get("fcon").played() == 2
                        && mctSeaByTeam.get("fcon").won() == 2 && mctSeaByTeam.get("fcon").points() == 2,
                "MCT SEA group-stage wins update the team's played, wins, and points");
        check(mctSeaByTeam.get("esb") != null && mctSeaByTeam.get("esb").played() == 2
                        && mctSeaByTeam.get("esb").lost() == 2 && mctSeaByTeam.get("esb").ga() == 2,
                "MCT SEA group-stage losses update the team's record and games against");
        StringBuilder got = new StringBuilder();
        for (ProLeagueRepository.ProStanding s : table) {
            got.append(s.teamId()).append(' ').append(s.won()).append('-').append(s.lost()).append(' ')
                    .append(s.gf()).append('-').append(s.ga()).append(' ').append(s.points()).append(';');
        }
        // the official final regular-season table on mplcambodia.com, 2026-11-07
        String official = "vgr 9-0 18-4 9;rvz 8-1 17-8 8;pro 6-3 14-8 6;flkh 5-4 13-8 5;val 5-4 12-10 5;"
                + "tnr 5-4 13-12 5;gxl 4-5 11-11 4;eye 2-7 7-14 2;sys 1-8 4-16 1;gxp 0-9 0-18 0;";
        check(got.toString().equals(official), "calculated standings match the official MPL KH S11 table: " + got);
        pointsRules(home);
        tiebreaks();
        StringBuilder ph = new StringBuilder();
        for (ProLeagueRepository.ProStanding s : pro.standings("mpl_ph", "Season 18")) {
            ph.append(s.teamId()).append(' ').append(s.won()).append('-').append(s.lost()).append(' ')
                    .append(s.gf()).append('-').append(s.ga()).append(';');
        }
        // the final MPL PH S18 regular-season table on Wikipedia, 2026-11-07
        String phOfficial = "tlph 12-2 25-6;flcn 12-2 26-10;onic 9-5 21-14;rora 9-5 20-13;omg 7-7 15-18;"
                + "tnc 4-10 14-22;apbr 3-11 10-23;twis 0-14 3-28;";
        check(ph.toString().equals(phOfficial), "calculated standings match the MPL PH S18 table: " + ph);
        StringBuilder my = new StringBuilder();
        for (ProLeagueRepository.ProStanding s : pro.standings("mpl_my", "Season 18")) {
            my.append(s.teamId()).append(' ').append(s.won()).append('-').append(s.lost()).append(' ')
                    .append(s.gf()).append('-').append(s.ga()).append(';');
        }
        // the final MPL MY S18 regular-season table on mlbbhub.com, 2026-11-07
        String myOfficial = "srg 11-3 24-8;tr 10-4 22-11;vms 10-4 22-14;ig 7-7 17-17;btrm 6-8 17-19;"
                + "flmy 5-9 13-19;ac 4-10 10-24;rrq 3-11 11-24;";
        check(my.toString().equals(myOfficial), "calculated standings match the MPL MY S18 table: " + my);
        StringBuilder id = new StringBuilder();
        for (ProLeagueRepository.ProStanding s : pro.standings("mpl_id", "Season 18")) {
            id.append(s.teamId()).append(' ').append(s.won()).append('-').append(s.lost()).append(' ')
                    .append(s.gf()).append('-').append(s.ga()).append(';');
        }
        // the official final MPL ID S18 regular-season table on id-mpl.com, 2026-11-07
        String idOfficial = "tlid 12-4 26-11;navi 12-4 25-12;ae 10-6 23-13;btr 10-6 21-18;evos 8-8 19-21;"
                + "onicid 7-9 19-21;dewa 5-11 14-25;rrqid 4-12 14-27;geek 4-12 13-26;";
        check(id.toString().equals(idOfficial), "calculated standings match the official MPL ID S18 table: " + id);
        StringBuilder mm = new StringBuilder();
        for (ProLeagueRepository.ProStanding s : pro.standings("msl_mm", "Season 4")) {
            mm.append(s.teamId()).append(' ').append(s.won()).append('-').append(s.lost()).append(' ')
                    .append(s.gf()).append('-').append(s.ga()).append(';');
        }
        // the final MSL MM S4 regular-season table on Liquipedia, 2026-11-08 (MYTH's forfeit to FCON counts as 0-2)
        String mmOfficial = "yg 9-0 18-1;fcon 8-1 16-4;tecbg 7-2 14-6;secret 5-4 13-9;mseal 4-5 10-13;"
                + "aies 4-5 9-12;wyv 3-6 8-13;t7 3-6 9-15;dfam 2-7 7-15;pld 0-9 2-18;";
        check(mm.toString().equals(mmOfficial), "calculated standings match the MSL MM S4 table: " + mm);
        MapStats maps = new MapStats(pro.currentDrafts());
        check(maps.maps().stream().noneMatch(m -> m.name().startsWith("Default"))
                && maps.games("Default Map") == 0, "map stats skip the Default Map placeholder");
        check(maps.maps().stream().allMatch(m -> java.nio.file.Files.exists(home.resolve("web/icons").resolve(m.icon()))),
                "every arena map has its icon in web/icons");
        {
            NewsRepository news = new NewsRepository(home.resolve("data/news"));
            Map<String, Hero> pool = HeroRepository.loadCsv(home.resolve("data/heroes.csv"));
            List<String> newsProblems = news.validate(pool.keySet(), home.resolve("web/news"));
            check(newsProblems.isEmpty(), "every news article reads cleanly, with its images in web/news/ and real heroes: " + newsProblems);
            Path linkDir = Files.createTempDirectory("jongrai-news-links");
            try {
                Files.writeString(linkDir.resolve("2026-01-01-a.txt"),
                        "title: A\ndate: 2026-01-01\n\nRead [the B story](/news/2026-01-02-b) and [site](https://example.com).\n");
                Files.writeString(linkDir.resolve("2026-01-02-b.txt"),
                        "title: B\ndate: 2026-01-02\n\nBack to [A](/news/2026-01-01-a).\n\n---km\nត្រឡប់ទៅ [A](/news/2026-01-01-a)។\n");
                check(new NewsRepository(linkDir).validate(java.util.Set.of(), linkDir).isEmpty(),
                        "links between news articles that exist are fine");
                Files.writeString(linkDir.resolve("2026-01-03-c.txt"), "title: C\ndate: 2026-01-03\n\nSee [gone](/news/2026-09-09-nope).\n");
                List<String> broken = new NewsRepository(linkDir).validate(java.util.Set.of(), linkDir);
                check(broken.size() == 1 && broken.get(0).contains("2026-09-09-nope"), "a link to a missing article is reported: " + broken);
            } finally {
                try (var files = Files.list(linkDir)) { for (Path f : files.toList()) Files.deleteIfExists(f); }
                Files.deleteIfExists(linkDir);
            }
            NewsRepository.Article tpl = NewsRepository.parse(home.resolve("data/news/_TEMPLATE.txt"));
            check(tpl.heroes().equals(List.of("Granger", "Claude")) && tpl.body().startsWith("Write the story here") && !tpl.bodyKm().isEmpty()
                    && news.all().stream().noneMatch(a -> a.slug().startsWith("_")),
                    "the news template reads as a valid article but never shows on the site");
            NewsRepository.Article first = news.loaded().get(news.loaded().size() - 1);
            news.setClock(java.time.Clock.fixed(first.publishAt().minusMinutes(1).toInstant(), NewsRepository.ZONE));
            boolean hiddenBefore = news.find(first.slug()) == null;
            news.setClock(java.time.Clock.fixed(first.publishAt().toInstant(), NewsRepository.ZONE));
            check(hiddenBefore && news.find(first.slug()) != null, "a news article stays hidden until its date and time, then appears");
        }
        MapEffects fx = MapEffects.load(home.resolve("data"));
        Map<String, Hero> heroes = HeroRepository.loadCsv(home.resolve("data/heroes.csv"));
        check(fx.maps().size() == 7 && fx.maps().stream().allMatch(m -> maps.maps().stream().anyMatch(a -> a.name().equals(m))),
                "maps.csv describes the same 7 arena maps the pro drafts use: " + fx.maps());
        check(fx.maps().stream().allMatch(m -> !fx.effects(m).isEmpty()), "every arena map has at least one map effect");
        check(fx.unknownHeroes(heroes.keySet()).isEmpty(), "every hero in hero-traits.csv is a real hero: " + fx.unknownHeroes(heroes.keySet()));
        check(fx.all().stream().allMatch(e -> heroes.values().stream().anyMatch(h -> fx.matches(e, h))),
                "every map effect matches at least one hero");
        MapStats withFx = new MapStats(pro.currentDrafts(), fx);
        MapStats.Nudge grass = withFx.nudge("Dangerous Grass", heroes.get("franco")), wisps = withFx.nudge("Revealing Wisps", heroes.get("natalia"));
        check(grass.reasons().contains("Dangerous Grass: more bushes to ambush from") && wisps.against().contains("Revealing Wisps: wisps reveal hidden heroes")
                && withFx.nudge("Revealing Wisps", heroes.get("natalia")).score() < maps.nudge("Revealing Wisps", heroes.get("natalia")).score(),
                "map effects lift Franco on Dangerous Grass and drag Natalia down on Revealing Wisps");
        {
            String kmAll = java.nio.file.Files.readString(home.resolve("web/lang/km.json"));
            List<String> noKm = new java.util.ArrayList<>();
            fx.all().forEach(e -> { if (!kmAll.contains("\"dr.fx." + e.id() + "\":")) noKm.add("dr.fx." + e.id()); });
            fx.maps().forEach(m -> { if (!kmAll.contains("\"dr.mapfx.desc." + Hero.slugOf(m) + "\":")) noKm.add("dr.mapfx.desc." + Hero.slugOf(m)); });
            check(noKm.isEmpty(), "every map description and map effect has a Khmer string: missing " + noKm);
        }
        check(pro.allDrafts().stream().allMatch(d -> d.id().equals(d.matchId() + "_g" + d.gameNumber())),
                "every draft id is its match id plus _g<game>, so ids stay unique across seasons");
        // every key a page marks for translation has a Khmer string (a missing one would silently show English)
        String km = java.nio.file.Files.readString(home.resolve("web/lang/km.json"));
        java.util.List<String> missingKm = new java.util.ArrayList<>();
        try (var pages = java.nio.file.Files.list(home.resolve("web"))) {
            for (Path page : pages.filter(f -> f.toString().endsWith(".html")).toList()) {
                var m = java.util.regex.Pattern.compile("data-i18n(?:-html|-title|-label|-ph)?=\"([^\"]+)\"").matcher(java.nio.file.Files.readString(page));
                while (m.find()) if (!km.contains("\"" + m.group(1) + "\":")) missingKm.add(page.getFileName() + ":" + m.group(1));
            }
        }
        check(missingKm.isEmpty(), "every data-i18n key in the pages has a Khmer string in web/lang/km.json: missing " + missingKm);
        check(ProLeagueRepository.streak("WWLWW").equals("W2") && ProLeagueRepository.streak("").equals("")
                && ProLeagueRepository.streak("LLL").equals("L3"), "the current streak is the last unbroken run");
        check(ProLeagueRepository.isUnresolvedTeamId("TBD")
                        && ProLeagueRepository.isUnresolvedTeamId("TBA")
                        && ProLeagueRepository.isUnresolvedTeamId("tba")
                        && !ProLeagueRepository.isUnresolvedTeamId("TEAM_MISSING")
                        && !ProLeagueRepository.isUnresolvedTeamId(""),
                "only explicit TBD/TBA values are accepted as unresolved team placeholders");
        List<String> teamWarnings = pro.validate(java.util.Set.of(), home.resolve("web/teams")).stream()
                .filter(w -> w.contains("unknown team")).toList();
        check(teamWarnings.isEmpty(),
                "every match names a listed team (or uses an explicit TBD/TBA placeholder): " + teamWarnings);
    }

    /** The admin page changes exactly one row of a match file and refuses results that cannot happen. */
    private static void matchEditor(Path home) throws Exception {
        String file = "match_id,league_id,season,week,day,team1_id,team2_id,team1_score,team2_score,status,scheduled_time,completed_time,match_type,best_of,mvp\r\n"
                + "# a comment, kept as it is\r\n"
                + "m1,lg,S1,1,1,aaa,bbb,,,scheduled,2026-12-20 - 17:00 ICT,,regular,3,\r\n"
                + "m2,lg,S1,1,1,ccc,bbb,2,1,finished,\"Dec 1, 2026\",,regular,3,\r\n"
                + "\n"
                + "m3,lg,S1,6,1,TBD,TBD,,,scheduled,,,playoff,5,";
        Set<String> teams = Set.of("aaa", "bbb", "ccc");
        Map<String, String> m1 = MatchEditor.row(file, "m1");
        check(m1 != null && m1.get("team1_id").equals("aaa") && m1.get("best_of").equals("3"), "admin: a match row is read by column name");
        check("Dec 1, 2026".equals(MatchEditor.row(file, "m2").get("scheduled_time")), "admin: a quoted field with a comma reads back whole");
        check(MatchEditor.row(file, "nope") == null, "admin: an unknown match id is not found");

        Map<String, String> live = MatchEditor.clean(m1, Map.of("status", "LIVE", "team1_score", "1", "team2_score", "0"), teams);
        check(live.equals(Map.of("status", "live", "team1_score", "1", "team2_score", "0")), "admin: only the changed columns are written, status lower-cased");
        String after = MatchEditor.apply(file, "m1", live);
        check(after.equals(file.replace("aaa,bbb,,,scheduled,", "aaa,bbb,1,0,live,")), "admin: only the edited row changes, CRLF and comments kept");
        String quoted = MatchEditor.apply(file, "m2", Map.of("mvp", "Kairi"));
        check(quoted.contains("m2,lg,S1,1,1,ccc,bbb,2,1,finished,\"Dec 1, 2026\",,regular,3,Kairi\r\n"), "admin: a field with a comma stays quoted after an edit");
        check(MatchEditor.apply(file, "m3", Map.of("team1_id", "aaa")).endsWith("m3,lg,S1,6,1,aaa,TBD,,,scheduled,,,playoff,5,"), "admin: the last row without a line break is edited in place");
        check(MatchEditor.clean(m1, Map.of("status", "scheduled", "team1_score", "0", "team2_score", "0"), teams).isEmpty(),
                "admin: a scheduled 0-0 keeps the file's blank scores, so nothing changes");

        String[][] refused = {
                {"m1", "status=done"}, {"m1", "status=finished|team1_score=1|team2_score=0"}, {"m1", "status=live|team1_score=3|team2_score=0"},
                {"m1", "status=live|team1_score=2|team2_score=2"}, {"m1", "team1_id=zzz"}, {"m1", "team2_id=aaa"},
                {"m3", "status=live"}, {"m1", "team1_score=x"}, {"m1", "mvp=a\nb"}};
        for (String[] r : refused) {
            Map<String, String> req = new LinkedHashMap<>();
            for (String kv : r[1].split("\\|")) req.put(kv.substring(0, kv.indexOf('=')), kv.substring(kv.indexOf('=') + 1));
            boolean rejected = false;
            try {
                MatchEditor.clean(MatchEditor.row(file, r[0]), req, teams);
            } catch (MatchEditor.Rejected e) {
                rejected = true;
            }
            check(rejected, "admin: refuses " + r[0] + " " + r[1]);
        }
        Map<String, String> bo2 = new LinkedHashMap<>(m1);
        bo2.put("best_of", "2");
        check(MatchEditor.clean(bo2, Map.of("status", "finished", "team1_score", "1", "team2_score", "1"), teams).get("status").equals("finished"),
                "admin: a BO2 may finish 1-1");
        boolean noRow = false;
        try { MatchEditor.apply(file, "gone", Map.of("status", "live")); } catch (MatchEditor.Rejected e) { noRow = true; }
        check(noRow, "admin: editing a match that is not in the file is refused");

        List<Path> files = MatchEditor.matchFiles(home);
        check(files.stream().noneMatch(f -> f.toString().contains("template")), "admin: template seasons are not offered for editing");
        check(files.stream().anyMatch(f -> MatchEditor.repoPath(home, f).startsWith("data/national-events/")), "admin: national event match files are found");
        check(files.stream().anyMatch(f -> MatchEditor.repoPath(home, f).startsWith("data/pro-seasons/")), "admin: club match files are found");
    }

    /** The admin draft editor stores exactly one row and refuses drafts that cannot be right. */
    private static void draftEditor(Path home) throws Exception {
        String file = "# drafts\r\n"
                + "draft_id,match_id,league_id,season,game_number,blue_team_id,red_team_id,blue_bans,red_bans,blue_picks,red_picks,blue_side,winner_team_id,patch,map,duration,mvp\r\n"
                + "m1_g1,m1,lg,S1,1,aaa,bbb,Fanny,Ling,Alice;Fredrinn;Zhuxin;Atlas;Moskov,Arlott;Nolan;Selena;Gloo;Claude,1,aaa,2.2.38,Flying Cloud,16:31,Kairi\r\n"
                + "m2_g1,m2,lg,S1,1,ccc,aaa,,,Alice;Fredrinn;Zhuxin;Atlas;Moskov,Arlott;Nolan;Selena;Gloo;Claude,,ccc,2.2.38,,,\r\n";
        List<String> header = DraftEditor.header(file);
        Map<String, String> roster = new LinkedHashMap<>();
        for (String h : List.of("Fanny", "Ling", "Alice", "Fredrinn", "Zhuxin", "Atlas", "Moskov", "Arlott", "Nolan", "Selena", "Gloo",
                "Claude", "Hayabusa", "Yi Sun-shin", "Lancelot")) roster.put(h.toLowerCase(), h);
        DraftEditor.Match m = new DraftEditor.Match("m1", "lg", "S1", "aaa", "bbb", 3, roster, Set.of("Flying Cloud", "Broken Walls"));
        check(DraftEditor.header(file).get(0).equals("draft_id"), "drafts: the header is found after comments");
        check(DraftEditor.rows(file, "m1").size() == 1 && DraftEditor.rows(file, "m1").get(0).get("mvp").equals("Kairi"), "drafts: a match's drafts are read by column");
        check(DraftEditor.draftsFile(Path.of("x", "pro-matches.csv")).getFileName().toString().equals("pro-drafts.csv")
                && DraftEditor.draftsFile(Path.of("x", "matches.csv")).getFileName().toString().equals("drafts.csv"), "drafts: each match file has its drafts file");

        Map<String, String> g2 = new LinkedHashMap<>(Map.of("game_number", "2", "blue_team_id", "bbb", "red_team_id", "aaa",
                "blue_bans", "hayabusa;LANCELOT", "red_bans", "", "blue_picks", "Alice;Fredrinn;Zhuxin;Atlas;Moskov",
                "red_picks", "Arlott;Nolan;Selena;Gloo;Claude", "winner_team_id", "aaa", "map", "broken walls"));
        g2.put("duration", "12:05");
        g2.put("patch", "2.2.38");
        g2.put("mvp", "Someone, Jr.");
        Map<String, String> row = DraftEditor.clean(m, g2, header, null);
        check(row.get("draft_id").equals("m1_g2") && row.get("blue_bans").equals("Hayabusa;Lancelot") && row.get("map").equals("Broken Walls"),
                "drafts: the id comes from the match and game, names take the roster's spelling");
        String added = DraftEditor.upsert(file, row);
        check(added.equals(file.replace("Kairi\r\n", "Kairi\r\nm1_g2,m1,lg,S1,2,bbb,aaa,Hayabusa;Lancelot,,Alice;Fredrinn;Zhuxin;Atlas;Moskov,Arlott;Nolan;Selena;Gloo;Claude,,aaa,2.2.38,Broken Walls,12:05,\"Someone, Jr.\"\r\n")),
                "drafts: a new game goes after the match's last draft, CRLF and comments kept, commas quoted");
        Map<String, String> g1 = new LinkedHashMap<>(DraftEditor.rows(file, "m1").get(0));
        g1.put("duration", "16:40");
        String replaced = DraftEditor.upsert(file, DraftEditor.clean(m, g1, header, "1"));
        check(replaced.equals(file.replace("16:31", "16:40")), "drafts: saving an existing game replaces only its row, blue_side kept");
        check(DraftEditor.delete(added, "m1_g2").equals(file), "drafts: deleting a game removes only its row");
        Map<String, String> g3 = new LinkedHashMap<>(g2);
        g3.put("game_number", "3");
        String three = DraftEditor.upsert(added, DraftEditor.clean(m, g3, header, null));
        check(DraftEditor.upsert(DraftEditor.delete(three, "m1_g2"), row).equals(three), "drafts: a game added back goes between its neighbours, in game order");
        Map<String, String> g1row = DraftEditor.clean(m, new LinkedHashMap<>(DraftEditor.rows(file, "m1").get(0)), header, "1");
        check(DraftEditor.upsert(DraftEditor.delete(added, "m1_g1"), g1row).equals(added), "drafts: game 1 added back goes before game 2");
        Map<String, String> other = new LinkedHashMap<>(g2);
        DraftEditor.Match m3 = new DraftEditor.Match("m3", "lg", "S1", "aaa", "bbb", 3, roster, Set.of());
        other.put("map", "");
        check(DraftEditor.upsert(file, DraftEditor.clean(m3, other, header, null)).endsWith(",,aaa,2.2.38,,12:05,\"Someone, Jr.\"\r\n"),
                "drafts: a match's first draft goes at the end, before the final line break");

        String[][] refused = {{"game_number", "4"}, {"game_number", "x"}, {"blue_team_id", "aaa"}, {"red_team_id", "ccc"},
                {"blue_picks", "Alice;Fredrinn;Zhuxin;Atlas"}, {"blue_picks", "Alice;Fredrinn;Zhuxin;Atlas;Nobody"},
                {"red_bans", "Alice"}, {"blue_bans", "Fanny;Fanny"}, {"blue_bans", "Fanny;Ling;Hayabusa;Lancelot;Yi Sun-shin;Gloo"},
                {"winner_team_id", "ccc"}, {"map", "Moon Base"}, {"duration", "1:2:3"}, {"duration", "12:75"},
                {"patch", "new"}, {"mvp", "a\nb"}};
        for (String[] r : refused) {
            Map<String, String> req = new LinkedHashMap<>(g2);
            req.put(r[0], r[1]);
            boolean rejected = false;
            try { DraftEditor.clean(m, req, header, null); } catch (MatchEditor.Rejected e) { rejected = true; }
            check(rejected, "drafts: refuses " + r[0] + "='" + r[1].replace("\n", "\\n") + "'");
        }
        Map<String, String> live = new LinkedHashMap<>(g2);
        live.put("winner_team_id", "");
        live.put("blue_picks", "Alice;Fredrinn");
        live.put("red_picks", "");
        Map<String, String> liveRow = DraftEditor.clean(m, live, header, null);
        check(liveRow.get("winner_team_id").isEmpty() && liveRow.get("blue_picks").equals("Alice;Fredrinn"),
                "drafts: a game still being played may be saved with no winner and picks missing");
        Map<String, String> wonEarly = new LinkedHashMap<>(live);
        wonEarly.put("winner_team_id", "aaa");
        boolean needsPicks = false;
        try { DraftEditor.clean(m, wonEarly, header, null); } catch (MatchEditor.Rejected e) { needsPicks = true; }
        check(needsPicks, "drafts: a game with a winner needs all five picks on both sides");
        ProLeagueRepository.ProDraft unplayed = new ProLeagueRepository.ProDraft("x_g1", "x", "lg", "S1", 1, "aaa", "bbb", List.of(), List.of(),
                List.of("Alice"), List.of("Nolan"), false, "", "", "Broken Walls", -1, "");
        check(new MapStats(List.of(unplayed)).maps().stream().noneMatch(a -> a.games() > 0),
                "drafts: a game with no winner yet stays out of the map statistics");
        boolean open = false;
        try { DraftEditor.clean(new DraftEditor.Match("m4", "lg", "S1", "aaa", "TBD", 3, roster, Set.of()), g2, header, null); }
        catch (MatchEditor.Rejected e) { open = true; }
        check(open, "drafts: a match with a TBD team takes no drafts yet");
        boolean gone = false;
        try { DraftEditor.delete(file, "m9_g1"); } catch (MatchEditor.Rejected e) { gone = true; }
        check(gone, "drafts: deleting a draft that is not there is refused");
        check(Files.isRegularFile(DraftEditor.draftsFile(MatchEditor.matchFiles(home).get(0))), "drafts: the first match file has a drafts file beside it");
    }
}

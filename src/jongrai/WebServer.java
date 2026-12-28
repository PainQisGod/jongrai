package jongrai;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/** Tiny web server (JDK only, no libraries): serves the pages in web/ and a JSON API over the draft engine. */
public class WebServer {

    private static Path home;                               // folder holding data/ and web/
    private static NewsRepository news;                     // data/news/*.txt, re-read when a file changes
    private static int port;
    private static Map<String, Hero> pool;
    private static final Map<String, Hero> heroBySlug = new HashMap<>();
    private static final Map<String, Item> itemBySlug = new HashMap<>();
    private static Sessions sessions;
    private static ItemRepository gear;
    private static volatile ProLeagueRepository pro;
    private static volatile MapStats mapStats;
    private static MapEffects mapEffects;
    /** Where admin edits are committed; "not configured" without JONGRAI_GITHUB_TOKEN. */
    private static GitHubStore github;
    /** True when nobody can sign in and the server only listens on this computer: the admin page is then open to this computer. */
    private static boolean localAdmin;
    /** Admin saves and the GitHub sync change data files one at a time. */
    private static final Object DATA_LOCK = new Object();
    /** The branch commit the match files were last synced to, so the sync only reads them when something changed. */
    private static volatile String syncedSha = "";
    private static final Map<String, String> icons = new HashMap<>(); // hero name -> icon file name
    private static final Map<String, String> videos = new HashMap<>(); // hero name -> pick animation in web/video
    private static final SuggestionEngine engine = new SuggestionEngine();

    /** The calling visitor's board for this request. Set in route() for the draft endpoints, cleared in handle(). */
    private static final ThreadLocal<Draft> CURRENT = new ThreadLocal<>();
    /** Only these paths touch a visitor's board (and so create or read their session cookie). */
    private static final Set<String> DRAFT_PATHS = Set.of(
            "/api/state", "/api/pick", "/api/ban", "/api/lane", "/api/remove", "/api/reset",
            "/api/analysis", "/api/auto-suggest", "/api/suggest", "/api/bans", "/api/wisdom", "/api/mapplan");
    /** Behind HTTPS the session cookie gets the Secure flag: automatic when JONGRAI_PUBLIC_URL is https, or force it with -Djongrai.secureCookies=true. */
    private static boolean secureCookies() { return Boolean.getBoolean("jongrai.secureCookies") || Auth.secureCookies(); }
    /** Finished AI reads by prompt. A failed future is removed so the user can retry. */
    private static final ConcurrentHashMap<String, CompletableFuture<String>> wisdomCache = new ConcurrentHashMap<>();

    /** Server start time, shown in the page footer so a stale browser copy is obvious. */
    private static final Instant START = Instant.now();
    private static final String BUILD = java.time.LocalDateTime.now()
            .withNano(0).toString().replace('T', ' ');

    private static final Set<String> MUTATING = Set.of(
            "/api/pick", "/api/ban", "/api/lane", "/api/remove", "/api/reset", "/api/wisdom", "/auth/logout", "/api/admin/match", "/api/admin/draft", "/api/admin/draft-delete");
    private static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).withZone(ZoneOffset.UTC);

    /** URL path -> HTML file. Static assets are served from web/ by name. */
    private static final Map<String, String> PAGES = Map.ofEntries(
            Map.entry("/home", "home.html"),
            Map.entry("/heroes", "hero-statistics.html"),
            Map.entry("/league", "pro-league.html"),
            Map.entry("/elo", "elo.html"),
            Map.entry("/league/elo", "elo.html"),
            Map.entry("/league/elo/nation", "nation-elo.html"),
            Map.entry("/league/elo/leagues", "league-reputation.html"),
            Map.entry("/league/international", "international.html"),
            Map.entry("/league/nation", "nation.html"),
            Map.entry("/league/development", "development.html"),
            Map.entry("/league/third-party", "third-party.html"),
            Map.entry("/league/cambodia", "cambodia.html"),
            Map.entry("/international", "international.html"), // legacy bookmark
            Map.entry("/nation", "nation.html"), // legacy bookmark
            Map.entry("/nation/elo", "nation-elo.html"), // legacy bookmark
            Map.entry("/draft", "draft.html"),
            Map.entry("/items", "items.html"),
            Map.entry("/about", "about.html"),
            Map.entry("/admin", "admin.html"),
            Map.entry("/news", "news.html"),
            Map.entry("/index.html", "draft.html")); // old bookmark

    public static void main(String[] args) throws Exception {
        port = parsePort(args);
        home = resolveHome();
        AiCoach.init(home);
        Auth.init(home, port);

        pool = HeroRepository.loadCsv(home.resolve("data/heroes.csv"));
        sessions = new Sessions(pool);
        gear = ItemRepository.load(home.resolve("data/items.csv"), home.resolve("data/hero-builds.csv"));
        pro = ProLeagueRepository.load(home.resolve("data"));
        mapEffects = MapEffects.load(home.resolve("data"));
        mapStats = new MapStats(pro.currentDrafts(), mapEffects);
        loadIcons(home.resolve("data/hero-icons.csv"));
        findVideos(home.resolve("web/video"));
        pool.values().forEach(h -> heroBySlug.put(h.slug(), h));
        gear.items().forEach(i -> itemBySlug.put(i.slug(), i));

        List<String> warnings = new ArrayList<>(HeroRepository.validate(pool));
        warnings.addAll(gear.validate(pool.keySet(), home.resolve("web/icons")));
        warnings.addAll(pro.validate(pool.keySet(), home.resolve("web/teams")));
        warnings.addAll(validateBracketConfigs(home, pro));
        try {
            warnings.addAll(NationalRepository.current(nationalRoot()).validate(pool.keySet()));
        } catch (IOException e) {
            warnings.add("national event data: " + e.getMessage());
        }
        mapEffects.unknownHeroes(pool.keySet()).forEach(b -> warnings.add("hero-traits.csv names an unknown hero " + b));
        news = new NewsRepository(home.resolve("data/news"));
        warnings.addAll(news.validate(pool.keySet(), home.resolve("web/news")));
        icons.forEach((hero, file) -> {
            if (!Files.isRegularFile(home.resolve("web/icons").resolve(file))) warnings.add("hero icon '" + file + "' for " + hero + " is missing");
        });
        warnings.forEach(w -> System.out.println("warning: " + w));

        String bind = bindAddress();
        github = GitHubStore.fromEnvironment();
        localAdmin = !Auth.configured() && bind.equals("localhost");
        HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 0);
        server.createContext("/", WebServer::handle);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("Jongrai draft board running at http://localhost:" + port + (bind.equals("localhost") ? "" : " (listening on " + bind + ")") + "  (Ctrl+C to stop)");
        System.out.println("AI coach " + (AiCoach.configured() ? "ON - model " + AiCoach.model() + " via " + AiCoach.baseUrl()
                : "OFF - no key found (" + AiCoach.keySource() + ")"));
        if (!AiCoach.configured()) {
            System.out.println("  To turn it on, copy ai-config.example.txt to ai-config.txt, add your key, and restart.");
        }
        System.out.println("Sign-in " + Auth.summary());
        System.out.println("Admin page " + (Auth.configured() ? "for the emails in JONGRAI_ADMIN_EMAILS" : localAdmin ? "open on this computer (no sign-in set up)" : "OFF - set up sign-in first")
                + ", saving to " + (github.configured() ? "GitHub " + github.repo() + " (" + github.branch() + ")" : "the files on this computer"));
        if (github.configured() && System.getenv("PORT") != null) startGitHubSync();
        if (!Auth.configured()) {
            System.out.println("  To turn it on, see docs/deploy.md (on your PC: auth-config.example.txt -> auth-config.txt).");
        }
    }

    private static int parsePort(String[] args) {
        try {
            String env = System.getenv("PORT");
            int p = args.length > 0 ? Integer.parseInt(args[0]) : env != null && !env.isBlank() ? Integer.parseInt(env.trim()) : 8080;
            if (p >= 1 && p <= 65535) return p;
        } catch (NumberFormatException e) {
            // falls through to the usage message
        }
        System.err.println("Usage: java -cp out jongrai.WebServer [port 1-65535]  (or set PORT)");
        System.exit(2);
        return 0;
    }

    /** JONGRAI_BIND if set; else every address when a host gave us PORT (Render, Docker); else this computer only. */
    private static String bindAddress() {
        String bind = System.getenv("JONGRAI_BIND");
        if (bind != null && !bind.isBlank()) return bind.trim();
        String env = System.getenv("PORT");
        return env != null && !env.isBlank() ? "0.0.0.0" : "localhost";
    }

    /** -Djongrai.home, else the working directory if it holds data/ and web/, else the folder above out/. */
    private static Path resolveHome() {
        String prop = System.getProperty("jongrai.home");
        List<Path> candidates = new ArrayList<>();
        if (prop != null && !prop.isBlank()) candidates.add(Path.of(prop));
        else {
            candidates.add(Path.of(""));
            try {
                Path code = Path.of(WebServer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                if (code.getParent() != null) candidates.add(code.getParent());
            } catch (Exception e) {
                // not running from a folder or jar we can locate; the working directory is all we have
            }
        }
        return candidates.stream().map(p -> p.toAbsolutePath().normalize())
                .filter(p -> Files.isDirectory(p.resolve("data")) && Files.isDirectory(p.resolve("web")))
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        "Cannot find the project folder (it holds data/ and web/). Run from it, or pass -Djongrai.home=<folder>."));
    }

    private static void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (IllegalArgumentException | IllegalStateException e) {
            sendJson(ex, 400, "{\"error\":" + Json.str(e.getMessage()) + "}");
        } catch (RuntimeException e) {
            e.printStackTrace();
            sendJson(ex, 500, "{\"error\":\"Internal error\"}");
        } finally {
            CURRENT.remove();
        }
    }

    /** This computer, plus the site's public address once JONGRAI_PUBLIC_URL is set. Anything else is refused. */
    private static boolean hostAllowed(String host) {
        if (host == null) return false;
        if (Set.of("localhost:" + port, "127.0.0.1:" + port, "[::1]:" + port).contains(host)) return true;
        String pub = Auth.publicAuthority();
        return !pub.isEmpty() && pub.equalsIgnoreCase(host);
    }

    /** The visitor's board for this request; only valid on the DRAFT_PATHS. */
    private static Draft draft() {
        Draft d = CURRENT.get();
        if (d == null) throw new IllegalStateException("No draft session for this request.");
        return d;
    }

    /** Finds the visitor's session from their cookie, or starts one and sets the cookie on this response. */
    private static Sessions.Session sessionFor(HttpExchange ex) {
        Sessions.Session s = existingSession(ex);
        if (s == null) s = sessions.create();
        ex.getResponseHeaders().add("Set-Cookie", sessions.setCookie(s, secureCookies())); // re-sent so an active visitor's cookie slides forward
        return s;
    }

    private static Sessions.Session existingSession(HttpExchange ex) {
        return sessions.find(Sessions.idFrom(ex.getRequestHeaders().getFirst("Cookie")));
    }

    private static void redirect(HttpExchange ex, String location) throws IOException {
        ex.getResponseHeaders().set("Location", location);
        ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        ex.sendResponseHeaders(302, -1);
        ex.getResponseBody().close();
    }

    private static String meJson(HttpExchange ex) {
        ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        if (!Auth.configured()) return "{\"configured\":false,\"loggedIn\":false}";
        Sessions.Session s = existingSession(ex);
        if (s == null || s.user == null) return "{\"configured\":true,\"loggedIn\":false}";
        ex.getResponseHeaders().add("Set-Cookie", sessions.setCookie(s, secureCookies())); // keeps a regular visitor signed in
        Auth.User u = s.user;
        return "{\"configured\":true,\"loggedIn\":true,\"name\":" + Json.str(u.name()) + ",\"email\":" + Json.str(u.email())
                + ",\"picture\":" + Json.str(u.picture()) + ",\"admin\":" + u.admin() + "}";
    }

    private static void login(HttpExchange ex, Map<String, String> q) throws IOException {
        if (!Auth.configured()) {
            send(ex, 404, "text/plain; charset=utf-8", "Sign-in is not set up on this server.");
            return;
        }
        redirect(ex, Auth.beginLogin(sessionFor(ex).id, q.get("next")));
    }

    private static void callback(HttpExchange ex, Map<String, String> q) throws IOException {
        if (!Auth.configured()) {
            send(ex, 404, "text/plain; charset=utf-8", "Sign-in is not set up on this server.");
            return;
        }
        if (q.containsKey("error")) { // the visitor said no at Google
            redirect(ex, "/");
            return;
        }
        Sessions.Session old = existingSession(ex);
        try {
            Auth.Result r = Auth.finishLogin(old == null ? null : old.id, q.get("code"), q.get("state"));
            Auth.Claims c = r.claims();
            // The admin list is read here, so changing it takes effect the next time someone signs in.
            Sessions.Session s = sessions.login(old, new Auth.User(c.sub(), c.email(), c.name(), c.picture(), Auth.isAdmin(c.email())));
            ex.getResponseHeaders().add("Set-Cookie", sessions.setCookie(s, secureCookies()));
            redirect(ex, r.next());
        } catch (Auth.AuthException e) {
            String m = e.getMessage().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
            send(ex, 400, "text/html; charset=utf-8", "<!doctype html><meta charset=utf-8><title>Sign-in failed</title>"
                    + "<link rel=stylesheet href=/kit.css><main style='max-width:520px;margin:15vh auto;padding:0 16px;text-align:center'>"
                    + "<h2>Sign-in did not finish</h2><p>" + m + "</p><p><a href='/'>Back to Jongrai</a></p></main>");
        }
    }

    private static void logout(HttpExchange ex) throws IOException {
        Sessions.Session s = existingSession(ex);
        if (s != null) sessions.remove(s);
        ex.getResponseHeaders().add("Set-Cookie", Sessions.clearCookie(secureCookies()));
        ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        sendJson(ex, 200, "{\"ok\":true}");
    }

    // ---- admin: match results ----------------------------------------------------------------------------------

    /** The admin's email ("this computer" in local mode), or null after a 401/403 has been sent. */
    private static String adminOrRefuse(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        if (localAdmin) return "this computer";
        if (!Auth.configured()) {
            sendJson(ex, 403, "{\"error\":\"The admin page needs Google sign-in to be set up on this server.\"}");
            return null;
        }
        Sessions.Session s = existingSession(ex);
        if (s == null || s.user == null) {
            sendJson(ex, 401, "{\"error\":\"Sign in with an admin Google account first.\",\"signIn\":true}");
            return null;
        }
        if (!s.user.admin()) {
            sendJson(ex, 403, "{\"error\":" + Json.str(s.user.email() + " is not an admin. Admins are the emails in JONGRAI_ADMIN_EMAILS.") + "}");
            return null;
        }
        return s.user.email();
    }

    /** Every competition season with matches, its teams, and its matches, for the admin page. */
    private static void adminMatches(HttpExchange ex) throws IOException {
        String who = adminOrRefuse(ex);
        if (who == null) return;
        ProLeagueRepository repo = pro;
        List<String> comps = new ArrayList<>();
        for (ProLeagueRepository.ProLeague l : repo.allCompetitions()) {
            List<ProLeagueRepository.ProMatch> ms = repo.matches(l.id(), l.season());
            if (ms.isEmpty()) continue;
            List<String> teams = repo.teamsInLeague(l.id(), l.season()).stream()
                    .map(t -> adminTeamJson(t.id(), t.name().isBlank() ? t.id() : t.name())).toList();
            comps.add(adminCompetitionJson(l.tier().name().toLowerCase(Locale.ROOT), l.id(), l.season(), l.name(), teams, ms,
                    draftCounts(repo.drafts(l.id(), l.season()))));
        }
        try {
            NationalRepository n = NationalRepository.current(nationalRoot());
            for (NationalRepository.NationalEvent e : n.events()) {
                List<ProLeagueRepository.ProMatch> ms = n.matches(e.id());
                if (ms.isEmpty()) continue;
                List<String> teams = n.teams(e.id()).stream().map(t -> adminTeamJson(t.id(), t.displayName())).toList();
                comps.add(adminCompetitionJson("national", e.id(), e.edition(), e.name(), teams, ms, draftCounts(n.drafts(e.id()))));
            }
        } catch (IOException e) {
            System.out.println("warning: admin list skipped national events: " + e.getMessage());
        }
        sendJson(ex, 200, "{\"user\":" + Json.str(who) + ",\"saveTo\":" + Json.str(github.configured() ? "github" : "local")
                + ",\"repo\":" + Json.str(github.configured() ? github.repo() + " (" + github.branch() + ")" : "")
                + ",\"statuses\":" + Json.list(MatchEditor.STATUSES)
                + ",\"competitions\":[" + String.join(",", comps) + "]}");
    }

    private static String adminTeamJson(String id, String name) {
        return "{\"id\":" + Json.str(id) + ",\"name\":" + Json.str(name) + "}";
    }

    /** How many game drafts each match has. */
    private static Map<String, Integer> draftCounts(List<ProLeagueRepository.ProDraft> drafts) {
        Map<String, Integer> n = new HashMap<>();
        for (ProLeagueRepository.ProDraft d : drafts) n.merge(d.matchId(), 1, Integer::sum);
        return n;
    }

    private static String adminCompetitionJson(String tier, String id, String season, String name, List<String> teams,
                                               List<ProLeagueRepository.ProMatch> ms, Map<String, Integer> drafts) {
        return "{\"tier\":" + Json.str(tier) + ",\"id\":" + Json.str(id) + ",\"season\":" + Json.str(season)
                + ",\"name\":" + Json.str(name) + ",\"teams\":[" + String.join(",", teams) + "],\"matches\":["
                + ms.stream().map(m -> adminMatchJson(m, drafts.getOrDefault(m.id(), 0))).collect(Collectors.joining(",")) + "]}";
    }

    private static String adminMatchJson(ProLeagueRepository.ProMatch m, int drafts) {
        return "{\"id\":" + Json.str(m.id()) + ",\"week\":" + m.week() + ",\"day\":" + m.day()
                + ",\"type\":" + Json.str(m.matchType()) + ",\"stage\":" + Json.str(m.stage()) + ",\"group\":" + Json.str(m.stageGroup())
                + ",\"team1\":" + Json.str(m.team1Id()) + ",\"team2\":" + Json.str(m.team2Id())
                + ",\"score1\":" + Math.max(0, m.team1Score()) + ",\"score2\":" + Math.max(0, m.team2Score())
                + ",\"status\":" + Json.str(m.status()) + ",\"time\":" + Json.str(m.scheduledTime())
                + ",\"bestOf\":" + m.bestOf() + ",\"mvp\":" + Json.str(m.mvp()) + ",\"drafts\":" + drafts + "}";
    }

    /** The team ids a match row may name: its season's club teams, or its national event's teams. */
    private static Set<String> adminTeamIds(MatchEditor.Found f) throws IOException {
        String league = f.cells().getOrDefault("league_id", ""), season = f.cells().getOrDefault("season", "");
        if (f.repoPath().startsWith("data/national-events/")) {
            return NationalRepository.current(nationalRoot()).teams(league).stream().map(NationalRepository.NationalTeam::id).collect(Collectors.toSet());
        }
        return pro.teamsInLeague(league, season).stream().map(ProLeagueRepository.ProTeam::id).collect(Collectors.toSet());
    }

    /**
     * Saves one match's status, score, teams, time or MVP. The change is written to the file here and checked by
     * reloading the data; only then is it committed to GitHub (when a token is set). If any step fails the file is
     * put back, so the site never runs on a half-saved change.
     */
    private static void adminSave(HttpExchange ex, Map<String, String> q) throws IOException {
        String who = adminOrRefuse(ex);
        if (who == null) return;
        String id = q.getOrDefault("id", "").trim();
        Map<String, String> requested = new LinkedHashMap<>();
        for (String col : MatchEditor.EDITABLE) if (q.containsKey(col)) requested.put(col, q.get(col));
        synchronized (DATA_LOCK) {
            MatchEditor.Found f = MatchEditor.find(home, id);
            if (f == null) {
                sendJson(ex, 404, "{\"error\":" + Json.str("No match with id '" + id + "'.") + "}");
                return;
            }
            String before = Files.readString(f.file());
            try {
                Set<String> teamIds = adminTeamIds(f);
                Map<String, String> changes;
                GitHubStore.RemoteFile remote = null;
                if (github.configured()) {
                    remote = github.read(f.repoPath(), null);
                    Map<String, String> current = remote == null ? null : MatchEditor.row(remote.text(), id);
                    if (current == null) throw new MatchEditor.Rejected("Match " + id + " is not in " + f.repoPath() + " on GitHub yet. Push your local changes first.");
                    changes = MatchEditor.clean(current, requested, teamIds);
                } else {
                    changes = MatchEditor.clean(f.cells(), requested, teamIds);
                }
                if (changes.isEmpty()) {
                    sendJson(ex, 200, "{\"ok\":true,\"changed\":[],\"match\":" + adminRowJson(f.cells()) + "}");
                    return;
                }
                String after = MatchEditor.apply(before, id, changes);
                Files.writeString(f.file(), after);
                String problem = adminReload(f);
                if (problem != null) throw new MatchEditor.Rejected("That change would break the data: " + problem);

                String commit = "";
                if (github.configured()) {
                    String message = "Admin: " + id + " " + adminSummary(MatchEditor.row(after, id));   // no email: the repo is public
                    for (int attempt = 1; ; attempt++) {
                        try {
                            commit = github.write(f.repoPath(), MatchEditor.apply(remote.text(), id, changes), remote.sha(), message);
                            break;
                        } catch (GitHubStore.Conflict c) {
                            if (attempt == 3) throw c;
                            remote = github.read(f.repoPath(), null);
                            if (remote == null || MatchEditor.row(remote.text(), id) == null) throw new MatchEditor.Rejected("Match " + id + " disappeared from GitHub while saving.");
                        }
                    }
                    syncedSha = commit;
                }
                System.out.println("admin: " + who + " saved " + id + " " + changes + (commit.isEmpty() ? "" : " -> commit " + commit));
                sendJson(ex, 200, "{\"ok\":true,\"changed\":" + Json.list(List.copyOf(changes.keySet())) + ",\"commit\":" + Json.str(commit)
                        + ",\"match\":" + adminRowJson(MatchEditor.row(after, id)) + "}");
            } catch (MatchEditor.Rejected r) {
                restore(f.file(), before);
                sendJson(ex, 400, "{\"error\":" + Json.str(r.getMessage()) + "}");
            } catch (IOException | RuntimeException e) {
                restore(f.file(), before);
                sendJson(ex, 502, "{\"error\":" + Json.str("Not saved: " + e.getMessage()) + "}");
            }
        }
    }

    // ---- admin: drafts ---------------------------------------------------------------------------------------

    /** One change to a data file's text; throws Rejected when the change cannot be made. */
    @FunctionalInterface
    private interface TextEdit {
        String apply(String text) throws MatchEditor.Rejected;
    }

    /**
     * Makes one change to a data file the same safe way as a match save: the change is checked against GitHub's
     * copy (when a token is set), written here, checked by reloading the data, and only then committed. Any
     * failure puts the file back. Returns the commit id, or "" without GitHub.
     */
    private static String adminCommit(Path file, String repoPath, String leagueId, TextEdit edit, String message)
            throws IOException, MatchEditor.Rejected {
        String before = Files.readString(file);
        GitHubStore.RemoteFile remote = null;
        String remoteAfter = null;
        if (github.configured()) {
            remote = github.read(repoPath, null);
            if (remote == null) throw new MatchEditor.Rejected(repoPath + " is not on GitHub yet. Push your local changes first.");
            remoteAfter = edit.apply(remote.text());
        }
        String after = edit.apply(before);
        try {
            Files.writeString(file, after);
            String problem = adminReload(repoPath, leagueId);
            if (problem != null) throw new MatchEditor.Rejected("That change would break the data: " + problem);
            String commit = "";
            if (remote != null) {
                for (int attempt = 1; ; attempt++) {
                    try {
                        commit = github.write(repoPath, remoteAfter, remote.sha(), message);
                        break;
                    } catch (GitHubStore.Conflict c) {
                        if (attempt == 3) throw c;
                        remote = github.read(repoPath, null);
                        if (remote == null) throw new MatchEditor.Rejected(repoPath + " disappeared from GitHub while saving.");
                        remoteAfter = edit.apply(remote.text());
                    }
                }
                syncedSha = commit;
            }
            return commit;
        } catch (MatchEditor.Rejected | IOException | RuntimeException e) {
            restore(file, before);
            throw e;
        }
    }

    /** The match a draft belongs to, with what its drafts are checked against. */
    private static DraftEditor.Match adminDraftMatch(MatchEditor.Found f) throws IOException {
        Map<String, String> c = f.cells();
        int bo;
        try { bo = Integer.parseInt(c.getOrDefault("best_of", "").trim()); } catch (NumberFormatException e) { bo = 0; }
        Map<String, String> heroes = new LinkedHashMap<>();
        for (Hero h : pool.values()) heroes.put(h.name().toLowerCase(Locale.ROOT), h.name());
        Set<String> maps = new java.util.LinkedHashSet<>();
        for (Csv.Row r : Csv.read(home.resolve("data/maps.csv"), 1)) maps.add(r.text(0));
        return new DraftEditor.Match(c.getOrDefault("match_id", ""), c.getOrDefault("league_id", ""), c.getOrDefault("season", ""),
                c.getOrDefault("team1_id", ""), c.getOrDefault("team2_id", ""), bo, heroes, maps);
    }

    /** A match's drafts, plus what the editor needs: the arena maps, the lanes and a default patch. */
    private static void adminDrafts(HttpExchange ex, Map<String, String> q) throws IOException {
        String who = adminOrRefuse(ex);
        if (who == null) return;
        String id = q.getOrDefault("match", "").trim();
        MatchEditor.Found f = MatchEditor.find(home, id);
        if (f == null) {
            sendJson(ex, 404, "{\"error\":" + Json.str("No match with id '" + id + "'.") + "}");
            return;
        }
        Path file = DraftEditor.draftsFile(f.file());
        String text = Files.isRegularFile(file) ? Files.readString(file) : "";
        DraftEditor.Match m = adminDraftMatch(f);
        // default patch: the newest patch already used in this competition season, else the site's current patch
        String patch = HeroRepository.PATCH;
        for (String line : text.split("\r?\n")) {
            List<String> cells = line.startsWith("#") || line.isBlank() ? List.of() : Csv.split(line);
            if (cells.size() > 13 && cells.get(2).trim().equals(m.leagueId()) && cells.get(3).trim().equals(m.season()) && !cells.get(13).isBlank()) {
                patch = cells.get(13).trim();
            }
        }
        sendJson(ex, 200, "{\"match\":{\"id\":" + Json.str(m.id()) + ",\"team1\":" + Json.str(m.team1()) + ",\"team2\":" + Json.str(m.team2())
                + ",\"bestOf\":" + m.bestOf() + "},\"file\":" + Json.str(MatchEditor.repoPath(home, file))
                + ",\"exists\":" + Files.isRegularFile(file) + ",\"patch\":" + Json.str(patch)
                + ",\"maps\":" + Json.list(List.copyOf(m.maps())) + ",\"lanes\":" + Json.list(DraftEditor.LANES)
                + ",\"drafts\":[" + DraftEditor.rows(text, id).stream().map(WebServer::adminRowJson).collect(Collectors.joining(",")) + "]}");
    }

    /** Adds a game draft, or replaces one (also when its game number changes: send the old id as "original"). */
    private static void adminDraftSave(HttpExchange ex, Map<String, String> q) throws IOException {
        String who = adminOrRefuse(ex);
        if (who == null) return;
        String matchId = q.getOrDefault("match", "").trim(), original = q.getOrDefault("original", "").trim();
        synchronized (DATA_LOCK) {
            MatchEditor.Found f = MatchEditor.find(home, matchId);
            if (f == null) {
                sendJson(ex, 404, "{\"error\":" + Json.str("No match with id '" + matchId + "'.") + "}");
                return;
            }
            Path file = DraftEditor.draftsFile(f.file());
            if (!Files.isRegularFile(file)) {
                sendJson(ex, 400, "{\"error\":" + Json.str("There is no " + MatchEditor.repoPath(home, file) + " for this competition yet.") + "}");
                return;
            }
            try {
                DraftEditor.Match m = adminDraftMatch(f);
                Map<String, String> req = new LinkedHashMap<>(q);
                String repoPath = MatchEditor.repoPath(home, file);
                Map<String, String> row = DraftEditor.clean(m, new LinkedHashMap<>(req), DraftEditor.header(Files.readString(file)), null);
                String newId = row.get("draft_id");
                TextEdit edit = text -> {
                    List<Map<String, String>> existing = DraftEditor.rows(text, matchId);
                    String keep = existing.stream().filter(r -> r.getOrDefault("draft_id", "").equals(original.isEmpty() ? newId : original))
                            .map(r -> r.getOrDefault("blue_side", "")).findFirst().orElse(null);
                    if (!newId.equals(original) && existing.stream().anyMatch(r -> r.getOrDefault("draft_id", "").equals(newId))) {
                        if (original.isEmpty()) throw new MatchEditor.Rejected("Game " + row.get("game_number") + " already has a draft. Edit that one instead.");
                        throw new MatchEditor.Rejected("Game " + row.get("game_number") + " already has a draft.");
                    }
                    if (!original.isEmpty() && existing.stream().noneMatch(r -> r.getOrDefault("draft_id", "").equals(original))) {
                        throw new MatchEditor.Rejected("Draft " + original + " is not in the file any more. Reload the page.");
                    }
                    String t = original.isEmpty() || original.equals(newId) ? text : DraftEditor.delete(text, original);
                    return DraftEditor.upsert(t, DraftEditor.clean(m, new LinkedHashMap<>(req), DraftEditor.header(text), keep));
                };
                String message = "Admin: draft " + newId + " (" + row.get("blue_team_id") + " vs " + row.get("red_team_id") + ", "
                        + (row.get("winner_team_id").isEmpty() ? "in progress" : row.get("winner_team_id") + " won") + ")";
                String commit = adminCommit(file, repoPath, m.leagueId(), edit, message);
                System.out.println("admin: " + who + " saved draft " + newId + (commit.isEmpty() ? "" : " -> commit " + commit));
                Map<String, String> stored = DraftEditor.rows(Files.readString(file), matchId).stream()
                        .filter(r -> r.getOrDefault("draft_id", "").equals(newId)).findFirst().orElse(row);
                sendJson(ex, 200, "{\"ok\":true,\"commit\":" + Json.str(commit) + ",\"draft\":" + adminRowJson(stored) + "}");
            } catch (MatchEditor.Rejected r) {
                sendJson(ex, 400, "{\"error\":" + Json.str(r.getMessage()) + "}");
            } catch (IOException | RuntimeException e) {
                sendJson(ex, 502, "{\"error\":" + Json.str("Not saved: " + e.getMessage()) + "}");
            }
        }
    }

    /** Removes one game draft. */
    private static void adminDraftDelete(HttpExchange ex, Map<String, String> q) throws IOException {
        String who = adminOrRefuse(ex);
        if (who == null) return;
        String matchId = q.getOrDefault("match", "").trim(), draftId = q.getOrDefault("id", "").trim();
        synchronized (DATA_LOCK) {
            MatchEditor.Found f = MatchEditor.find(home, matchId);
            if (f == null || !draftId.startsWith(matchId + "_g")) {
                sendJson(ex, 404, "{\"error\":" + Json.str("No draft '" + draftId + "' for match '" + matchId + "'.") + "}");
                return;
            }
            Path file = DraftEditor.draftsFile(f.file());
            try {
                String commit = adminCommit(file, MatchEditor.repoPath(home, file), f.cells().getOrDefault("league_id", ""),
                        text -> DraftEditor.delete(text, draftId), "Admin: remove draft " + draftId);
                System.out.println("admin: " + who + " removed draft " + draftId + (commit.isEmpty() ? "" : " -> commit " + commit));
                sendJson(ex, 200, "{\"ok\":true,\"commit\":" + Json.str(commit) + "}");
            } catch (MatchEditor.Rejected r) {
                sendJson(ex, 400, "{\"error\":" + Json.str(r.getMessage()) + "}");
            } catch (IOException | RuntimeException e) {
                sendJson(ex, 502, "{\"error\":" + Json.str("Not deleted: " + e.getMessage()) + "}");
            }
        }
    }

    private static void restore(Path file, String text) {
        try {
            if (!Files.readString(file).equals(text)) {
                Files.writeString(file, text);
                adminReload(null);
            }
        } catch (IOException e) {
            System.out.println("warning: could not restore " + file + ": " + e.getMessage());
        }
    }

    /** Reloads the club data (national data reloads itself when its files change); the problem, or null when it all loads. */
    private static String adminReload(MatchEditor.Found f) {
        return f == null ? adminReload(null, null) : adminReload(f.repoPath(), f.cells().getOrDefault("league_id", ""));
    }

    /** As above, for a change to any data file: repoPath and leagueId say which national event to check, if any. */
    private static String adminReload(String repoPath, String leagueId) {
        try {
            ProLeagueRepository fresh = ProLeagueRepository.load(home.resolve("data"));
            MapStats stats = new MapStats(fresh.currentDrafts(), mapEffects);
            pro = fresh;
            mapStats = stats;
            if (repoPath != null && repoPath.startsWith("data/national-events/")) {
                String err = NationalRepository.current(nationalRoot()).eventError(leagueId);
                if (err != null) return err;
            }
            return null;
        } catch (IOException | RuntimeException e) {
            return e.getMessage();
        }
    }

    private static String adminSummary(Map<String, String> r) {
        return r.getOrDefault("team1_id", "") + " " + r.getOrDefault("team1_score", "") + "-" + r.getOrDefault("team2_score", "")
                + " " + r.getOrDefault("team2_id", "") + ", " + r.getOrDefault("status", "");
    }

    private static String adminRowJson(Map<String, String> r) {
        return "{" + r.entrySet().stream().map(e -> Json.str(e.getKey()) + ":" + Json.str(e.getValue())).collect(Collectors.joining(",")) + "}";
    }

    /**
     * On a hosted server the disk resets to the last deployed build whenever it restarts, which may be older than
     * the admin edits committed since. So at startup, and every two minutes after, the match and draft files are brought
     * up to date from GitHub when the branch has moved. Only those files are synced; everything else still needs a deploy.
     */
    private static void startGitHubSync() {
        java.util.concurrent.ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "github-sync");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(WebServer::syncFromGitHub, 0, 120, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void syncFromGitHub() {
        try {
            String head = github.headSha();
            if (head.equals(syncedSha)) return;
            int changed = 0;
            synchronized (DATA_LOCK) {
                List<Path> files = new ArrayList<>();
                for (Path matches : MatchEditor.matchFiles(home)) {
                    files.add(matches);
                    if (Files.isRegularFile(DraftEditor.draftsFile(matches))) files.add(DraftEditor.draftsFile(matches));
                }
                for (Path file : files) {
                    GitHubStore.RemoteFile remote = github.read(MatchEditor.repoPath(home, file), head);
                    if (remote == null || remote.text().equals(Files.readString(file))) continue;
                    String before = Files.readString(file);
                    Files.writeString(file, remote.text());
                    String problem = adminReload(null);
                    if (problem != null) {
                        Files.writeString(file, before);
                        adminReload(null);
                        System.out.println("warning: GitHub sync kept the old " + file + " because the new one does not load: " + problem);
                    } else {
                        changed++;
                    }
                }
            }
            syncedSha = head;
            if (changed > 0) System.out.println("GitHub sync: " + changed + " match or draft file(s) updated to " + head);
        } catch (IOException | RuntimeException e) {
            System.out.println("warning: GitHub sync failed: " + e.getMessage());
        }
    }

    private static void route(HttpExchange ex) throws IOException {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (!hostAllowed(host)) {
            send(ex, 421, "text/plain", "Misdirected request");
            return;
        }
        String path = ex.getRequestURI().getPath();
        boolean mutating = MUTATING.contains(path);
        if (!ex.getRequestMethod().equals(mutating ? "POST" : "GET")) {
            ex.getResponseHeaders().set("Allow", mutating ? "POST" : "GET");
            send(ex, 405, "text/plain", mutating ? "POST only" : "GET only");
            return;
        }
        String site = ex.getRequestHeaders().getFirst("Sec-Fetch-Site");
        if (mutating && site != null && !site.equals("same-origin")) {
            send(ex, 403, "text/plain", "Cross-site request refused");
            return;
        }

        Map<String, String> q = query(ex.getRequestURI().getRawQuery());
        if (mutating) q.putAll(query(new String(ex.getRequestBody().readNBytes(65536), StandardCharsets.UTF_8)));

        if (path.startsWith("/flags/")) { serveFile(ex, "web/flags", path.substring(7), true); return; }
        if (path.startsWith("/bracket/")) { serveFile(ex, "web/bracket", path.substring(9), true); return; }
        if (path.startsWith("/icons/")) { serveFile(ex, "web/icons", path.substring(7), true); return; }
        if (path.startsWith("/art/")) { serveFile(ex, "web/art", path.substring(5), true); return; }
        if (path.startsWith("/teams/")) { serveFile(ex, "web/teams", path.substring(7), true); return; }
        if (path.startsWith("/leagues/")) { serveFile(ex, "web/league", path.substring(9), true); return; }
        if (path.startsWith("/css/")) { serveFile(ex, "web/css", path.substring(5), false); return; }
        if (path.startsWith("/js/")) { serveFile(ex, "web/js", path.substring(4), false); return; }
        if (path.startsWith("/lang/")) { serveFile(ex, "web/lang", path.substring(6), false); return; }
        if (path.startsWith("/video/")) { serveFile(ex, "web/video", path.substring(7), true); return; }
        if (path.startsWith("/news-media/")) { serveFile(ex, "web/news", path.substring(12), true); return; }
        if (path.startsWith("/bracket-data/national/")) { nationalBracketData(ex, path.substring(23)); return; }
        if (path.startsWith("/bracket-data/")) { serveFile(ex, "data", path.substring(14), false); return; }
        if (DRAFT_PATHS.contains(path)) CURRENT.set(sessionFor(ex).draft);
        switch (path) {
            case "/" -> servePage(ex, "home.html");
            case "/home", "/heroes", "/league", "/elo", "/league/elo", "/league/elo/nation", "/league/elo/leagues", "/league/international", "/league/nation", "/league/development", "/league/third-party", "/league/cambodia", "/international", "/nation", "/nation/elo", "/draft", "/about", "/admin", "/items", "/news", "/index.html" -> servePage(ex, PAGES.get(path));
            case "/app.js", "/kit.css", "/kit.js", "/pages.css" -> serveFile(ex, "web", path.substring(1), false);
            case "/api/meta" -> sendJson(ex, 200, "{\"patch\":" + Json.str(HeroRepository.PATCH) + ",\"updated\":" + Json.str(HeroRepository.DATA_DATE)
                    + ",\"heroes\":" + pool.size() + ",\"items\":" + gear.items().size() + "}");
            case "/api/heroes" -> sendJson(ex, 200, heroesJson());
            case "/api/items" -> sendJson(ex, 200, itemsJson());
            case "/api/builds" -> sendJson(ex, 200, buildsJson(q.getOrDefault("hero", "")));
            case "/api/leagues" -> sendJson(ex, 200, leaguesJson());
            case "/api/international-tournaments" -> sendJson(ex, 200, internationalTournamentsJson());
            case "/api/development-leagues" -> sendJson(ex, 200, competitionRegistryJson(pro.competitions(CompetitionTier.DEVELOPMENT)));
            case "/api/third-party-events" -> sendJson(ex, 200, competitionRegistryJson(pro.competitions(CompetitionTier.THIRD_PARTY)));
            case "/api/cambodia-events" -> sendJson(ex, 200, competitionRegistryJson(pro.competitions(CompetitionTier.CAMBODIA)));
            case "/api/elo" -> sendJson(ex, 200, eloRankingJson());
            case "/api/elo/history" -> sendJson(ex, 200, eloHistoryJson(q.getOrDefault("team", "")));
            case "/api/national-competitions" -> sendJson(ex, 200, nationalJson(WebServer::nationalCompetitionsJson));
            case "/api/national-events" -> sendJson(ex, 200, nationalJson(n -> nationalEventsJson(n)));
            case "/api/national-feed" -> sendJson(ex, 200, nationalJson(WebServer::nationalFeedJson));
            case "/api/league-reputation" -> sendJson(ex, 200, leagueReputationJson());
            case "/api/nation-elo" -> sendJson(ex, 200, nationEloRankingJson());
            case "/api/nation-elo/history" -> sendJson(ex, 200, nationEloHistoryJson(q.getOrDefault("country", "")));
            case "/api/teams" -> sendJson(ex, 200, teamsJson(q.getOrDefault("league", ""), q.getOrDefault("season", "")));
            case "/api/standings" -> sendJson(ex, 200, standingsJson(q.getOrDefault("league", ""), q.getOrDefault("season", ""), intValue(q.get("week"))));
            case "/api/matches" -> sendJson(ex, 200, matchesJson(q.getOrDefault("league", ""), q.getOrDefault("season", ""), q.getOrDefault("status", "")));
            case "/api/drafts" -> sendJson(ex, 200, draftsJson(q.getOrDefault("league", ""), q.getOrDefault("season", ""), q.getOrDefault("match", "")));
            case "/api/state" -> sendJson(ex, 200, locked(WebServer::stateJson));
            case "/api/pick", "/api/ban", "/api/lane", "/api/remove", "/api/reset" -> mutate(ex, path, q);
            case "/api/analysis" -> sendJson(ex, 200, locked(WebServer::analysisJson));
            case "/api/wisdom" -> sendJson(ex, 200, wisdomJson(q.getOrDefault("force", "0").equals("1"),
                    q.getOrDefault("refresh", "0").equals("1"), q.getOrDefault("map", ""), q.getOrDefault("lang", "en")));
            case "/api/auto-suggest" -> sendJson(ex, 200, locked(WebServer::autoSuggestJson));
            case "/api/suggest" -> { Draft.Side s = Draft.Side.parse(q.getOrDefault("side", "blue")); String m = q.getOrDefault("map", "");
                sendJson(ex, 200, locked(() -> suggestionsJson(engine.suggest(draft(), s, 5, mapStats, m)))); }
            case "/api/bans" -> { Draft.Side s = Draft.Side.parse(q.getOrDefault("side", "blue")); String m = q.getOrDefault("map", "");
                sendJson(ex, 200, locked(() -> suggestionsJson(engine.suggestBans(draft(), s, 5, mapStats, m)))); }
            case "/api/maps" -> sendJson(ex, 200, mapsJson());
            case "/api/news" -> { String slug = q.getOrDefault("slug", "");
                if (slug.isEmpty()) sendJson(ex, 200, newsListJson());
                else { NewsRepository.Article a = news.find(slug); sendJson(ex, a == null ? 404 : 200, a == null ? "{\"error\":\"no such article\"}" : articleJson(a, true)); } }
            case "/api/mapplan" -> { Draft.Side s = Draft.Side.parse(q.getOrDefault("side", "blue")); String m = q.getOrDefault("map", "");
                sendJson(ex, 200, locked(() -> mapPlanJson(draft(), s, m))); }
            case "/api/me" -> sendJson(ex, 200, meJson(ex));
            case "/api/admin/matches" -> adminMatches(ex);
            case "/api/admin/match" -> adminSave(ex, q);
            case "/api/admin/drafts" -> adminDrafts(ex, q);
            case "/api/admin/draft" -> adminDraftSave(ex, q);
            case "/api/admin/draft-delete" -> adminDraftDelete(ex, q);
            case "/auth/login" -> login(ex, q);
            case "/auth/callback" -> callback(ex, q);
            case "/auth/logout" -> logout(ex);
            default -> {
                // Per-hero pages such as /heroes/obsidia render client-side from the same file.
                if (path.startsWith("/heroes/") && heroBySlug.containsKey(path.substring(8))) servePage(ex, "hero-statistics.html");
                else if (path.startsWith("/items/") && itemBySlug.containsKey(path.substring(7))) servePage(ex, "items.html");
                else if (path.startsWith("/news/") && news.find(path.substring(6)) != null) servePage(ex, "news.html");
                else servePage(ex, 404, "404.html");
            }
        }
    }

    private static String locked(java.util.function.Supplier<String> body) {
        synchronized (draft()) { return body.get(); }
    }

    /** One draft change. A client that sends v=<version> is refused with 409 when its board is out of date. */
    private static void mutate(HttpExchange ex, String path, Map<String, String> q) throws IOException {
        String hero = q.getOrDefault("hero", "");
        String body;
        Draft draft = draft();
        synchronized (draft) {
            if (q.containsKey("v") && !q.get("v").equals(Long.toString(draft.version()))) {
                sendJson(ex, 409, "{\"error\":\"The board changed in another window.\",\"state\":" + stateJson() + "}");
                return;
            }
            if (path.equals("/api/reset")) draft.reset();
            else {
                Draft.Side side = Draft.Side.parse(q.getOrDefault("side", "blue"));
                switch (path) {
                    case "/api/pick" -> draft.pick(side, hero);
                    case "/api/ban" -> draft.ban(side, hero);
                    case "/api/lane" -> draft.setLane(side, hero, Lane.parse(q.getOrDefault("lane", "")));
                    default -> draft.remove(side, hero);
                }
            }
            body = stateJson();
        }
        sendJson(ex, 200, body);
    }

    /**
     * A hero's pick animation is web/video/<Hero name>.avif or .mp4, found when the server starts (spaces may also be
     * written as underscores, and case does not matter). Drop a new file in and restart: no code change needed.
     * An animated .avif wins over an .mp4 of the same hero: it plays as an image, so download managers such as IDM
     * don't put a "download this video" button on it, and it is much smaller.
     */
    private static void findVideos(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return;
        Map<String, String> byKey = new HashMap<>();
        try (var files = Files.list(dir)) {
            files.map(p -> p.getFileName().toString()).filter(n -> n.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|avif)")).sorted()
                    .forEach(n -> {
                        String key = videoKey(n.substring(0, n.lastIndexOf('.')));
                        if (n.toLowerCase(Locale.ROOT).endsWith(".avif") || !byKey.containsKey(key)) byKey.put(key, n);
                    });
        }
        for (Hero h : pool.values()) {
            String file = byKey.remove(videoKey(h.name()));
            if (file != null) videos.put(h.name(), file);
        }
        byKey.values().forEach(f -> System.out.println("warning: video web/video/" + f + " does not match any hero name"));
    }

    private static String videoKey(String name) {
        return name.toLowerCase(Locale.ROOT).replace('_', ' ').trim();
    }

    private static String heroesJson() {
        return pool.values().stream().map(h -> String.format(Locale.ROOT,
                "{\"name\":%s,\"slug\":%s,\"roles\":%s,\"lanes\":%s,\"tier\":%s,\"winRate\":%.2f,\"banRate\":%.2f,\"pickRate\":%.2f,\"metaBan\":%b,\"icon\":%s,\"video\":%s"
                        + ",\"durability\":%d,\"offense\":%d,\"control\":%d,\"tags\":%s,\"spike\":%s,\"tip\":%s"
                        + ",\"counters\":%s,\"synergies\":%s}",
                Json.str(h.name()), Json.str(h.slug()), Json.list(h.roles().stream().map(Enum::name).toList()),
                Json.list(h.lanes().stream().map(Enum::name).toList()), Json.str(h.tier()), h.winRate(), h.banRate(), h.pickRate(), h.metaBan(),
                Json.str(icons.getOrDefault(h.name(), "")), Json.str(videos.getOrDefault(h.name(), "")), h.durability(), h.offense(), h.control(),
                Json.list(h.tags().stream().sorted().toList()), Json.str(h.spike().name()), Json.str(h.tip()),
                Json.list(h.counters().stream().sorted().toList()), Json.list(h.synergies().stream().sorted().toList())))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** The whole item catalog, each item carrying the heroes that core-build it and that merely use it. */
    private static String itemsJson() {
        Map<String, List<String>> cores = gear.coreUsersByItem();
        Map<String, List<String>> users = gear.usersByItem();
        return gear.items().stream().map(it -> String.format(Locale.ROOT,
                "{\"name\":%s,\"slug\":%s,\"tier\":%d,\"cost\":%d,\"stats\":%s,\"statList\":%s,\"passives\":%s,"
                        + "\"availability\":%s,\"categories\":%s,\"icon\":%s,\"cores\":%s,\"users\":%s}",
                Json.str(it.name()), Json.str(it.slug()), it.tier(), it.cost(),
                Json.str(it.stats()), Json.list(statList(it.stats())), Json.str(it.passives()), Json.str(it.availability()),
                Json.list(it.categories()), Json.str(it.icon()),
                Json.list(cores.getOrDefault(it.key(), List.of())), Json.list(users.getOrDefault(it.key(), List.of()))))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** "Physical Attack +160, Movement Speed +5%" -> one entry per stat, for rendering as chips. */
    private static List<String> statList(String stats) {
        if (stats == null || stats.isBlank()) return List.of();
        return Arrays.stream(stats.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * The curated builds of one hero, each item carrying its own icon and price so the hero page
     * can render a full build without also loading the whole catalog. An unknown hero is an empty
     * list rather than an error, so a bad query string just shows nothing.
     */
    private static String buildsJson(String hero) {
        Hero h = hero == null ? null : pool.get(hero.trim().toLowerCase());
        if (h == null) return "[]";

        return gear.builds(h.name()).stream().map(b -> String.format(Locale.ROOT,
                "{\"order\":%d,\"name\":%s,\"lane\":%s,\"items\":%s,\"emblem\":%s,\"battleSpell\":%s,"
                        + "\"blessing\":%s,\"flex\":%s,\"totalCost\":%d}",
                b.order(), Json.str(b.name()), Json.str(b.lane()), buildItemsJson(b), Json.str(b.emblem()),
                Json.str(b.battleSpell()), Json.str(b.blessing()), Json.str(b.flex()), b.totalCost()))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String buildItemsJson(HeroBuild b) {
        return b.items().stream().map(name -> {
            Item it = gear.item(name);
            return String.format(Locale.ROOT, "{\"name\":%s,\"slug\":%s,\"icon\":%s,\"cost\":%d,\"core\":%b}",
                    Json.str(name), Json.str(it == null ? "" : it.slug()), Json.str(it == null ? "" : it.icon()),
                    it == null ? 0 : it.cost(), b.isCore(name));
        }).collect(Collectors.joining(",", "[", "]"));
    }

    private static EloRankingService.Result eloResult() { return new EloRankingService().calculate(pro, Instant.now()); }
    private static String eloRankingJson() {
        EloRankingService.Result result = eloResult();
        String teams = result.teams().stream().map(t -> String.format(Locale.ROOT,
                "{\"teamKey\":%s,\"teamId\":%s,\"leagueId\":%s,\"leagueName\":%s,\"region\":%s,\"country\":%s,\"name\":%s,\"shortName\":%s,\"logo\":%s,\"rating\":%.2f,\"mapWins\":%d,\"mapLosses\":%d,\"mapsPlayed\":%d,\"seriesPlayed\":%d,\"mapWinRate\":%.4f,\"lastMatch\":%s,\"status\":%s,\"qualified\":%b,\"rank\":%d,\"level\":%s}",
                Json.str(t.teamKey()),Json.str(t.teamId()),Json.str(t.leagueId()),Json.str(t.leagueName()),Json.str(t.region()),Json.str(t.country()),Json.str(t.name()),Json.str(t.shortName()),Json.str(t.logo()),t.rating(),t.mapWins(),t.mapLosses(),t.mapsPlayed(),t.seriesPlayed(),t.mapWinRate(),Json.str(t.lastMatch()),Json.str(t.status()),t.qualified(),t.rank(),Json.str(t.level()))).collect(Collectors.joining(",", "[", "]"));
        return "{\"generatedAt\":"+Json.str(result.generatedAt().toString())+",\"includedMatches\":"+result.includedMatches()+",\"skippedMatches\":"+result.skippedMatches()+",\"unratedMatches\":"+result.unratedMatches()+",\"teams\":"+teams+"}";
    }
    private static String eloHistoryJson(String teamKey) {
        if(teamKey==null||teamKey.isBlank()) return "[]";
        return eloResult().history().getOrDefault(teamKey,List.of()).stream().map(h -> String.format(Locale.ROOT,
                "{\"matchId\":%s,\"date\":%s,\"opponent\":%s,\"leagueName\":%s,\"season\":%s,\"leagueId\":%s,\"score\":%s,\"ratingBefore\":%.2f,\"ratingAfter\":%.2f,\"change\":%.2f,\"mapsWon\":%d,\"mapsLost\":%d,\"tier\":%s,\"kFactor\":%.1f}",
                Json.str(h.matchId()),Json.str(h.date().toString()),Json.str(h.opponent()),Json.str(h.leagueName()),Json.str(h.season()),Json.str(h.leagueId()),Json.str(h.score()),h.ratingBefore(),h.ratingAfter(),h.change(),h.mapsWon(),h.mapsLost(),Json.str(h.tier()),h.kFactor())).collect(Collectors.joining(",", "[", "]"));
    }

    private static String leagueReputationJson() {
        return new LeagueReputationService().calculate(pro).stream().map(l -> String.format(Locale.ROOT,
                "{\"rank\":%d,\"id\":%s,\"name\":%s,\"logo\":%s,\"score\":%.2f,\"wins\":%d,\"draws\":%d,\"losses\":%d,\"titles\":%d,\"years\":%s,\"clubs\":%s}",
                l.rank(), Json.str(l.id()), Json.str(l.name()), Json.str(l.logo()), l.score(), l.wins(), l.draws(), l.losses(), l.titles(),
                l.years().stream().map(y -> String.format(Locale.ROOT, "{\"year\":%d,\"points\":%.2f,\"teams\":%d,\"weight\":%.2f}",
                        y.year(), y.points(), y.teams(), y.weight())).collect(Collectors.joining(",", "[", "]")),
                l.clubs().stream().map(c -> String.format(Locale.ROOT, "{\"name\":%s,\"logo\":%s,\"points\":%.2f,\"events\":%s}",
                        Json.str(c.name()), Json.str(c.logo()), c.points(),
                        c.events().stream().map(e -> String.format(Locale.ROOT,
                                "{\"event\":%s,\"year\":%d,\"wins\":%d,\"draws\":%d,\"losses\":%d,\"finish\":%s,\"points\":%.2f}",
                                Json.str(e.event()), e.year(), e.wins(), e.draws(), e.losses(), Json.str(e.finish()), e.points()))
                                .collect(Collectors.joining(",", "[", "]"))))
                        .collect(Collectors.joining(",", "[", "]"))))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static NationEloRankingService.Result nationEloResult() throws IOException {
        return new NationEloRankingService(home).calculate(NationalRepository.current(nationalRoot()), Instant.now());
    }
    private static String nationEloRankingJson() {
        try {
            NationEloRankingService.Result result = nationEloResult();
            String countries = result.countries().stream().map(c -> String.format(Locale.ROOT,
                    "{\"countryCode\":%s,\"countryName\":%s,\"rating\":%.2f,\"mapWins\":%d,\"mapLosses\":%d,\"mapsPlayed\":%d,\"seriesPlayed\":%d,\"mapWinRate\":%.4f,\"lastMatch\":%s,\"status\":%s,\"qualified\":%b,\"rank\":%d}",
                    Json.str(c.countryCode()), Json.str(c.countryName()), c.rating(), c.mapWins(), c.mapLosses(),
                    c.mapsPlayed(), c.seriesPlayed(), c.mapWinRate(), Json.str(c.lastMatch()),
                    Json.str(c.status()), c.qualified(), c.rank())).collect(Collectors.joining(",", "[", "]"));
            return "{\"generatedAt\":"+Json.str(result.generatedAt().toString())+",\"includedMatches\":"+result.includedMatches()
                    +",\"skippedMatches\":"+result.skippedMatches()+",\"countries\":"+countries+"}";
        } catch (IOException e) {
            return "{\"error\":"+Json.str("Nation ELO data error: "+e.getMessage())+"}";
        }
    }
    private static String nationEloHistoryJson(String countryCode) {
        if (countryCode == null || countryCode.isBlank()) return "[]";
        try {
            return nationEloResult().history().getOrDefault(countryCode.trim().toUpperCase(Locale.ROOT), List.of()).stream()
                    .map(h -> String.format(Locale.ROOT,
                            "{\"matchId\":%s,\"date\":%s,\"opponent\":%s,\"eventName\":%s,\"eventId\":%s,\"score\":%s,\"ratingBefore\":%.2f,\"ratingAfter\":%.2f,\"change\":%.2f,\"mapsWon\":%d,\"mapsLost\":%d}",
                            Json.str(h.matchId()), Json.str(h.date().toString()), Json.str(h.opponent()),
                            Json.str(h.eventName()), Json.str(h.eventId()), Json.str(h.score()),
                            h.ratingBefore(), h.ratingAfter(), h.change(), h.mapsWon(), h.mapsLost()))
                    .collect(Collectors.joining(",", "[", "]"));
        } catch (IOException e) {
            return "{\"error\":"+Json.str("Nation ELO data error: "+e.getMessage())+"}";
        }
    }

    // ---- national events -------------------------------------------------------------------------------------
    // National events also answer on the club endpoints (/api/teams, /api/matches, /api/drafts, /api/standings and
    // /bracket-data/national/...), named the way the club pages name a competition and season: league = the event
    // group ("iesf"), season = the edition ("2025 (Men)"). The National Tournament page therefore runs on the same
    // page script as every club competition.

    /** The national event a club-style league and season name, or null (a club competition wins any clash). */
    private static NationalRepository.NationalEvent nationalEvent(String group, String edition) {
        if (pro.competition(group, edition) != null) return null;
        try {
            return NationalRepository.current(nationalRoot()).event(group, edition);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * A competition season's status for the Ongoing / Upcoming / Completed tags: its registry status in the site's
     * words, moved on to "active" as soon as one of its matches is live or played. Only the registry can mark a
     * season completed, so a season whose playoffs are not entered yet never looks finished too early.
     */
    private static String seasonStatus(String registry, List<ProLeagueRepository.ProMatch> matches) {
        String status = clubStatus(registry == null ? "" : registry.trim().toLowerCase(Locale.ROOT));
        if (status.equals("completed")) return status;
        boolean started = matches.stream().map(m -> m.status().toLowerCase(Locale.ROOT))
                .anyMatch(st -> !st.equals("scheduled") && !st.equals("postponed") && !st.equals("cancelled") && !st.isBlank());
        return started ? "active" : status;
    }

    /** Club status words for an event: scheduled -> upcoming, ongoing/live -> active, completed stays. */
    private static String clubStatus(String status) {
        return switch (status) {
            case "ongoing", "active", "live" -> "active";
            case "completed" -> "completed";
            default -> "upcoming";
        };
    }

    /** Every national event in the club competition-list shape, in events.csv order (newest edition first). */
    private static String nationalCompetitionsJson(NationalRepository data) {
        return data.events().stream().map(e -> String.format(Locale.ROOT,
                "{\"id\":%s,\"name\":%s,\"region\":%s,\"country\":%s,\"season\":%s,\"year\":0,\"status\":%s,\"logo\":%s,\"tier\":\"national\",\"rated\":false,\"kFactor\":0.0,\"eventId\":%s}",
                Json.str(e.group()), Json.str(e.name()), Json.str(""), Json.str(e.host()), Json.str(e.edition()),
                Json.str(seasonStatus(e.status(), data.matches(e.id()))), Json.str(e.logo()), Json.str(e.id())))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** A national team in the club team shape, plus its country code so pages show its flag. */
    private static String nationalClubTeamJson(NationalRepository.NationalTeam t, NationalRepository.NationalEvent e) {
        return String.format(Locale.ROOT,
                "{\"id\":%s,\"leagueId\":%s,\"season\":%s,\"name\":%s,\"shortName\":%s,\"logo\":\"\",\"founded\":0,\"city\":\"\",\"coach\":%s,\"status\":%s,\"group\":%s,\"countryCode\":%s}",
                Json.str(t.id()), Json.str(e.group()), Json.str(e.edition()), Json.str(t.displayName()),
                Json.str(!t.teamName().isBlank() && !t.teamName().equals(t.displayName()) ? t.teamName() : t.countryCode()),
                Json.str(t.coach()), Json.str(t.status()), Json.str(t.group()), Json.str(t.countryCode()));
    }

    /** /bracket-data/national/<group>/<edition>.json: the event's brackets.json, as club brackets are served. */
    private static void nationalBracketData(HttpExchange ex, String rest) throws IOException {
        String decoded = java.net.URLDecoder.decode(rest, java.nio.charset.StandardCharsets.UTF_8);
        int slash = decoded.indexOf('/');
        Path config = null;
        if (slash > 0 && decoded.endsWith(".json")) {
            NationalRepository.NationalEvent e = nationalEvent(decoded.substring(0, slash), decoded.substring(slash + 1, decoded.length() - 5));
            try {
                if (e != null) config = NationalRepository.current(nationalRoot()).bracketFile(e.id());
            } catch (IOException | RuntimeException ignored) {
                config = null;
            }
        }
        if (config == null) { sendJson(ex, 404, "{\"error\":\"No bracket for this event\"}"); return; }
        sendJson(ex, 200, Files.readString(config));
    }

    private static Path nationalRoot() {
        return home.resolve("data/national-events");
    }

    private interface NationalView { String json(NationalRepository data) throws IOException; }

    /** Runs a national endpoint on the current national data; a data error becomes {"error":...} for the page to show. */
    private static String nationalJson(NationalView view) {
        try {
            return view.json(NationalRepository.current(nationalRoot()));
        } catch (IOException | RuntimeException e) {
            return "{\"error\":" + Json.str("National event data error: " + e.getMessage()) + "}";
        }
    }

    private static String nationalEventJson(NationalRepository.NationalEvent e) {
        return String.format(Locale.ROOT,
                "{\"id\":%s,\"group\":%s,\"name\":%s,\"edition\":%s,\"host\":%s,\"startDate\":%s,\"endDate\":%s,\"status\":%s,\"logo\":%s,\"pointsRule\":%s}",
                Json.str(e.id()), Json.str(e.group()), Json.str(e.name()), Json.str(e.edition()), Json.str(e.host()),
                Json.str(e.startDate()), Json.str(e.endDate()), Json.str(e.status()), Json.str(e.logo()), Json.str(e.pointsRule()));
    }

    private static String nationalEventsJson(NationalRepository data) {
        return data.events().stream().map(WebServer::nationalEventJson).collect(Collectors.joining(",", "[", "]"));
    }

    private static String nationalTeamJson(NationalRepository.NationalTeam t) {
        return String.format(Locale.ROOT,
                "{\"id\":%s,\"eventId\":%s,\"countryCode\":%s,\"countryName\":%s,\"teamName\":%s,\"name\":%s,\"coach\":%s,\"status\":%s,\"group\":%s}",
                Json.str(t.id()), Json.str(t.eventId()), Json.str(t.countryCode()), Json.str(t.countryName()), Json.str(t.teamName()),
                Json.str(t.displayName()), Json.str(t.coach()), Json.str(t.status()), Json.str(t.group()));
    }

    /** Every national event, team and match at once, for the home page's live, upcoming and results feed. */
    private static String nationalFeedJson(NationalRepository data) {
        List<NationalRepository.NationalTeam> teams = new ArrayList<>();
        List<ProLeagueRepository.ProMatch> matches = new ArrayList<>();
        for (NationalRepository.NationalEvent e : data.events()) {
            teams.addAll(data.teams(e.id()));
            matches.addAll(data.matches(e.id()));
        }
        return "{\"events\":" + nationalEventsJson(data)
                + ",\"teams\":" + teams.stream().map(WebServer::nationalTeamJson).collect(Collectors.joining(",", "[", "]"))
                + ",\"matches\":" + matchesJson(matches) + "}";
    }

    private static String leaguesJson() {
        return competitionRegistryJson(pro.leagues());
    }

    private static String internationalTournamentsJson() {
        return competitionRegistryJson(pro.internationalTournaments());
    }

    private static String competitionRegistryJson(List<ProLeagueRepository.ProLeague> competitions) {
        return competitions.stream().map(l -> String.format(Locale.ROOT,
                "{\"id\":%s,\"name\":%s,\"region\":%s,\"country\":%s,\"season\":%s,\"year\":%d,\"status\":%s,\"logo\":%s,\"tier\":%s,\"rated\":%b,\"kFactor\":%.1f}",
                Json.str(l.id()), Json.str(l.name()), Json.str(l.region()), Json.str(l.country()),
                Json.str(l.season()), l.year(), Json.str(seasonStatus(l.status(), pro.matches(l.id(), l.season()))), Json.str(l.logo()),
                Json.str(l.tier().id()), l.tier().rated(), l.effectiveK()))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String teamsJson(String leagueId, String season) {
        if (leagueId == null || leagueId.isBlank() || season == null || season.isBlank()) return "[]";
        NationalRepository.NationalEvent national = nationalEvent(leagueId, season);
        if (national != null) {
            return nationalJson(n -> n.teams(national.id()).stream().map(t -> nationalClubTeamJson(t, national))
                    .collect(Collectors.joining(",", "[", "]")));
        }
        return pro.teamsInLeague(leagueId, season).stream().map(WebServer::teamJson).collect(Collectors.joining(",", "[", "]"));
    }

    private static String teamJson(ProLeagueRepository.ProTeam t) {
        return String.format(Locale.ROOT,
                "{\"id\":%s,\"leagueId\":%s,\"season\":%s,\"name\":%s,\"shortName\":%s,\"logo\":%s,\"founded\":%d,\"city\":%s,\"coach\":%s,\"status\":%s,\"group\":%s}",
                Json.str(t.id()), Json.str(t.leagueId()), Json.str(t.season()), Json.str(t.name()), Json.str(t.shortName()), Json.str(t.logo()),
                t.founded(), Json.str(t.city()), Json.str(t.coach()), Json.str(t.status()), Json.str(t.group()));
    }

    private static String standingsJson(String leagueId, String season, int throughWeek) {
        if (leagueId == null || leagueId.isBlank() || season == null || season.isBlank()) return "[]";
        // the main table first, then each extra stage (for example "Last Chance"); every row names its stage ("" = main)
        NationalRepository.NationalEvent national = nationalEvent(leagueId, season);
        if (national != null) return nationalJson(n -> standingsJson(nationalStandings(n, national.id(), throughWeek)));
        List<ProLeagueRepository.ProStanding> rows = new ArrayList<>(pro.standings(leagueId, season, "", throughWeek));
        for (String stage : pro.stages(leagueId, season)) rows.addAll(pro.standings(leagueId, season, stage, throughWeek));
        return standingsJson(rows);
    }

    /** A missing, malformed or negative week means the complete table. */
    private static int intValue(String value) {
        try {
            return Math.max(0, Integer.parseInt(value == null ? "" : value));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<ProLeagueRepository.ProStanding> nationalStandings(NationalRepository national, String eventId, int throughWeek) {
        List<ProLeagueRepository.ProStanding> rows = new ArrayList<>(national.standings(eventId, "", throughWeek));
        for (String stage : national.stages(eventId)) rows.addAll(national.standings(eventId, stage, throughWeek));
        return rows;
    }

    private static String standingsJson(List<ProLeagueRepository.ProStanding> rows) {
        return rows.stream().map(s -> String.format(Locale.ROOT,
                "{\"leagueId\":%s,\"teamId\":%s,\"season\":%s,\"position\":%d,\"played\":%d,\"won\":%d,\"lost\":%d,\"draw\":%d,\"gf\":%d,\"ga\":%d,\"gd\":%d,\"points\":%d,\"streak\":%s,\"form\":%s,\"lastUpdated\":%s,\"stage\":%s,\"group\":%s}",
                Json.str(s.leagueId()), Json.str(s.teamId()), Json.str(s.season()), s.position(), s.played(), s.won(), s.lost(),
                s.draw(), s.gf(), s.ga(), s.gd(), s.points(), Json.str(s.streak()), Json.str(s.form()), Json.str(s.lastUpdated()), Json.str(s.stage()), Json.str(s.group())))
                .collect(Collectors.joining(",", "[", "]"));
    }

    private static String matchesJson(String leagueId, String season, String status) {
        if (leagueId == null || leagueId.isBlank() || season == null || season.isBlank()) return "[]";
        NationalRepository.NationalEvent national = nationalEvent(leagueId, season);
        if (national != null) {
            return nationalJson(n -> matchesJson(n.matches(national.id()).stream()
                    .filter(m -> status == null || status.isBlank() || m.status().equals(status)).toList()));
        }
        return matchesJson(pro.matches(leagueId, season).stream()
                .filter(m -> status == null || status.isBlank() || m.status().equals(status)).toList());
    }

    private static String matchesJson(List<ProLeagueRepository.ProMatch> source) {
        // Ratings are only worked out when the list has something left to play.
        MatchPredictor predictor = source.stream().anyMatch(m -> m.status().equalsIgnoreCase("scheduled"))
                ? new MatchPredictor(pro, eloResult()) : null;
        return source.stream()
                .map(m -> String.format(Locale.ROOT,
                        "{\"id\":%s,\"leagueId\":%s,\"season\":%s,\"week\":%d,\"day\":%d,\"team1Id\":%s,\"team2Id\":%s,\"team1Score\":%d,\"team2Score\":%d,\"status\":%s,\"scheduledTime\":%s,\"completedTime\":%s,\"matchType\":%s,\"bestOf\":%d,\"mvp\":%s,\"stage\":%s,\"stageGroup\":%s%s}",
                        Json.str(m.id()), Json.str(m.leagueId()), Json.str(m.season()), m.week(), m.day(),
                        Json.str(m.team1Id()), Json.str(m.team2Id()), m.team1Score(), m.team2Score(),
                        Json.str(m.status()), Json.str(m.scheduledTime()), Json.str(m.completedTime()), Json.str(m.matchType()), m.bestOf(), Json.str(m.mvp()), Json.str(m.stage()), Json.str(m.stageGroup()),
                        predictionJson(predictor == null ? null : predictor.predict(m))))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** The extra ,"prediction":{...} property of an upcoming match, or nothing. */
    private static String predictionJson(MatchPredictor.Prediction p) {
        if (p == null) return "";
        return String.format(Locale.ROOT,
                ",\"prediction\":{\"team1\":%.4f,\"draw\":%.4f,\"team2\":%.4f,\"rating1\":%.1f,\"rating2\":%.1f,\"form1\":%s,\"form2\":%s,\"h2h\":[%d,%d,%d],\"limited\":%b%s}",
                p.team1(), p.draw(), p.team2(), p.rating1(), p.rating2(), Json.str(p.form1()), Json.str(p.form2()),
                p.h2hWins1(), p.h2hWins2(), p.h2hDraws(), p.limited(),
                p.league1() == null || p.league2() == null || p.league1().leagueId().equals(p.league2().leagueId()) ? ""
                        : String.format(Locale.ROOT, ",\"league\":[%.2f,%.2f]", p.league1().score(), p.league2().score()));
    }

    private static String draftsJson(String leagueId, String season, String matchId) {
        // "all" = every professional league game; "all-<tier>" = every game of that tier (all-international, all-development, ...)
        if ("all-national".equals(leagueId)) return nationalJson(n -> draftsJson(n.allDrafts()));
        NationalRepository.NationalEvent national = nationalEvent(leagueId, season);
        if (national != null) {
            return nationalJson(n -> draftsJson(n.drafts(national.id()).stream()
                    .filter(d -> matchId == null || matchId.isBlank() || d.matchId().equals(matchId)).toList()));
        }
        CompetitionTier allOf = null;
        if ("all".equals(leagueId)) allOf = CompetitionTier.PRO;
        else if (leagueId != null && leagueId.startsWith("all-")) {
            try { allOf = CompetitionTier.fromId(leagueId.substring(4)); } catch (IllegalArgumentException e) { return "[]"; }
        }
        if (allOf == null && (leagueId == null || leagueId.isBlank() || season == null || season.isBlank())) return "[]";
        List<ProLeagueRepository.ProDraft> source = allOf != null ? pro.allDrafts(allOf) : pro.drafts(leagueId, season);
        return draftsJson(source.stream()
                .filter(d -> matchId == null || matchId.isBlank() || d.matchId().equals(matchId)).toList());
    }

    private static String draftsJson(List<ProLeagueRepository.ProDraft> source) {
        return source.stream()
                .map(d -> String.format(Locale.ROOT,
                        "{\"id\":%s,\"matchId\":%s,\"leagueId\":%s,\"season\":%s,\"gameNumber\":%d,\"blueTeamId\":%s,\"redTeamId\":%s,\"blueBans\":%s,\"redBans\":%s,\"bluePicks\":%s,\"redPicks\":%s,\"blueSide\":%b,\"winnerTeamId\":%s,\"patch\":%s,\"map\":%s,\"duration\":%d,\"mvp\":%s,\"rating\":%s}",
                        Json.str(d.id()), Json.str(d.matchId()), Json.str(d.leagueId()), Json.str(d.season()), d.gameNumber(),
                        Json.str(d.blueTeamId()), Json.str(d.redTeamId()), Json.list(d.blueBans()), Json.list(d.redBans()),
                        Json.list(d.bluePicks()), Json.list(d.redPicks()), d.blueSide(), Json.str(d.winnerTeamId()), Json.str(d.patch()),
                        Json.str(d.map()), d.duration(), Json.str(d.mvp()), draftRatingJson(d)))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * The Draft Analysis engine's rating of a recorded game, with today's hero data (not the patch it was played on):
     * blue = Blue's overall edge (0-100), cats = [Blue's share, Blue's number, Red's number] for counters, meta power,
     * synergy, lockdown and coordination, in that order, lotus = the nine profile axes (Control ... Late) as Blue, Red
     * pairs. null until both sides have five picks.
     */
    static String draftRatingJson(ProLeagueRepository.ProDraft d) {
        return DraftAnalyzer.proBoard(pool, d.bluePicks(), d.redPicks()).map(board -> {
            DraftAnalyzer.Analysis a = new DraftAnalyzer().analyze(board);
            return "{\"blue\":" + a.blueEdge() + ",\"cats\":" + a.categories().stream()
                    .map(c -> String.format(Locale.ROOT, "[%.1f,%s,%s]", c.blueShare(), num(c.blue()), num(c.red())))
                    .collect(Collectors.joining(",", "[", "]"))
                    + ",\"lotus\":" + a.profile().stream()
                    .map(x -> num(Math.round(x.blue() * 10) / 10.0) + "," + num(Math.round(x.red() * 10) / 10.0))
                    .collect(Collectors.joining(",", "[", "]")) + "}";
        }).orElse("null");
    }

    /** Whole numbers without a decimal point, anything else to one decimal place. */
    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Caller holds the draft's lock. */
    private static String stateJson() {
        Draft draft = draft();
        return "{\"version\":" + draft.version() + ",\"blue\":" + teamJson(draft.team(Draft.Side.BLUE))
                + ",\"red\":" + teamJson(draft.team(Draft.Side.RED)) + "}";
    }

    private static String teamJson(Team t) {
        String picks = t.picks().stream()
                .map(h -> "{\"name\":" + Json.str(h.name()) + ",\"lane\":" + Json.str(t.laneOf(h).name()) + "}")
                .collect(Collectors.joining(",", "[", "]"));
        return "{\"picks\":" + picks
                + ",\"bans\":" + Json.list(t.bans().stream().map(Hero::name).toList()) + "}";
    }

    private static String newsListJson() {
        return news.all().stream().map(a -> articleJson(a, false)).collect(Collectors.joining(",", "[", "]"));
    }

    /** One article; the body only when asked for (the list page needs titles and covers, not whole stories). */
    private static String articleJson(NewsRepository.Article a, boolean withBody) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"slug\":").append(Json.str(a.slug())).append(",\"title\":").append(Json.str(a.title()))
                .append(",\"titleKm\":").append(Json.str(a.titleKm())).append(",\"type\":").append(Json.str(a.type()))
                .append(",\"date\":").append(Json.str(a.date().toString()))
                .append(",\"ends\":").append(Json.str(a.ends() == null ? "" : a.ends().toString()))
                .append(",\"heroes\":").append(Json.list(a.heroes())).append(",\"tags\":").append(Json.list(a.tags())).append(",\"image\":").append(Json.str(a.image()))
                .append(",\"credit\":").append(Json.str(a.credit()))
                .append(",\"summary\":").append(Json.str(a.summary())).append(",\"summaryKm\":").append(Json.str(a.summaryKm()))
                .append(",\"author\":").append(Json.str(a.author()));
        if (withBody) sb.append(",\"body\":").append(Json.str(a.body())).append(",\"bodyKm\":").append(Json.str(a.bodyKm()));
        return sb.append('}').toString();
    }

    /** Every arena map: icon, pro games, what its mechanic does, and how that moves hero value. */
    private static String mapsJson() {
        MapEffects fx = mapStats.effects();
        return mapStats.maps().stream().map(m -> String.format(Locale.ROOT,
                "{\"name\":%s,\"slug\":%s,\"icon\":%s,\"games\":%d,\"description\":%s,\"effects\":%s}",
                Json.str(m.name()), Json.str(Hero.slugOf(m.name())), Json.str(m.icon()), m.games(), Json.str(fx.description(m.name())),
                fx.effects(m.name()).stream().map(e -> String.format(Locale.ROOT, "{\"id\":%s,\"reason\":%s,\"weight\":%.1f}",
                        Json.str(e.id()), Json.str(e.reason()), e.weight())).collect(Collectors.joining(",", "[", "]"))))
                .collect(Collectors.joining(",", "[", "]"));
    }

    static final int PLAN_SIZE = 6;

    /**
     * Caller holds the draft's lock. Heroes the chosen map favours, for one side: what to pick (fits an open lane of
     * yours, ranked by map fit then win rate), what to ban (map-favoured heroes the enemy still needs, weighted toward
     * popular and strong ones) and what to avoid (heroes the map hurts, in lanes you still need).
     */
    static String mapPlanJson(Draft draft, Draft.Side side, String map) {
        if (map == null || map.isBlank() || mapStats.maps().stream().noneMatch(m -> m.name().equals(map))) return "{\"map\":\"\"}";
        Set<Lane> mineCovered = draft.team(side).coveredLanes(), theirsCovered = draft.opponent(side).coveredLanes();
        // plan score: the map mechanic counts double, the pro record once - the mechanic is what makes a map different
        record Fit(Hero hero, MapStats.Nudge nudge, double fx, double plan) {}
        List<Fit> fits = draft.availableHeroes().stream().map(h -> {
            MapStats.Nudge n = mapStats.nudge(map, h);
            double fx = mapStats.effects().hits(map, h).stream().mapToDouble(MapEffects.Effect::weight).sum();
            return new Fit(h, n, fx, n.score() + fx);
        }).toList();
        java.util.function.Predicate<Fit> forMe = f -> draft.team(side).picksFull() || f.hero().lanes().stream().anyMatch(l -> !mineCovered.contains(l));
        java.util.function.Predicate<Fit> forThem = f -> draft.opponent(side).picksFull() || f.hero().lanes().stream().anyMatch(l -> !theirsCovered.contains(l));
        List<Fit> pick = fits.stream().filter(f -> f.plan() > 0 && f.fx() >= 0 && forMe.test(f))
                .sorted(java.util.Comparator.comparingDouble((Fit f) -> -(f.plan() + (f.hero().winRate() - 50) * 0.1))).limit(PLAN_SIZE).toList();
        List<Fit> ban = fits.stream().filter(f -> f.plan() > 0 && f.fx() >= 0 && forThem.test(f))
                .sorted(java.util.Comparator.comparingDouble((Fit f) -> -(f.plan() + f.hero().banRate() * 0.05 + (f.hero().winRate() - 50) * 0.1)))
                .limit(PLAN_SIZE).toList();
        List<Fit> avoid = fits.stream().filter(f -> f.plan() < 0 && forMe.test(f))
                .sorted(java.util.Comparator.comparingDouble((Fit f) -> f.plan()).thenComparing(f -> -f.hero().pickRate())).limit(PLAN_SIZE).toList();
        java.util.function.Function<List<Fit>, String> list = l -> l.stream().map(f -> String.format(Locale.ROOT,
                "{\"hero\":%s,\"score\":\"%+.1f\",\"reasons\":%s}", Json.str(f.hero().name()), f.plan(),
                Json.list(f.plan() < 0 ? (f.nudge().against().isEmpty() ? f.nudge().reasons() : f.nudge().against()) : f.nudge().reasons()))).collect(Collectors.joining(",", "[", "]"));
        return "{\"map\":" + Json.str(map) + ",\"side\":" + Json.str(side.name().toLowerCase(Locale.ROOT))
                + ",\"pick\":" + list.apply(pick) + ",\"ban\":" + list.apply(ban) + ",\"avoid\":" + list.apply(avoid) + "}";
    }

    private static String suggestionsJson(List<SuggestionEngine.Suggestion> list) {
        return list.stream().map(s -> String.format(Locale.ROOT, "{\"hero\":%s,\"score\":\"%+.1f\",\"reasons\":%s}",
                Json.str(s.hero().name()), s.score(), Json.list(s.reasons())))
                .collect(Collectors.joining(",", "[", "]"));
    }

    /** Caller holds the draft's lock. The analysis, with team coordination folded in. */
    private static String analysisJson() {
        Draft draft = draft();
        DraftAnalyzer analyzer = new DraftAnalyzer();
        DraftAnalyzer.Analysis a = analyzer.analyze(draft);
        DraftAnalyzer.Coordination c = analyzer.coordination(draft);
        String cats = a.categories().stream().map(x -> String.format(Locale.ROOT,
                "{\"name\":%s,\"blueShare\":%.1f,\"detail\":%s}", Json.str(x.name()), x.blueShare(), Json.str(x.detail())))
                .collect(Collectors.joining(",", "[", "]"));
        String profile = a.profile().stream().map(x -> String.format(Locale.ROOT,
                "{\"name\":%s,\"blue\":%.1f,\"red\":%.1f}", Json.str(x.name()), x.blue(), x.red()))
                .collect(Collectors.joining(",", "[", "]"));
        return "{\"blueEdge\":" + a.blueEdge() + ",\"redEdge\":" + a.redEdge() + ",\"lead\":" + Json.str(a.lead())
                + ",\"headline\":" + Json.str(a.headline()) + ",\"categories\":" + cats
                + ",\"profile\":" + profile
                + ",\"coordination\":{\"blue\":" + sideJson(c.blue()) + ",\"red\":" + sideJson(c.red()) + "}}";
    }

    private static String sideJson(DraftAnalyzer.TeamSide t) {
        return String.format(Locale.ROOT,
                "{\"lanesCovered\":%d,\"hasTank\":%b,\"hasMarksmanOrMage\":%b,\"roleVariety\":%d,"
                + "\"synergyPairs\":%d,\"heavyControl\":%d,\"avgWinRate\":%.1f,\"spikeTiming\":%s,"
                + "\"missingLanes\":%s,\"missingRoles\":%s,\"score\":%.1f}",
                t.lanesCovered(), t.hasTank(), t.hasMarksmanOrMage(), t.roleVariety(),
                t.synergyPairs(), t.heavyControl(), t.avgWinRate(), Json.str(t.spikeTiming()),
                Json.list(t.missingLanes()), Json.list(t.missingRoles()), t.score());
    }

    /**
     * AI read on the draft. Held back until the draft is finished (unless force=1), so no tokens are
     * spent judging a half-built board. Cached per prompt, so re-rendering the page never re-bills the
     * API; refresh=1 drops the cached read and asks again. The upstream call runs outside the draft's lock.
     */
    private static String wisdomJson(boolean force, boolean refresh, String map, String lang) {
        String prompt;
        Draft draft = draft();
        synchronized (draft) {
            if (!AiCoach.configured()) {
                return "{\"configured\":false,\"error\":\"Coach off: no API key. Copy ai-config.example.txt to ai-config.txt, add your key, then restart the server.\"}";
            }
            if (!draft.isComplete() && !force) {
                return "{\"configured\":true,\"ready\":false,\"progress\":" + Json.str(draft.team(Draft.Side.BLUE).picks().size()
                        + " vs " + draft.team(Draft.Side.RED).picks().size() + " picks") + ",\"complete\":false}";
            }
            prompt = AiCoach.prompt(draft, new DraftAnalyzer().analyze(draft)) + AiCoach.mapNote(draft, mapStats, map)
                    + ("km".equals(lang) ? AiCoach.khmerNote(home.resolve("web/lang/km.json")) : "");
        }
        if (refresh) wisdomCache.remove(prompt);
        if (wisdomCache.size() > 32) wisdomCache.clear(); // ponytail: crude cap; an LRU only if drafts get replayed a lot
        CompletableFuture<String> read = wisdomCache.computeIfAbsent(prompt,
                p -> CompletableFuture.supplyAsync(() -> AiCoach.verdictJson(AiCoach.judge(p))));
        try {
            return read.get();
        } catch (ExecutionException | InterruptedException e) {
            wisdomCache.remove(prompt, read);
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String message = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
            return "{\"configured\":true,\"ready\":true,\"error\":" + Json.str(message) + "}";
        }
    }

    /** Caller holds the draft's lock. Up to 3 suggestions for whoever picks next, or none once the draft is done. */
    private static String autoSuggestJson() {
        Draft draft = draft();
        Optional<Draft.Side> next = draft.nextPick();
        if (next.isEmpty()) return "{\"active\":false,\"reason\":\"Draft complete\",\"suggestions\":[]}";
        Draft.Side side = next.get();
        return "{\"active\":true,\"turn\":\"" + side.name().toLowerCase(Locale.ROOT) + "\",\"suggestions\":"
                + suggestionsJson(engine.suggest(draft, side, 3)) + "}";
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> map = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return map;
        for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            map.put(URLDecoder.decode(kv[0], StandardCharsets.UTF_8),
                    kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "");
        }
        return map;
    }


    /** Validate every optional bracket archive at startup using the same source records the pages display. */
    static List<String> validateBracketConfigs(Path root, ProLeagueRepository leagues) {   // also run by SelfCheck
        List<String> warnings = new ArrayList<>();
        // national events: each event folder may hold a brackets.json, linked to that event's matches and teams
        try {
            NationalRepository national = NationalRepository.load(root.resolve("data/national-events"));
            for (NationalRepository.NationalEvent e : national.events()) {
                try {
                    BracketRepository bracket = national.loadBracket(e.id());
                    if (bracket != null) {
                        List<BracketRepository.SourceMatch> source = national.matches(e.id()).stream()
                                .map(m -> new BracketRepository.SourceMatch(m.id(), m.leagueId(), m.season(),
                                        m.team1Id(), m.team2Id(), m.team1Score(), m.team2Score(), m.status())).toList();
                        slotMismatches(bracket, source, "bracket config " + national.bracketFile(e.id()), warnings);
                    }
                } catch (IOException | RuntimeException ex) {
                    warnings.add("bracket config " + national.bracketFile(e.id()) + ": " + ex.getMessage());
                }
            }
        } catch (IOException e) {
            warnings.add("national event data: " + e.getMessage());
        }
        // club competitions of every tier keep optional brackets at data/<tier brackets dir>/<competition id>/<season>.json
        for (CompetitionTier tier : CompetitionTier.values()) {
            Path tierRoot = root.resolve("data").resolve(tier.bracketsDir());
            if (!Files.isDirectory(tierRoot)) continue;
            for (ProLeagueRepository.ProLeague competition : leagues.competitions(tier)) {
                Path config = tierRoot.resolve(competition.id()).resolve(competition.season() + ".json");
                if (!Files.isRegularFile(config)) continue;
                try {
                    List<BracketRepository.SourceMatch> source = leagues.matches(competition.id(), competition.season()).stream()
                            .map(m -> new BracketRepository.SourceMatch(m.id(), m.leagueId(), m.season(),
                                    m.team1Id(), m.team2Id(), m.team1Score(), m.team2Score(), m.status())).toList();
                    List<BracketRepository.Team> teams = leagues.teamsInLeague(competition.id(), competition.season()).stream()
                            .map(t -> new BracketRepository.Team(t.id(), t.group())).toList();
                    BracketRepository bracket = BracketRepository.load(config, competition.id(), competition.season(), source, teams);
                    slotMismatches(bracket, source, tier.id() + " bracket config " + config, warnings);
                } catch (IOException | RuntimeException e) {
                    warnings.add(tier.id() + " bracket config " + config + ": " + e.getMessage());
                }
            }
        }

        return warnings;
    }

    /**
     * A bracket slot must name a team that actually played that match: a fixed team, or the winner or loser
     * of an earlier match once it has a result. Catches a bracket left behind after a result was corrected
     * (or a result typed against the wrong match). Slots still waiting on a result, or on TBA, are skipped.
     */
    private static void slotMismatches(BracketRepository bracket, List<BracketRepository.SourceMatch> source,
                                       String label, List<String> warnings) {
        for (BracketRepository.ResolvedMatch rm : bracket.resolve(source, List.of())) {
            BracketRepository.SourceMatch played = rm.result();
            if (played == null || BracketRepository.TBA.equals(played.team1Id()) || BracketRepository.TBA.equals(played.team2Id())) continue;
            for (BracketRepository.Participant p : List.of(rm.team1(), rm.team2())) {
                if (!p.resolved() || p.bye() || p.teamId().isBlank() || BracketRepository.TBA.equals(p.teamId())) continue;
                if (!p.teamId().equals(played.team1Id()) && !p.teamId().equals(played.team2Id())) {
                    warnings.add(label + ": match " + played.id() + " is " + played.team1Id() + " vs " + played.team2Id()
                            + ", but its bracket slot gives " + p.teamId());
                }
            }
        }
    }

    private static void loadIcons(Path file) throws IOException {
        for (Csv.Row r : Csv.read(file, 2)) {
            if (!r.text(1).isEmpty()) icons.put(r.text(0), r.text(1));
        }
    }

    private static void servePage(HttpExchange ex, String file) throws IOException {
        servePage(ex, 200, file);
    }

    /** An HTML page with the build stamp in its footer. Revalidates every time, answering 304 when unchanged. */
    private static void servePage(HttpExchange ex, int code, String file) throws IOException {
        Path path = home.resolve("web").resolve(file);
        String html = Files.readString(path);
        String stamp = "<span>build " + BUILD + "</span>";
        html = html.contains("</footer>")
                ? html.replace("</footer>", stamp + "</footer>")
                : html.replace("</body>", "<span class='build'>" + BUILD + "</span></body>");
        // The stamp changes on every restart, so a restart must also invalidate the browser's copy.
        Instant modified = Files.getLastModifiedTime(path).toInstant();
        if (modified.isBefore(START)) modified = START;
        ex.getResponseHeaders().set("Cache-Control", "no-cache, must-revalidate");
        if (code == 200 && notModified(ex, modified)) return;
        send(ex, code, "text/html; charset=utf-8", html, modified);
    }

    /**
     * A file in {@code dir}, relative to the project folder. Media and icons cache for a day; CSS and JS revalidate.
     * Honours If-Modified-Since (304) and a single Range (206, or 416 when out of range).
     */
    private static void serveFile(HttpExchange ex, String dir, String name, boolean longCache) throws IOException {
        Path root = home.resolve(dir).normalize();
        Path file = root.resolve(name).normalize();
        // Apostrophes and spaces are allowed: several asset names carry one (Item_Athena's_Shield.png).
        if (!name.matches("[A-Za-z0-9._' /-]+") || name.contains("..") || !file.startsWith(root) || !Files.isRegularFile(file)) {
            send(ex, 404, "text/plain", "Not found");
            return;
        }
        long size = Files.size(file);
        Instant modified = Files.getLastModifiedTime(file).toInstant();
        ex.getResponseHeaders().set("Cache-Control", longCache ? "public, max-age=86400" : "no-cache, must-revalidate");
        ex.getResponseHeaders().set("Content-Type", contentType(name));
        ex.getResponseHeaders().set("Accept-Ranges", "bytes");
        if (notModified(ex, modified)) return;
        ex.getResponseHeaders().set("Last-Modified", HTTP_DATE.format(modified));

        long start = 0, end = size - 1;
        int code = 200;
        String range = ex.getRequestHeaders().getFirst("Range");
        if (range != null && range.startsWith("bytes=") && !range.contains(",")) {
            long[] r = parseRange(range.substring(6).trim(), size);
            if (r == null) {
                ex.getResponseHeaders().set("Content-Range", "bytes */" + size);
                ex.sendResponseHeaders(416, -1);
                ex.close();
                return;
            }
            start = r[0];
            end = r[1];
            code = 206;
            ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + size);
        }
        long length = end - start + 1;
        ex.sendResponseHeaders(code, length == 0 ? -1 : length);
        try (OutputStream out = ex.getResponseBody(); InputStream in = Files.newInputStream(file)) {
            in.skipNBytes(start);
            byte[] buf = new byte[65536];
            for (long left = length; left > 0; ) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) break;
                out.write(buf, 0, n);
                left -= n;
            }
        }
    }

    /** "a-b", "a-" or "-n" against a file of this size; {start, end} inclusive, or null when it cannot be served. */
    private static long[] parseRange(String spec, long size) {
        try {
            int dash = spec.indexOf('-');
            if (dash < 0) return null;
            String from = spec.substring(0, dash), to = spec.substring(dash + 1);
            long start, end;
            if (from.isEmpty()) {                       // suffix: the last n bytes
                long n = Long.parseLong(to);
                if (n <= 0) return null;
                start = Math.max(0, size - n);
                end = size - 1;
            } else {
                start = Long.parseLong(from);
                end = to.isEmpty() ? size - 1 : Math.min(Long.parseLong(to), size - 1);
            }
            return start < 0 || start >= size || end < start ? null : new long[]{start, end};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Answers 304 and returns true when the browser's copy is as new as {@code modified}. */
    private static boolean notModified(HttpExchange ex, Instant modified) throws IOException {
        String since = ex.getRequestHeaders().getFirst("If-Modified-Since");
        if (since == null) return false;
        try {
            if (modified.getEpochSecond() > HTTP_DATE.parse(since, Instant::from).getEpochSecond()) return false;
        } catch (DateTimeException e) {
            return false;
        }
        ex.getResponseHeaders().set("Last-Modified", HTTP_DATE.format(modified));
        ex.sendResponseHeaders(304, -1);
        ex.close();
        return true;
    }

    private static String contentType(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".avif")) return "image/avif";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".css")) return "text/css; charset=utf-8";
        if (n.endsWith(".html")) return "text/html; charset=utf-8";
        if (n.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (n.endsWith(".json")) return "application/json; charset=utf-8";
        if (n.endsWith(".csv")) return "text/csv; charset=utf-8";
        return "application/octet-stream";
    }

    private static void sendJson(HttpExchange ex, int code, String body) throws IOException {
        // a visitor's own board must never be kept by a shared cache
        if (CURRENT.get() != null) ex.getResponseHeaders().set("Cache-Control", "private, no-store");
        send(ex, code, "application/json; charset=utf-8", body);
    }

    private static void send(HttpExchange ex, int code, String type, String body) throws IOException {
        send(ex, code, type, body, null);
    }

    private static void send(HttpExchange ex, int code, String type, String body, Instant modified) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        if (modified != null) ex.getResponseHeaders().set("Last-Modified", HTTP_DATE.format(modified));
        ex.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}

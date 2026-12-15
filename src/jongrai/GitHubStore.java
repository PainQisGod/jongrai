package jongrai;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.stream.Collectors;

/**
 * Reads and commits single files in the site's GitHub repository, so admin edits made on a hosted server
 * (where the disk is wiped on every restart) end up in the repo and survive.
 *
 * Settings come from the environment: JONGRAI_GITHUB_TOKEN (a fine-grained token with Contents: read and write
 * on this one repository), JONGRAI_GITHUB_REPO (owner/name, default PainQisGod/jongrai) and
 * JONGRAI_GITHUB_BRANCH (default main). With no token every method reports "not configured" and nothing is sent.
 */
public final class GitHubStore {

    private static final String API = "https://api.github.com";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final String token;
    private final String repo;
    private final String branch;
    private final String api;

    public GitHubStore(String token, String repo, String branch, String api) {
        this.token = token == null ? "" : token.trim();
        this.repo = repo == null || repo.isBlank() ? "PainQisGod/jongrai" : repo.trim();
        this.branch = branch == null || branch.isBlank() ? "main" : branch.trim();
        this.api = api == null || api.isBlank() ? API : api.replaceAll("/+$", "");
    }

    /** The store described by the JONGRAI_GITHUB_* environment variables. */
    public static GitHubStore fromEnvironment() {
        return new GitHubStore(System.getenv("JONGRAI_GITHUB_TOKEN"), System.getenv("JONGRAI_GITHUB_REPO"),
                System.getenv("JONGRAI_GITHUB_BRANCH"), System.getenv("JONGRAI_GITHUB_API"));
    }

    public boolean configured() { return !token.isEmpty(); }

    public String repo() { return repo; }

    public String branch() { return branch; }

    /** A file's text and the blob id GitHub needs to replace it. */
    public record RemoteFile(String text, String sha) {}

    /** Somebody else changed the file between our read and our write; read it again and retry. */
    public static final class Conflict extends IOException {
        private static final long serialVersionUID = 1L;

        public Conflict(String message) { super(message); }
    }

    /** The commit id at the tip of the branch. */
    public String headSha() throws IOException {
        HttpResponse<String> r = send(request("/repos/" + repo + "/commits/" + enc(branch)).header("Accept", "application/vnd.github.sha").GET());
        if (r.statusCode() != 200) throw failure("read the latest commit", r);
        return r.body().trim();
    }

    /** A file on the branch (or at a commit, when ref is given), or null if it does not exist there. */
    public RemoteFile read(String path, String ref) throws IOException {
        HttpResponse<String> r = send(request("/repos/" + repo + "/contents/" + encPath(path) + "?ref=" + enc(ref == null ? branch : ref)).GET());
        if (r.statusCode() == 404) return null;
        if (r.statusCode() != 200) throw failure("read " + path, r);
        Object json = Json.parse(r.body());
        Object content = Json.at(json, "content"), sha = Json.at(json, "sha");
        if (!(content instanceof String c) || !(sha instanceof String s)) throw new IOException("GitHub sent no content for " + path + " (is it over 1 MB?)");
        return new RemoteFile(new String(Base64.getMimeDecoder().decode(c), StandardCharsets.UTF_8), s);
    }

    /** Commits new text for a file that GitHub knows as sha. Returns the new commit id. */
    public String write(String path, String text, String sha, String message) throws IOException {
        String body = "{\"message\":" + Json.str(message)
                + ",\"content\":" + Json.str(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8)))
                + ",\"sha\":" + Json.str(sha) + ",\"branch\":" + Json.str(branch) + "}";
        HttpResponse<String> r = send(request("/repos/" + repo + "/contents/" + encPath(path))
                .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)));
        if (r.statusCode() == 409 || (r.statusCode() == 422 && r.body().contains("sha"))) throw new Conflict(path + " changed on GitHub while saving");
        if (r.statusCode() != 200 && r.statusCode() != 201) throw failure("save " + path, r);
        Object commit = Json.at(Json.parse(r.body()), "commit", "sha");
        return commit instanceof String c ? c : "";
    }

    private HttpRequest.Builder request(String path) {
        if (!configured()) throw new IllegalStateException("GitHub is not set up (no JONGRAI_GITHUB_TOKEN)");
        return HttpRequest.newBuilder(URI.create(api + path)).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "jongrai-admin");
    }

    private static HttpResponse<String> send(HttpRequest.Builder b) throws IOException {
        try {
            return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while talking to GitHub");
        } catch (IOException e) {
            throw new IOException("could not reach GitHub (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")", e);
        }
    }

    private static IOException failure(String what, HttpResponse<String> r) {
        String hint = switch (r.statusCode()) {
            case 401 -> " (the token is wrong or has expired)";
            case 403 -> " (the token may lack Contents: read and write on this repository, or the rate limit was hit)";
            case 404 -> " (the repository or branch was not found, or the token cannot see it)";
            default -> "";
        };
        Object msg = null;
        try { msg = Json.at(Json.parse(r.body()), "message"); } catch (RuntimeException ignored) { /* not JSON */ }
        return new IOException("GitHub could not " + what + ": HTTP " + r.statusCode() + hint + (msg instanceof String m ? " - " + m : ""));
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String encPath(String path) {
        return Arrays.stream(path.split("/")).map(GitHubStore::enc).collect(Collectors.joining("/"));
    }
}

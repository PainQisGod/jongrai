# Hosting Jongrai

The live site runs on [Render](https://render.com)'s free plan. This guide covers the one-time setup: the web service, Google sign-in, the GitHub token for the admin page, and the build filter.

## How it works

- Render builds the site from the `Dockerfile` in this repo and redeploys on every push to `main`.
- Render sets `PORT`, so the server listens on every address instead of only `localhost`.
- The free plan sleeps after 15 minutes with no visitors. The next visit takes about a minute to wake it, and anything held in memory (sign-ins, draft boards) starts fresh.
- The free plan has 512 MB of memory, so the `Dockerfile` keeps Java's heap well under that. The site uses about 100 MB.
- Free instance hours (750 a month) are shared by every service in the Render workspace.

## 1. Create the web service

1. On Render: **New → Web Service**, connect GitHub and pick `PainQisGod/jongrai`.
2. **Language:** Docker. **Region:** Singapore. **Instance type:** Free.
3. Add the environment variable `JONGRAI_PUBLIC_URL` = `https://jongrai.onrender.com` (the address Render gives the service). The server refuses requests for any other hostname, so it must match exactly.
4. Deploy.

Environment variables live on the service's **Environment** page. Change them there, then save and redeploy, because the server only reads them at startup.

## 2. Google sign-in

Needed for the admin page on Render. Visitors can sign in too, but it only shows their name in the top bar.

1. In [Google Cloud Console](https://console.cloud.google.com), open **Google Auth Platform**.
2. **Branding:** an app name and support email. Leave the logo empty, because a logo requires Google's verification.
3. **Audience:** External. The app can stay in **Testing**: Jongrai only asks for name, email and profile picture, and apps that ask for only those can be used by any Google account.
4. **Clients → Create client:** type **Web application**, with the authorised redirect URI `https://jongrai.onrender.com/auth/callback` (add `http://localhost:8080/auth/callback` too if you want sign-in on your PC).
5. Copy the client ID and secret into Render's environment:

| Variable | Value |
|---|---|
| `JONGRAI_GOOGLE_CLIENT_ID` | the client ID |
| `JONGRAI_GOOGLE_CLIENT_SECRET` | the client secret |
| `JONGRAI_ADMIN_EMAILS` | admin emails, comma-separated |

Signing in never makes anyone an admin unless their email is in `JONGRAI_ADMIN_EMAILS`.

## 3. GitHub token for admin saves

Render's disk is wiped on every restart, so the admin page commits each save to GitHub.

1. On GitHub: **Settings → Developer settings → Personal access tokens → Fine-grained tokens → Generate new token** ([direct link](https://github.com/settings/personal-access-tokens/new)).
2. **Repository access:** only `PainQisGod/jongrai`. **Permissions → Contents:** Read and write.
3. Add it on Render as `JONGRAI_GITHUB_TOKEN`.

**Never set this token on your PC.** The hosted server re-reads the match and draft files from GitHub every two minutes, and on your PC that would overwrite edits you have not pushed yet.

When the token expires, admin saves fail with a token error. Make a new one and replace the value on Render.

## 4. Build filter

Each admin save is a commit, and by default every commit redeploys Render, which signs everyone out. Under **Settings → Build Filters → Ignored Paths**, add:

```
data/*-seasons/*/pro-matches.csv
data/*-seasons/*/pro-drafts.csv
data/national-events/**/matches.csv
data/national-events/**/drafts.csv
```

Leave **Included Paths** empty, or code pushes stop deploying.

## Custom domain

To use a domain such as `jongrai.com` you first have to buy it. Then in Render: **Settings → Custom Domains**, add it, copy the DNS records into your registrar, and change `JONGRAI_PUBLIC_URL` to the new address (the server accepts only that one). Add the new `/auth/callback` address to the Google client too.

## Sharing from your PC instead (Cloudflare Tunnel)

To show someone the version running on your PC, without deploying:

```powershell
winget install --id Cloudflare.cloudflared      # once
java -cp out jongrai.WebServer                  # terminal 1
cloudflared tunnel --url http://localhost:8080 --http-host-header localhost:8080   # terminal 2
```

It prints a `https://….trycloudflare.com` address that works while both windows stay open. Keep `--http-host-header localhost:8080`, or every visitor gets "Misdirected request". The address changes each time, and Google sign-in does not work on it.

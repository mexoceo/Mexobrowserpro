# Mexo Browser

A fast, lightweight, privacy-focused Android web browser. **Completely free. No ads. No ad SDKs. No trackers.**

Built with Kotlin, Android WebView, Material Design 3, Room (bookmarks/history) and DataStore (settings). No Firebase, no paid APIs.

## Features

**Browsing**
- Real WebView browsing: JavaScript, CSS, redirects, back/forward, reload/stop
- Desktop site mode (per tab), full-screen mode (plus full-screen video)
- File uploads to websites, downloads, external app links (tel:, mailto:, intent:, …)
- Per-site permission prompts for camera, microphone and location — nothing is granted silently
- SSL errors are never bypassed; a blocked error page is shown instead
- Offline/error page with retry
- Search suggestions (can be turned off), 6 search engines: Google, Bing, DuckDuckGo, Brave, Startpage, or a custom URL with `%s`

**Tabs**
- Unlimited tabs with preview cards and thumbnails, tab counter badge
- Private tabs (no history, no cache, never restored after restart)
- Session restore for normal tabs after the app restarts
- Swipe left/right on the bottom bar to switch tabs, pop-up (target=_blank) links open as new tabs

**Ad blocker**
- Built-in host-based blocker (~190 well-known ad/tracker domains, subdomain matching)
- "Update block lists" in Settings downloads a maintained domain list (yoyo.org) and merges it in
- Per-site whitelist (browser menu → "Block ads on this site"), blocked-request counter
- Honest limit: ads served from the same domain as the site itself (first-party ads, e.g. most YouTube ads) cannot be blocked by host filtering — no blocker of this type can. Some sites may also ask you to whitelist them.

**Privacy & security**
- Incognito/private tabs, Do Not Track header option
- Clear history / cookies / cache / all site data
- Optional biometric + device-credential app lock

**Bookmarks & history**
- Bookmarks with folders and favourites, edit/rename, JSON import/export
- History with search, per-entry delete, clear by range (last hour, today, 7 days, all)

**Downloads**
- System DownloadManager downloads into `Download/MexoBrowser`, with progress, open, share, cancel, delete
- Note: Android's public DownloadManager API does not expose pause/resume, so downloads can be cancelled and restarted, not paused. It does auto-pause when the network drops.

**More**
- Reader mode, find in page, translate page (Google Translate), share/copy URL, QR code for the current page
- Text size control, dark/light/system theme, address bar at top or bottom
- Home page with logo, search, customisable speed dial, recently visited, and optional trending news (free Google News RSS, can be disabled)
- Optional custom home-page background photo

## Build the APK with GitHub Actions (no PC needed)

1. Create a new GitHub repository (for example `mexo-browser`).
2. Upload **all files and folders of this project** to the repository root (extract this zip first — the repo root must contain `app/`, `build.gradle`, `settings.gradle`, `.github/`).
3. Open the **Actions** tab.
4. Select **Build Mexo Browser APK**.
5. Click **Run workflow** (builds also run automatically on every push to `main`).
6. Wait for the build to finish (green tick).
7. Open the successful workflow run.
8. Download the **Mexo-Browser-APK** artifact.
9. Extract the downloaded ZIP and install `app-debug.apk` on your Android phone (allow "Install from unknown sources" for your file manager if asked).

## Build locally (optional)

Requires JDK 17 and Android SDK 34:

```
gradle clean assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`

## Project structure

```
app/src/main/java/com/mexo/browser/
  core/     BrowserTab, WebView clients, AdBlocker, DownloadHelper
  data/     Room entities/DAOs/database, DataStore settings, search engines
  ui/       MainActivity, Bookmarks, History, Downloads, Settings, adapters
.github/workflows/build-apk.yml   GitHub Actions APK builder
```

## Notes

- Package: `com.mexo.browser` • minSdk 26 (Android 8.0+) • targetSdk 34
- The debug APK is signed with the included fixed debug keystore, so GitHub Actions builds install over each other without signature conflicts.
- Private-tab note: WebView shares one cookie store per app process on Android, so private tabs guarantee no history (the tab's own history and cache are cleared when it closes) and no session restore; cookies are shared app-wide — use "Clear browsing data" to remove them completely.

## What's new in v2.0

- **Real filter engine (Priority 1 fix):** the ad blocker is now an EasyList-compatible
  engine (`core/FilterEngine.kt`) supporting `||domain^` rules, substring and wildcard
  rules, `@@` exceptions, `$third-party`, `$domain=` and resource-type options.
  EasyList blocks ads, EasyPrivacy blocks trackers, each with its own switch.
  A compact list ships in the app; **Privacy Guard → Update filter lists** downloads
  the full EasyList + EasyPrivacy from easylist.to (with version / last-updated shown).
- **Privacy Guard dashboard:** real blocked-request statistics (total, trackers,
  per-site top list, reset), whitelist management, cookie controls, clear data.
  Only requests actually blocked are counted — nothing is faked.
- **Quetta-style UI:** pink/magenta accent (changeable: pink/purple/blue/green/orange),
  grouped rounded-card Settings, and an expandable bottom control panel
  (Favorites / History / Downloads / Playlist, Set as Default Browser, Privacy Guard,
  Settings, plus forward / add-bookmark / power / extensions / refresh actions).
- **Tabs:** pin tabs, duplicate tab, close duplicate tabs, close other tabs,
  tab search, and colour tab groups (pink/blue/green/orange) with group filters.
- **Extensions (Beta):** built-in modules — Night Mode for web pages and Offline
  Pages (save page as .mht, reopen from Playlist). Chrome/Firefox extensions cannot
  run in Android WebView; this is stated honestly in the Extensions screen.
- **Video Options:** media autoplay, full-screen orientation, picture-in-picture
  for full-screen video (Android 8+).
- **More:** custom homepage URL, startup behaviour (restore tabs / homepage),
  third-party cookie control, signed **release workflow**
  (`.github/workflows/release.yml`, manual, keystore only via GitHub Secrets),
  and JVM unit tests for the filter engine (`gradle testDebugUnitTest`, also run in CI).

### Ad-blocking limits (unchanged, honest)

- First-party ads (served from the site's own domain, e.g. most YouTube ads) are not
  blocked — no rule-based WebView blocker can remove them.
- Cosmetic element-hiding rules (`##...`) are parsed and counted but not applied;
  WebView has no native cosmetic filtering.
- Downloads use Android DownloadManager, which has no true pause/resume API.

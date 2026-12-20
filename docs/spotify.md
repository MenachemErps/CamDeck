# Spotify (approved artists only)

CamDeck offers an optional Spotify tab inside the music player. It shows approved artists, albums and tracks, with cover pictures, playback controls and a read-only progress bar. The separate Spotify Android app plays the audio; CamDeck sends commands through the Spotify Web API, not an embedded player. No Spotify SDK or client secret is used.

**Status:** Implemented in phases 1–8; release APK builds, unit-test tasks and lint have passed during development. Real Spotify account setup, enforcement, artwork, playback, UI layout and latency have not been verified on a tablet. Use the [tablet acceptance list](tablet-ui-acceptance.md#spotify-acceptance) before handing the tablet over.

## Setting it up

Set a Settings PIN first in **Settings → Always on → Pin & lock**. Spotify management requires that PIN even if other Settings pages are accessible without a PIN. Then open **Settings → Music → Spotify**. You need Spotify Premium and your own free Spotify developer app (one per household). Development Mode is limited to five manually authorized users per app according to the plan. CamDeck does not ship a shared Client ID. The Client ID is public, so it can be pasted and displayed safely; never paste a client secret.

The seven rows in the in-app guide, in order:

| Row | What to do |
|---|---|
| Spotify app on this tablet | Get Spotify or Open Spotify. Install it, sign in with the account you will use, and open it on the tablet. |
| Register CamDeck with Spotify (once, free) | Show me how opens the instructions below; send them to a phone or computer if easier. |
| Client ID | Copy the Client ID from the dashboard; paste it into CamDeck or type it. |
| Sign in to Spotify | Sign in to authorize CamDeck on this account. Sign out disconnects it. |
| Choose this tablet's Spotify | Find devices and select the tablet. If it is missing, open Spotify, play something once, pause, then try again. |
| Approve artists | Add an artist by artist link or by searching in Settings; repeat for each approved profile. |
| Play a test | Starts the first song of the first approved artist's first album, if available. |

Ticks come from the saved setup, and the next unfinished row is highlighted. Completing the first six rows in the guide turns Spotify on; returning to an already-complete setup that was deliberately switched off does not turn it back on. The Manage switch enables or disables the tab. To use it, open the music player and tap Spotify. Do not remove the last approved artist unless you want the enabled gate to block everything.

### Registering CamDeck with Spotify

1. On a phone or computer, open the Spotify developer dashboard and sign in with the Spotify account you will use here. It has to be a Premium account.
2. Press **Create app**.
3. Name: `CamDeck`. Description: `Home display`. (Any text is fine.)
4. Redirect URI: copy `camdeck-spotify://callback`, paste it, and press **Add**. It must match exactly.
5. Tick **Web API**, accept Spotify's terms, and press **Save**.
6. Open your new app, then **Settings** → **User Management**. Add your name and the email address of your Spotify account. (Spotify only lets people you add use the app.)
7. On the app's Settings page, copy the **Client ID** and paste it back here.

Spotify may change its wording. If something looks different, look for the closest match.

The guide offers **Copy address**, **Open Spotify dashboard**, and **Send these steps to my phone or computer**. The exact redirect address is `camdeck-spotify://callback`.

### If setup fails

| Problem | When it happens | Sentence |
|---|---|---|
| `CANCELLED` | the redirect has `error=access_denied` | "You cancelled the sign-in. Press Sign in to try again." |
| `BAD_CLIENT` | the token call answers 400/401 `invalid_client` | "Spotify doesn't recognise that Client ID. Copy it again from your app's Settings page." |
| `NOT_REGISTERED` | the first player/devices call after sign-in answers 403 | "Spotify says this account hasn't been added to your app. In the dashboard open your app → Settings → User Management and add this account's email, then press Sign in again." |
| `NO_PREMIUM` | a play call answers 403 | "Spotify Premium is needed." |
| `NO_DEVICE` | devices list empty, or play answers 404 | "Open the Spotify app on this tablet, play a song once, pause it, then try again." |
| `BUSY` | 429 | "Spotify is busy. Try again in a moment." |
| `NETWORK` | no answer | "Can't reach Spotify. Check the Wi-Fi." |
| `LOGIN_EXPIRED` | refresh says `invalid_grant` | "Spotify needs you to sign in again." |

If Spotify's page says 'Invalid redirect URI', the address in your Spotify app doesn't match. Copy it again from step 4 of the instructions. CamDeck may not receive a callback in that case. A malformed Client ID produces: "That doesn't look like a Client ID. It is 32 letters and numbers."

Before handing the tablet over, use a Spotify account dedicated to it, turn Spotify notifications off in Android Settings → Apps → Spotify → Notifications, and turn Autoplay off in Spotify → Settings → Playback.

## How the gate works

| Topic | Decision |
|---|---|
| Approved by | Spotify artist ID (22 characters), never by name. Names can collide or be copied. |
| A track or album counts as approved when | Every credited artist is approved (for a track, also every artist of its album). Missing IDs, podcasts, ads, local files, malformed answers or other unclear items are not approved. |
| Who can approve artists | Only Settings → Music → Spotify, behind the Settings PIN. No new PIN. No search in the player tab. |

The player browses only the approved artists and filtered albums and tracks. It starts music with an explicit list of approved track URIs, not an album context URI; the Web API request can include at most 100 tracks, so a long album uses the page containing the chosen track. CamDeck rechecks what is playing on the selected tablet even with the Spotify tab closed. Other devices are ignored. The normal poll delay is up to two seconds with faster checks around commands; network delays, errors and rate limits affect the time to stop an unapproved track. The Shabbos / Yom Tov music lock applies to Spotify as well. Starting Spotify from CamDeck pauses the local tablet/network player, and starting or resuming that local player asks Spotify to pause. This is best-effort between two separate players, not an atomic audio lock.

Cached library rows are filtered before saving and keyed to the exact approved artist set. Changing that set invalidates the old copies. The visible list can appear from cache and refresh in place. Only approved metadata is passed to player UI and artwork loading. Search results are shown only in the protected Settings area and aren't saved to the library.

### Messages and diagnostics

The gate uses these fixed messages and problem sentences rather than logging or showing unapproved titles, artists, IDs or pictures. Approved metadata is displayed in the player, and admin search results appear only in protected Settings.

- `"Spotify: signed in"`, `"Spotify: signed out"`, `"Spotify: login failed"`
- `"Spotify: stopped something that isn't approved"`
- `"Spotify: can't check what is playing right now"` (once per outage, not once per poll)
- `"Spotify: paused for Shabbos / Yom Tov"`
- Every problem sentence in the table above (they live in `SpotifySetup.helpFor`).
- In the player tab when Spotify isn't ready: `"Spotify isn't set up yet. Open Settings → Music → Spotify."`
- On screen: `"Open the Spotify app on this tablet once, then try again."` (404), `"Spotify Premium is needed."` (403), `"Spotify is busy, try again in a moment."` (429), `"Connect Spotify in Settings → Music."`, `"Choose this tablet's Spotify in Settings → Music."`, `"Nothing playing"`.
- A stopped unapproved track shows **only** `"Stopped: that isn't on the approved list."` Never the name.

The optional **Spotify music** area in Settings → Diagnostics → More logging logs fixed wording and numeric timings only. The access token is memory-only. The refresh token is locked with the Android Keystore in `spotify_auth`, excluded from Android backups and the passphrase key backup. If it cannot be unlocked, the saved locked value is held; a newly received token that cannot be locked is kept in memory only. Sign in again after reinstalling.

## What it can't do

- CamDeck can't lock the Spotify app. Anyone can open it on the tablet; CamDeck tries to pause anything unapproved within about 2 seconds while Spotify is enabled, connected and answering normally; sound can be heard until then. This is a target, not a guaranteed time. With the Manage switch off, CamDeck doesn't check or pause anything in Spotify.
- If the Spotify app on the tablet is reinstalled or its data cleared, it gets a new device id. CamDeck then finds the tablet again by its saved name when exactly one device has that name; otherwise the player asks you to choose the tablet's Spotify again in Settings → Music. Until then the gate can't tell that device is this tablet and pauses nothing.
- The Spotify app's own screen and Android's notification and lock screen can show what it plays. Turn Spotify's notifications off in Android.
- Titles can contain a name that isn't credited as an artist; CamDeck can only check credited artists.
- Spotify's app must be running on the tablet for CamDeck to find it. After a restart or after Android closes it, open Spotify once.
- If Spotify can't be reached, CamDeck can't pause anything.
- Development Mode: Premium account, up to 5 authorized users, and Spotify may change or remove API endpoints.
- While Spotify is limiting how often CamDeck may ask (the answer "429"), CamDeck can't see what is playing and can't pause until the wait is over (usually seconds).
- An artist can have more than one Spotify profile (for example a duplicate or a label profile). If a song is missing, approve the other profile too.
- With no approved artists and the gate enabled and connected, all music on the chosen tablet's Spotify is treated as unapproved.
- Spotify's display rules and the deliberate link-back exception are described below.

There is no mini-player or home tile Spotify integration, no Play all across albums, seeking, volume control, merging of Spotify tracks into the local music library, or multiple Spotify accounts on one tablet in this version. The integration is not an operating-system restriction on the Spotify app, and it does not guarantee exclusivity with the separate Zemer app.

### Spotify attribution

The player has Spotify attribution and uses the original artwork in rounded square slots without crop, tint or overlays. The cover and metadata appear with playback. The official Spotify icon is not in the repository yet: add the official image as `app/src/main/res/drawable-nodpi/spotify_icon.png`; until then CamDeck shows the word Spotify. Spotify's link-back rule is deliberately not followed in the player: an **Open Spotify** button would give anyone access to the full Spotify app and unapproved music. Only PIN-protected Settings contains the app-opening buttons. If CamDeck applies for wider Spotify access, this is the rule that must be revisited. See [the plan's display rules](SPOTIFY_PLAN.md#13-spotifys-display-rules-and-our-one-deliberate-exception).

## Files and tests

All Kotlin paths below are relative to `app/src/main/java/app/camdeck/`.

| File | Purpose |
|---|---|
| `spotify/SpotifyRules.kt` | Pure PKCE, IDs, response parsing, approval, timing and gate rules. |
| `spotify/SpotifyPrefs.kt` | Optional configuration and approved IDs in the Prefs cache. |
| `spotify/SpotifyAuth.kt` | PKCE sign-in, refresh, secure token storage and sign-out. |
| `spotify/SpotifyHttp.kt` | Single shared Spotify HTTP client, request limits, retry. |
| `spotify/SpotifyApi.kt` | Devices, playback and filtered browsing API calls. |
| `spotify/SpotifyCopies.kt` | Pure saved-copy format and approved-set signature. |
| `spotify/SpotifyLibrary.kt` | Bounded filtered caches, background refresh and prefetch. |
| `spotify/SpotifyRemote.kt` | Polling, default-deny gate and checked playback commands. |
| `spotify/SpotifyApp.kt` | Safe kiosk handoff for sign-in and external app opens. |
| `spotify/SpotifySetup.kt` | Setup checklist and fixed error wording. |
| `ui/SpotifySettings.kt` | PIN-protected settings, devices and artist approval. |
| `ui/SpotifySetupGuide.kt` | Seven-row guide and test play. |
| `ui/SpotifyBrowse.kt` | Approved player tab, artwork and playback controls. |
| `ui/MusicViews.kt`, `music/MusicPlayer.kt` | Tab registration and local-player handover. |
| `CamDeckApp.kt`, `MainActivity.kt`, manifest and backup rules | Startup, callback and exclusion of auth storage. |

Unit tests under `app/src/test/java/app/camdeck/spotify/`: `SpotifyRulesTest` (PKCE, parsing, gate, approved rows, polling and pending requests); `SpotifyConfigTest` (config round trip and approval edits); `SpotifyCopiesTest` (cache format, limits and signature); `SpotifySetupTest` (setup progress and fixed problem messages). They use synthetic data; no real-response fixture files are present. The tablet acceptance checklist is still open. Phase 10 needs timings from at least ten real song starts before tuning anything.

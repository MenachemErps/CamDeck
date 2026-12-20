# CamDeck: add Spotify (approved artists only). Agent work plan

Put this file in the repo as `docs/SPOTIFY_PLAN.md`. Give an agent **one phase at a time** (section 6). Do not give it the whole plan and say "do it all".

---

## 0. Rules for the agent (read before every phase)

1. Read `AGENTS.md` in full first. Its rules about branches, pull requests, web addresses and re-reading new files apply to everything below.
2. You cannot compile or run anything. CI is the first compiler. So before every push, **re-read every new or changed file top to bottom** and check: every import exists, every function you call exists with the signature you used (open the real file; do not trust memory), every number in a test is right.
3. When this plan says "copy the pattern from FILE", open FILE **in full** (not a truncated view), then copy its structure. If a read comes back cut off, read it again in pieces. Only say a file was checked if you saw its text.
4. One phase = one branch named `feature/spotify-N-short-name` = one pull request. **Push all commits to the branch first, open the pull request last.** A PR can be merged within minutes of opening.
5. A PR title is user-facing release-note text. Write it in plain words, e.g. `Spotify: approved-artist rules and tests`.
6. Never put a literal web address in a source file. Build hosts from pieces: `"https://" + listOf("api", "spotify", "com").joinToString(".")`. After pushing, read your pushed files back and confirm no host name was replaced by a placeholder. Never add anything to `scripts/restore-urls.py`.
7. **Never log, toast, show, or put into an exception message the name, id, title, album, or picture address of anything that is not approved.** Log only fixed generic sentences (examples in section 5). This is the most important rule in the project.
8. Do not add dependencies. OkHttp 4.12.0, org.json, coroutines, Compose and JUnit are already there. Do not add the Spotify Android SDK or any `.aar`.
9. Do not edit unrelated code. Do not "tidy" anything. Touch only the files this plan names for the phase.
10. **Stop and ask the human** (do not guess) if: a file or function this plan names does not exist; a signature differs from the plan; CI fails twice on the same error; a Spotify answer looks different from section 4; or you think the plan is wrong. Write what you saw, then stop.
11. **Sections 11 (speed and feel) and 12 (code quality) are requirements**, not suggestions. A phase is not finished until its code follows them. Re-read them before every phase.
12. **Every pull request description uses this template** (so the human can review in one minute):

```
## What changed
One plain sentence.
## Files
Each file added or changed, one line each.
## Checks
The output of the section 7 checks.
## Tests added
Names of the tests, or "none (UI only)".
## Not verified
Everything you could not run or check (you can't compile): list it honestly.
```


---

## 1. What we are building

A **Spotify** tab in the CamDeck music player. It shows only artists, albums and songs from an **approved-artist list**. Spotify's own app on the tablet makes the sound; CamDeck is a remote control, exactly like the existing Zemer integration (`docs/zemer.md`).

Requirements, in priority order:

- **R1. Nothing unapproved is ever shown**: no name, title, album, picture, in the player, in Settings screens a child could reach, in logs, or in notifications CamDeck makes.
- **R2. Nothing unapproved keeps playing**: if something unapproved plays on the tablet's Spotify, CamDeck pauses it within about 2 seconds.
- **R3. Default deny.** Anything unclear (missing artist id, a podcast, an ad, a local file, a parse error) counts as unapproved.
- **R4. Shabbos / Yom Tov**: the existing music lock covers Spotify too (`ShabbosGuard.blockedNow()`).
- **R5. Stable**: no crash on any network or JSON error. Everything in the background is wrapped like the Zemer code is.

## 2. Decisions already made. Do not change them.

| Topic | Decision | Why |
|---|---|---|
| How to control Spotify | **Spotify Web API only** (HTTPS calls, OkHttp). Playback happens in the Spotify app installed on the tablet. | CamDeck is a native Android app, so the Web Playback SDK (JavaScript) cannot be used. The Android App Remote SDK needs a binary `.aar` file that our upload tools can't handle well. |
| Login | OAuth **Authorization Code with PKCE**. No client secret anywhere. | Secrets must not live in an app. |
| Approved by | **Spotify artist id** (22 characters), never by name. | Names collide and can be copied. |
| A track or album counts as approved when | **every** credited artist is approved (for a track, also every artist of its album). | Same rule as Zemer. It keeps unapproved names off the screen. |
| Who can approve artists | Only **Settings → Music → Spotify**, which is already behind the Settings PIN. **No new PIN. No search in the player tab.** | Search results show unapproved names. They must exist only in the admin area. |
| What the player tab shows | Approved artists → their albums → tracks. Nothing else. | R1. |
| How a song is started | `PUT /me/player/play` with an explicit list of approved track URIs (`uris`), never a `context_uri`. | Spotify can't add guest or similar songs from a list we send. |
| Enforcement | A poll of `GET /me/player` every 2 seconds, pause when something unapproved plays **on the tablet's own device**. | Spotify has no way to forbid songs for us. |
| Other devices | Ignore them. The gate only acts on the one device the admin chose. | We must not pause someone's phone. |
| Storage | Settings and approved list: `Prefs.putCache("spotify_cfg", …)` (copy `ZemerPrefs`). Tokens: own preferences file `spotify_auth`, refresh token locked with `Secrets.fields` (copy the UniFi key handling in `protect/ProtectEvents.kt`). | Matches existing conventions. |
| Not in version 1 | Mini player / home tile integration, Play-all across albums, seeking, volume, the library merge with `MusicPlayer.Track`. | Keep it small. List them in the docs as "later". |

## 3. Setup happens inside the app, for every user

Nobody should need to read this file to use Spotify. **Settings → Music → Spotify** has a guided checklist ("Set up Spotify") that detects what is done, shows what is next, and explains each step in plain words (Phase 6C).

What Spotify forces on every user (the guide must say it up front, in one short paragraph, and can't hide it):

- The person needs **Spotify Premium**.
- Spotify only lets an app use its web API after its owner registers a free "developer app" on Spotify's developer website. In Development Mode one developer gets **one** app and **5** users, and each user must be added by hand. CamDeck is public and every install is independent, so **each household registers its own app, once** (about 5 minutes). The guide walks them through it. Do **not** ship the author's own Client ID for everyone: it would cap CamDeck at 5 people in total. (As far as I know, Spotify's wider-access approval is aimed at large businesses, so don't count on it.)
- The **Client ID** is not a secret (we use PKCE; there is no client secret). It is safe to paste and to show.

The checklist (these are the rows, in this order; row text is fixed here so every agent writes the same words):

| # | Row title | Done when (detected by the app) | Button | What the button does |
|---|---|---|---|---|
| 1 | Spotify app on this tablet | `packageManager.getLaunchIntentForPackage("com.spotify.music") != null` | **Get Spotify** (not installed) / **Open Spotify** (installed) | Opens the Play Store page for that package (`market:` link, with the browser link built from pieces as fallback) / opens the app. Both use the kiosk unpin logic from `ZemerApp.open`. |
| 2 | Register CamDeck with Spotify (once, free) | A valid Client ID is saved (row 3) | **Show me how** | Opens the instructions dialog below |
| 3 | Client ID | `SpotifySetup.isClientId(cfg.clientId)` | **Paste** | Puts the clipboard text into the field if it looks like a Client ID; otherwise shows "That doesn't look like a Client ID. It is 32 letters and numbers." There is also a normal text field. |
| 4 | Sign in to Spotify | `SpotifyAuth.hasLogin()` | **Sign in** / **Sign out** | `SpotifyAuth.begin` / `signOut` |
| 5 | Choose this tablet's Spotify | `cfg.hasDevice` | **Find devices** | Calls `SpotifyApi.devicesResult()`, lists device names as buttons |
| 6 | Approve artists | `cfg.approved.isNotEmpty()` | **Add an artist** | Scrolls to / opens the add-artist card (paste link or search) |
| 7 | Play a test | Never ticked; it is an action | **Play a test** | Plays the first track of the first approved artist's first album with `SpotifyRemote.playAlbum`; shows the returned text if any |

Rules for the checklist:

- A row's tick is **computed**, never stored. The only saved things are the ones in `SpotifyConfig` and the login.
- The first row that isn't done gets a highlighted "Next" label. Rows after it stay usable.
- When rows 1-6 are all done for the first time, the guide turns `cfg.enabled` on by itself and says "Spotify is on. Open the music player and tap the Spotify tab."
- A **Send these steps to my phone or computer** button on row 2 uses `Intent.ACTION_SEND` (`text/plain`) with the numbered steps and the redirect address, because the Spotify dashboard is much easier on a phone or computer than on a wall tablet.

**The instructions dialog (row 2).** Plain words, exactly these seven steps (agents: copy, don't reword), in an `AlertDialog` with a scrollable body. Under step 4 show the redirect address in a bordered box in large text with a **Copy address** button. Buttons at the bottom: **Open Spotify dashboard**, **Send these steps to my phone or computer**, **Close**.

1. On a phone or computer, open the Spotify developer dashboard and sign in with the Spotify account you will use here. It has to be a Premium account.
2. Press **Create app**.
3. Name: `CamDeck`. Description: `Home display`. (Any text is fine.)
4. Redirect URI: copy the address in the box below, paste it, and press **Add**. It must match exactly.
5. Tick **Web API**, accept Spotify's terms, and press **Save**.
6. Open your new app, then **Settings** → **User Management**. Add your name and the email address of your Spotify account. (Spotify only lets people you add use the app.)
7. On the app's Settings page, copy the **Client ID** and paste it back here.

Spotify may change its wording. If something looks different, look for the closest match. Put that sentence under the steps.

The dashboard address is `"https://" + listOf("developer", "spotify", "com").joinToString(".") + "/dashboard"` (build from pieces, never a literal).

**Plain-language problems.** Every failure maps to one fixed sentence from `SpotifySetup.helpFor` (Phase 6A) and is shown under the row it belongs to:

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

Note for the sign-in page: if Spotify's own page says **Invalid redirect URI**, CamDeck never gets control back, so add this under the Sign in row as a permanent hint: "If Spotify's page says 'Invalid redirect URI', the address in your Spotify app doesn't match. Copy it again from step 4 of the instructions."

The player tab (Phase 7) never shows setup. If Spotify isn't ready it shows only: "Spotify isn't set up yet. Open Settings → Music → Spotify." Setup stays in Settings, behind the Settings PIN, because it includes the approval screens.

Not supported in version 1: several Spotify accounts on one tablet.

---

## 4. Facts about Spotify's API (checked December 2026)

All calls go to `API = "https://" + listOf("api","spotify","com").joinToString(".") + "/v1"`. Add header `Authorization: Bearer <access token>`.

**Development Mode (our case) limits.** Premium required, one Client ID per developer, 5 authorized users. Several endpoints were removed in Feb/Mar 2026. These are **still available**: `GET /search` (limit max **10**, default 5), `GET /artists/{id}`, `GET /artists/{id}/albums`, `GET /albums/{id}/tracks`, `GET /tracks/{id}`, and all `/me/player…` endpoints. These are **gone, do not use**: `GET /tracks`, `GET /artists`, `GET /albums` (the "several" versions), `GET /artists/{id}/top-tracks`. Removed fields: track/album/artist `popularity`, artist `followers`, `available_markets`. Never read those.

| Purpose | Call | Notes |
|---|---|---|
| Login: open in browser | `ACCOUNTS/authorize?client_id=…&response_type=code&redirect_uri=…&code_challenge_method=S256&code_challenge=…&state=…&scope=…` | scopes (space separated): `user-read-playback-state user-modify-playback-state user-read-currently-playing` and nothing else |
| Login: trade code for tokens | `POST ACCOUNTS/api/token`, form body `grant_type=authorization_code&code=…&redirect_uri=…&client_id=…&code_verifier=…` | `Content-Type: application/x-www-form-urlencoded`. Answer JSON: `access_token`, `expires_in` (seconds), `refresh_token`. `ACCOUNTS = "https://" + listOf("accounts","spotify","com").joinToString(".")` |
| Refresh | `POST ACCOUNTS/api/token`, form `grant_type=refresh_token&refresh_token=…&client_id=…` | The answer may omit `refresh_token`: then keep the old one. Error `invalid_grant` = login is gone, ask the admin to connect again. |
| Devices | `GET /me/player/devices` | `{"devices":[{"id","name","is_active","type"}]}`. Only devices where Spotify is running show up. |
| State | `GET /me/player` | **204 with no body** when nothing is active. Otherwise JSON with `device{id,name}`, `is_playing`, `shuffle_state`, `repeat_state` (`off`/`context`/`track`), `progress_ms`, `currently_playing_type` (`track`/`episode`/`ad`/`unknown`), `item` (null for ads). `item` for a track: `type`, `id`, `uri`, `name`, `duration_ms`, `is_local`, `artists[{id,name,uri}]` (`id` can be JSON null for local files), `album{id,name,artists[…],images[{url,width,height}]}` |
| Play | `PUT /me/player/play?device_id=ID` body `{"uris":["spotify:track:…",…],"offset":{"position":N}}` | 204 on success. At most 100 uris. 404 = no active device. 403 = needs Premium or restriction. |
| Pause | `PUT /me/player/pause?device_id=ID` | 204. A 403 "already paused" is fine, ignore it. |
| Next / Previous | `POST /me/player/next?device_id=ID` / `…/previous?device_id=ID` | 204 |
| Shuffle | `PUT /me/player/shuffle?state=true\|false&device_id=ID` | 204 |
| Repeat | `PUT /me/player/repeat?state=off\|context\|track&device_id=ID` | 204 |
| One artist | `GET /artists/{id}` | `{id,name,images[{url,width,height}]}` |
| Artist search (admin only) | `GET /search?q=TEXT&type=artist&limit=10` | `{"artists":{"items":[{id,name,images}]}}` |
| Albums of an artist | `GET /artists/{id}/albums?include_groups=album,single&limit=50&offset=N` | `{items:[{id,name,album_type,artists[{id,name}],images[…],total_tracks}], next}`; `next` is JSON null on the last page |
| Tracks of an album | `GET /albums/{id}/tracks?limit=50&offset=N` | `{items:[{id,name,uri,type,track_number,disc_number,duration_ms,is_local,artists[{id,name}]}], next}` |

Error answers: **401** = access token expired (refresh once, retry once). **429** = too many calls; wait the number of seconds in the `Retry-After` header, then continue. **5xx / network error** = treat as "can't check now", never crash.

**Not verified, test on the tablet and report:** (a) whether Spotify's Android app wakes up and plays when `play` is sent while the app isn't running (expected: 404 NO_ACTIVE_DEVICE, which is why row 5 of the checklist in section 3 tells the user to open Spotify once); (b) whether `uris` playback ever continues into Spotify's "autoplay" songs after the last song (the gate handles it either way).

## 5. Fixed wording for messages and logs

Only these sentences may appear in `EventLog`, on screen, or in a toast. No ids, no names.

- `"Spotify: signed in"`, `"Spotify: signed out"`, `"Spotify: login failed"`
- `"Spotify: stopped something that isn't approved"`
- `"Spotify: can't check what is playing right now"` (once per outage, not once per poll)
- `"Spotify: paused for Shabbos / Yom Tov"`
- Every problem sentence in the table in section 3 (they live in `SpotifySetup.helpFor`).
- In the player tab when Spotify isn't ready: `"Spotify isn't set up yet. Open Settings → Music → Spotify."`
- On screen: `"Open the Spotify app on this tablet once, then try again."` (404), `"Spotify Premium is needed."` (403), `"Spotify is busy, try again in a moment."` (429), `"Connect Spotify in Settings → Music."`, `"Choose this tablet's Spotify in Settings → Music."`, `"Nothing playing"`.
- A stopped unapproved track shows **only** `"Stopped: that isn't on the approved list."` Never the name.

## 6. The phases

**Run them strictly one at a time, in this order, and merge each before starting the next.** (Parallel branches would fight over `MainActivity`, `MusicViews.kt` and the manifest.)

| Phase | Needs | Touches existing files |
|---|---|---|
| 0 Feasibility (human) | nothing | none |
| 1 Rules | nothing | none |
| 1b Real-data fixtures | 0, 1 | none |
| 2 Prefs | 1 | none |
| 3 Login | 1 | `AndroidManifest.xml`, backup xml, `MainActivity.kt` |
| 4 API + library | 1, 2, 3 | none |
| 5 Remote + gate | 1-4 | `CamDeckApp.kt` |
| 6A Setup logic | 3, 4 | small edits to the Phase 3 and 4 files |
| 6B Settings | 2, 4, 6A | `MusicViews.kt` (one line) |
| 6C Guide | 3, 6B | `SpotifySettings.kt` |
| 7 Player tab | 4, 5, 6B | `MusicViews.kt` |
| 8 Hand-over | 5, 7 | `MusicPlayer.kt` |
| 9 Docs | all | docs only |
| 10 Tune | real use | as needed |

### Phase 0: feasibility check (human, about 15 minutes, before any agent work)

The whole design depends on a few facts about Spotify and your tablet. Check them first so nothing is built on a wrong guess. You need Premium, a Spotify developer app (the seven steps in section 3), and any way of sending Spotify web API requests with your account's token (Spotify's API reference pages have a "Try it" console where you sign in with your account; if that is no longer offered, skip this phase and use the **Find devices** test in Phase 6B instead).

Write down the answer to each:

1. `GET /me/player/devices` while the Spotify app is open on the tablet: is the tablet listed? And after you swipe the app away and wait 10 minutes?
2. `PUT /me/player/play?device_id=<tablet id>` with body `{"uris":["spotify:track:<any track>"]}`: does it start? Time it from sending to sound with a stopwatch, three times.
3. The same `play` with the Spotify app swiped away: does it start, or do you get 404?
4. `GET /me/player` while a song plays and again while paused: **save both answers as text files**.
5. `GET /artists/<id>/albums?include_groups=album,single&limit=50` and `GET /albums/<id>/tracks?limit=50` for one artist you would approve, and `GET /search?q=<artist>&type=artist&limit=10`: **save each answer as a text file**.

If answers 1 and 3 show the tablet doesn't wake up reliably, tell me before continuing: that decides whether we use the App Remote fallback (section 10).

### Phase 1b: real-data fixtures

Needs the files from Phase 0. Spotify's real answers are the best test of `judge`, `parseAlbums` and `parseTracks`, because those were written from documentation. **Never put tokens in these files** (the answers above contain none; check anyway).

- Put the saved files in `app/src/test/resources/spotify/` named `player_playing.json`, `player_paused.json`, `artist_albums.json`, `album_tracks.json`, `artist_search.json`, `devices.json`.
- **Create** `app/src/test/java/app/camdeck/spotify/SpotifyContractTest.kt`. Read each file with `javaClass.getResourceAsStream("/spotify/NAME.json")`. The tests must not hard-code values from the files; they read the expected values out of the file with `org.json` themselves:
  - `playerPlayingIsAllowedWhenItsArtistsAreApproved`: collect every `item.artists[*].id` and every `item.album.artists[*].id` from the file, call `judge` with that set approved and the file's own `device.id`; expect `ALLOWED`, `playing.title == item.name`, and `playing.art` not blank.
  - `playerPlayingIsBlockedWhenOneArtistIsMissing`: remove one id from the set; expect `BLOCKED` and `mustPause == true`.
  - `playerPausedGivesMustPauseFalse` when blocked.
  - `albumsParseAndAreAllApproved`: approve every artist id found in the file; `parseAlbums` returns the same number of albums as the file's `items` minus duplicate names; approve nothing: it returns an empty list.
  - `tracksParseSortedByDiscAndNumber`; `searchParsesUpTo10Artists`; `devicesFileHasTheTabletOrTheTestSaysSo` (just checks the JSON shape).
- If a real file makes a Phase 1 function fail, **fix the function** (not the test), and add a smaller hand-written test for that case in `SpotifyRulesTest`.

Branch `feature/spotify-1b-fixtures`.

---


Every phase ends with the **checklist for that phase** and the **grep checks in section 7**.

### Phase 1: the rules (pure Kotlin) and their tests

Goal: all the decisions live in one file with no Android imports, fully tested. Later phases only call it.

**Create** `app/src/main/java/app/camdeck/spotify/SpotifyRules.kt`, package `app.camdeck.spotify`. No `android.*` imports. Allowed imports: `org.json.JSONArray`, `org.json.JSONObject`, `java.security.*`, `java.util.Base64`, `java.net.URLEncoder`.

Contents (write exactly these names and signatures; bodies follow the comments):

```kotlin
package app.camdeck.spotify

import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object SpotifyHosts {
    val ACCOUNTS: String = "https://" + listOf("accounts", "spotify", "com").joinToString(".")
    val API: String = "https://" + listOf("api", "spotify", "com").joinToString(".") + "/v1"
    /** Registered in the Spotify dashboard. Not a web address, but built from pieces anyway. */
    val REDIRECT: String = "camdeck-spotify" + "://" + "callback"
    val SCOPES: List<String> = listOf("user-read-playback-state", "user-modify-playback-state", "user-read-currently-playing")
}

data class ArtistRow(val id: String, val name: String, val thumb: String)
data class AlbumRow(val id: String, val name: String, val art: String)
data class TrackRow(val id: String, val name: String, val uri: String, val no: Int, val disc: Int, val durationMs: Long)

data class Playing(
    val trackId: String, val title: String, val artists: String, val album: String, val art: String,
    val isPlaying: Boolean, val progressMs: Long, val durationMs: Long, val shuffle: Boolean, val repeat: String,
)

enum class Verdict { IDLE, OTHER_DEVICE, ALLOWED, BLOCKED }

/** [mustPause] is true only when something not approved is actually playing right now. */
data class Decision(val verdict: Verdict, val playing: Playing? = null, val mustPause: Boolean = false)

data class Tokens(val access: String, val refresh: String?, val expiresInSec: Int)

object SpotifyRules {
    private val ID = Regex("^[0-9A-Za-z]{22}$")
    private val ARTIST_URI = Regex("^spotify:artist:([0-9A-Za-z]{22})$")
    private val ARTIST_LINK = Regex("artist/([0-9A-Za-z]{22})")

    fun isValidId(id: String?): Boolean = id != null && ID.matches(id)

    /** An artist id from pasted text: "spotify:artist:ID", any link containing "/artist/ID", or a bare 22-character id. Null otherwise. */
    fun artistIdFrom(text: String): String? { /* trim; try ARTIST_URI, then bare ID, then ARTIST_LINK; else null */ }

    /** Default deny: false for an empty list, a null, a blank, or a malformed id, or any id not in [approved]. */
    fun allowed(artistIds: List<String?>, approved: Set<String>): Boolean =
        artistIds.isNotEmpty() && artistIds.all { it != null && isValidId(it) && it in approved }

    fun authorizeUrl(clientId: String, challenge: String, state: String): String { /* ACCOUNTS + "/authorize?" + the six parameters + scope, each name and value passed through enc() below */ }

    /** URLEncoder.encode(v, "UTF-8") with "+" replaced by "%20". */
    fun enc(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    fun parseTokens(body: String): Tokens? { /* access_token required and not blank; refresh_token optional (JSON null or missing = null); expires_in default 3600; any exception = null */ }

    fun parseArtist(body: String): ArtistRow? { /* id must be valid, name not blank; thumb = pickImage(images, 160) */ }
    fun parseArtistSearch(body: String): List<ArtistRow> { /* body.artists.items, skipping invalid ones; never throws */ }

    /** Albums listed only when album.artists are ALL approved. Same album name (case-insensitive, trimmed) only once, first one wins. */
    fun parseAlbums(body: String, approved: Set<String>): List<AlbumRow> { /* never throws; bad item skipped */ }

    /** Tracks listed only when type == "track", not is_local, and artists are ALL approved. Sorted by disc, then track number. */
    fun parseTracks(body: String, approved: Set<String>): List<TrackRow> { /* never throws; bad item skipped */ }

    /** True when the page has another page after it: "next" is present and not JSON null. Throws nothing; false on a parse error. */
    fun hasNext(body: String): Boolean { /* uses isNull("next") */ }

    /** Image url: the smallest one at least [minWidth] wide, else the largest one, else "". */
    fun pickImage(images: org.json.JSONArray?, minWidth: Int): String { /* ... */ }

    fun judge(body: String, approved: Set<String>, deviceId: String, deviceName: String): Decision { /* see below */ }
}

object SpotifyPkce {
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    fun newVerifier(rnd: SecureRandom = SecureRandom()): String = buildString { repeat(64) { append(CHARS[rnd.nextInt(CHARS.length)]) } }
    fun challenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    fun newState(rnd: SecureRandom = SecureRandom()): String = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
}
```

**`judge` must behave exactly like this** (this is the heart of the project; implement step by step in this order):

1. `body` blank (the 204 answer) → `Decision(IDLE)`.
2. Parse with `JSONObject(body)`. If it throws → `Decision(BLOCKED, mustPause = true)`. (Pausing the tablet's device when nothing plays is harmless.)
3. Read `device` object; `devId`, `devName` (use `isNull` before `optString`, because on Android `optString` of a JSON null returns the text "null").
4. `mine = (deviceId.isNotBlank() && devId == deviceId) || (deviceName.isNotBlank() && devName == deviceName)`. Not mine → `Decision(OTHER_DEVICE)`.
5. `isPlaying = o.optBoolean("is_playing", false)`.
6. `item = o.optJSONObject("item")`. If null → if `isPlaying` then `Decision(BLOCKED, mustPause = true)` else `Decision(IDLE)`.
7. `blocked = Decision(BLOCKED, mustPause = isPlaying)`.
8. `item.optString("type") != "track"` → `blocked`. `item.optBoolean("is_local")` → `blocked`.
9. Collect `item.artists[*].id` (null when the field `isNull`). If `!allowed(ids, approved)` → `blocked`.
10. Collect `item.album.artists[*].id` the same way. If the album is missing or `!allowed(albumIds, approved)` → `blocked`.
11. Build `Playing` (title = `item.name`, artists = names joined with ", ", album = `album.name`, art = `pickImage(album.images, 300)`, progress = `progress_ms`, duration = `item.duration_ms`, shuffle = `shuffle_state`, repeat = `repeat_state` default "off"). Return `Decision(ALLOWED, playing)`.

**Create** `app/src/test/java/app/camdeck/spotify/SpotifyRulesTest.kt` (JUnit 4, `org.junit.Test`, `org.junit.Assert.*`). Required tests, each its own `@Test`:

- `pkceMatchesRfcVector`: verifier `dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk` gives challenge `E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM` (RFC 7636 appendix B).
- `verifierIs64CharsFromAllowedSet`, `stateIs32HexChars`.
- `artistIdFromUriLinkAndBare`: `spotify:artist:0TnOYISbd1XYRBk9myaseg`, `https` + `://open.spotify.com/artist/0TnOYISbd1XYRBk9myaseg?si=abc` (**build this string from pieces in the test too**, e.g. `"https" + "://" + "open." + "spotify." + "com" + "/artist/0TnOYISbd1XYRBk9myaseg?si=abc"`), a bare id, and `"nonsense"` returns null, and a track uri `spotify:track:0TnOYISbd1XYRBk9myaseg` returns null.
- `allowedNeedsEveryArtist` (all approved true; one extra unapproved false; empty list false; list with a null false; id of wrong length false).
- `authorizeUrlHasEverythingEncoded`: contains `code_challenge_method=S256`, the redirect encoded as `camdeck-spotify%3A%2F%2Fcallback`, and `scope=user-read-playback-state%20user-modify-playback-state%20user-read-currently-playing`.
- `parseTokens` with a refresh token, without one (refresh null), with `"refresh_token": null`, and garbage (null).
- `judge` tests with small JSON strings you write in the test (use `"""` raw strings). Use approved set `{A_ID}` where `A_ID = "0TnOYISbd1XYRBk9myaseg"`, another unapproved id `B_ID = "1vCWHaC5f2uS3yhpwWbIA6"`, device id `DEV`. Cases: empty body is IDLE; other device name is OTHER_DEVICE; approved track playing on the tablet is ALLOWED with the right title; same but `is_playing:false` is ALLOWED and `playing.isPlaying` false; two artists, one unapproved: BLOCKED and `mustPause` true when playing and false when paused; album artist unapproved: BLOCKED; `type: "episode"`: BLOCKED; `is_local: true`: BLOCKED; `item` null while playing: BLOCKED mustPause; `item` null while paused: IDLE; artist `"id": null`: BLOCKED (and no exception); body `"not json"`: BLOCKED mustPause.
- `parseAlbumsDropsUnapprovedAndDuplicates` and `parseTracksDropsGuestAndSorts`.

Fixture for the approved-track case (adapt per test):

```json
{"device":{"id":"DEV","name":"Tablet"},"is_playing":true,"shuffle_state":false,"repeat_state":"off","progress_ms":1000,
 "currently_playing_type":"track",
 "item":{"type":"track","id":"T1","name":"Song","duration_ms":200000,"is_local":false,
   "artists":[{"id":"0TnOYISbd1XYRBk9myaseg","name":"Artist"}],
   "album":{"id":"AL1","name":"Album","artists":[{"id":"0TnOYISbd1XYRBk9myaseg","name":"Artist"}],
            "images":[{"url":"x1","width":640,"height":640},{"url":"x2","width":300,"height":300},{"url":"x3","width":64,"height":64}]}}}
```

(For `pickImage(…, 300)` that fixture must give `x2`.)

**Also in this phase:** add the six pure helpers from section 11.8 (`isFresh`, `shouldRefreshAhead`, `nextPollDelayMs`, `backoffMs`, `interpolateProgress`, `isStale`) to `SpotifyRules` and their tests to `SpotifyRulesTest`, and the `actionFor` function and tests described in Phase 5.

**Checklist Phase 1:** only the two files exist as changes. No `android.` import in `SpotifyRules.kt`. Every function above exists with that name. `isNull` is used before every `optString` on `id` fields. Branch `feature/spotify-1-rules`.

---

### Phase 2: saved settings and the approved list

**Create** `app/src/main/java/app/camdeck/spotify/SpotifyPrefs.kt`. Copy the structure of `zemer/ZemerPrefs.kt` **exactly** (load once, `StateFlow`, `update { }`, corrupt copy kept aside, "refuse changes before settings were read"). Use cache key `"spotify_cfg"` and corrupt key `"spotify_cfg_corrupt"`. Log tag `"Spotify"`.

```kotlin
data class SpotifyArtist(val id: String, val name: String, val thumb: String = "")

data class SpotifyConfig(
    val enabled: Boolean = false,
    val clientId: String = "",
    val approved: List<SpotifyArtist> = emptyList(),
    val deviceId: String = "",
    val deviceName: String = "",
) {
    val approvedIds: Set<String> get() = approved.map { it.id }.toSet()
    val hasDevice: Boolean get() = deviceId.isNotBlank() || deviceName.isNotBlank()
    fun withApproved(a: SpotifyArtist): SpotifyConfig   // no duplicate ids; sorted by name lowercase; ignores an invalid id (SpotifyRules.isValidId)
    fun withoutId(id: String): SpotifyConfig
    fun toJson(): JSONObject
    companion object { fun fromJson(o: JSONObject): SpotifyConfig }  // drops entries with an invalid id or blank name
}
object SpotifyPrefs { val config: StateFlow<SpotifyConfig>; fun load(); fun current(): SpotifyConfig; fun update(f: (SpotifyConfig) -> SpotifyConfig): Boolean }
```

`clientId` is trimmed on save and is not a secret. JSON keys: `on`, `cid`, `ok` (array of `{i,n,t}`), `dev`, `devn`.

**Add** `app/src/test/java/app/camdeck/spotify/SpotifyConfigTest.kt`: JSON round trip; duplicate approve keeps one; invalid id ignored; `withoutId`; `fromJson` drops a bad entry but keeps good ones.

**Checklist Phase 2:** no use of `Secrets` here (the client id is public). Branch `feature/spotify-2-prefs`.

---

### Phase 3: login (PKCE) and tokens

Files:

1. **Create** `spotify/SpotifyAuth.kt` and `spotify/SpotifyApp.kt`.
   `SpotifyApp.kt` holds **one** function used everywhere that CamDeck has to open another app or the browser: `internal fun SpotifyApp.openExternal(context: Context, intent: Intent): String?` (returns a message when it couldn't, else null). Its body is `ZemerApp.open` from the line `AppState.suppressAutoReturn(...)` to the end (including the private `Context.owningActivity()` copy and the re-pin when `startActivity` throws), with the intent passed in instead of looked up. Also add `fun open(context: Context): String?` that opens the Spotify app (`getLaunchIntentForPackage("com.spotify.music")`, or "The Spotify app isn't installed on this tablet.") through `openExternal`.
2. **Edit** `app/src/main/AndroidManifest.xml`: inside `<queries>` add `<package android:name="com.spotify.music" />` (next to the Zemer line). Inside the `MainActivity` `<activity>` element add this **third** intent-filter (keep the existing ones untouched):

```xml
<intent-filter>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="camdeck-spotify" android:host="callback" />
</intent-filter>
```

3. **Edit** `app/src/main/res/xml/backup_rules.xml` and `data_extraction_rules.xml`: next to each `camdeck_lights.xml` exclude line add the same line for `spotify_auth.xml` (read both files first and copy the exact element form, including in `data_extraction_rules.xml` where it appears twice).
4. **Edit** `ui/MainActivity.kt`: in `onNewIntent` (after `super.onNewIntent(intent)`) add `SpotifyAuth.handleRedirect(applicationContext, intent.data)`. Also, at the end of `onCreate`, after `setContent {…}`, add `SpotifyAuth.handleRedirect(applicationContext, intent?.data)` (covers the case where Android restarted CamDeck while the browser was open). `handleRedirect` returns immediately when the uri is null or its scheme isn't `camdeck-spotify`.
5. **Edit** `CamDeckApp.kt`: nothing in this phase.

`SpotifyAuth` object, all in one file:

- Preferences file name `"spotify_auth"` (`context.getSharedPreferences(FILE, Context.MODE_PRIVATE)`). Keys: `refresh` (locked text), `pend_verifier`, `pend_state`, `pend_at` (millis). **Copy the locked-key handling from `protect/ProtectEvents.kt`** (the code around `HELD_KEY`, `read`, `write`, `retryKey`): save with `Secrets.fields.sealValue(token)`; read with `Secrets.fields.openValue(saved)` (`Opened.Value` / `Opened.Unreadable`); on `Unreadable` call `Secrets.fields.hold(HELD_KEY, saved)` and treat as signed out; never overwrite a held value with blank. `HELD_KEY = "spotify:refresh"`.
- Memory only: `accessToken`, `accessExpiresAtElapsed` (use `SystemClock.elapsedRealtime()`).
- `val login: StateFlow<Login>` with `enum class Login { SIGNED_OUT, SIGNED_IN, ERROR }` nested inside `SpotifyAuth`. (Not called `Link`: `SpotifyRemote` has its own top-level `Link` enum and the two must not be confused.)
- `fun hasLogin(): Boolean`.
- `fun begin(context: Context): String?` Returns an error message or null. Steps: clientId blank → `"Enter the Spotify Client ID first."`; make verifier, state; save pending verifier+state+time; build `SpotifyRules.authorizeUrl(...)`; open it with `Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)`. **Before opening the browser, do exactly what `zemer/ZemerApp.open` does about the kiosk**: `AppState.suppressAutoReturn(10 * 60_000L)`, and unpin with `KioskHelper.isInLockTask` / `stopLockTask` if pinned, and undo the suppress if `startActivity` throws. Do it by calling `SpotifyApp.openExternal(context, intent)` from `SpotifyApp.kt` (do not copy the kiosk code a second time). Do not add any re-pin logic that ZemerApp doesn't have.
- `fun handleRedirect(context: Context, data: Uri?)`: ignore if not our scheme. Read `error`, `code`, `state` from the query. Check `state` equals the saved pending state and the pending time is under 15 minutes old; otherwise log `"Spotify: login failed"` and stop. Clear the pending values. On `error` or missing `code` → `"Spotify: login failed"`. Otherwise, on a background coroutine (`CoroutineScope(Dispatchers.IO + SupervisorJob())`, everything inside `try/catch (e: Exception)`), POST the token form (section 4), parse with `SpotifyRules.parseTokens`, store refresh (if present) and access, set `login = SIGNED_IN`, log `"Spotify: signed in"`.
- `suspend fun accessToken(): String?`: return the memory token if it has more than 60 s left; otherwise refresh under a `kotlinx.coroutines.sync.Mutex` (so two callers don't refresh twice). On HTTP 400 with `invalid_grant`: clear the refresh token, `login = SIGNED_OUT`, return null. On other errors return null without clearing. Keep the expiry as `accessExpiresAtMs` (in `SystemClock.elapsedRealtime()` terms) and decide freshness with `SpotifyRules.isFresh`. Add `suspend fun refreshAheadIfNeeded()`: when `SpotifyRules.shouldRefreshAhead(...)` is true it refreshes (same Mutex). The poll loop in Phase 5 calls it every cycle, so a tap never waits for a refresh (section 11.2).
- `fun signOut(context: Context)`: clear refresh (and the held copy via `Secrets.fields.release(HELD_KEY)`), memory token, `login = SIGNED_OUT`, log `"Spotify: signed out"`.

HTTP: create `spotify/SpotifyHttp.kt` with one shared `OkHttpClient` (connect 10 s, read 15 s) and these suspend helpers (run on `Dispatchers.IO`, call `CleartextRule.requireAllowed(url)` first, read the body with a cap of 512 KB, never include a response body in an exception message):

```kotlin
data class SpotifyResponse(val code: Int, val body: String, val retryAfterSec: Int)
object SpotifyHttp {
    suspend fun get(url: String, bearer: String?): SpotifyResponse
    suspend fun send(method: String, url: String, bearer: String?, jsonBody: String?): SpotifyResponse   // PUT/POST; empty body when jsonBody == null
    suspend fun postForm(url: String, fields: Map<String, String>): SpotifyResponse
}
```

`Retry-After` header → `retryAfterSec` (0 if absent). A network exception is **not** caught here; callers catch.

**Checklist Phase 3:** the manifest still has exactly the old intent-filters plus the one new one; `backup` files updated in all three places; grep check "no literal host" passes; no log line contains the token, the code, the state, or the verifier. Branch `feature/spotify-3-login`. The human then tests: Settings has no button yet, so this phase is verified in Phase 6B. **Do not skip ahead.**

---

### Phase 4: API client and library (lists only approved things)

**Create** `spotify/SpotifyApi.kt`:

```kotlin
object SpotifyApi {
    /** Runs one authorized call. Refreshes the token once on 401. Waits (max 30 s) on 429. Returns null when there is no login or the network failed. */
    private suspend fun call(method: String, path: String, jsonBody: String? = null): SpotifyResponse?

    suspend fun devicesResult(): Pair<Int, List<Pair<String, String>>>   // (HTTP code or -1 on network failure, devices as (id, name); empty unless 200)
    suspend fun player(): String?                                   // body text of GET /me/player ("" for 204); null on failure
    suspend fun play(deviceId: String, uris: List<String>, position: Int): Int   // HTTP code, or -1 on failure
    suspend fun pause(deviceId: String): Int
    suspend fun next(deviceId: String): Int
    suspend fun previous(deviceId: String): Int
    suspend fun shuffle(deviceId: String, on: Boolean): Int
    suspend fun repeat(deviceId: String, mode: String): Int        // "off" | "context" | "track"
    suspend fun artist(id: String): ArtistRow?
    suspend fun searchArtists(text: String): List<ArtistRow>?       // admin only
}
```

Rules: path is appended to `SpotifyHosts.API`; query values go through `SpotifyRules.enc`; `device_id` is appended only when not blank. Wrap every function so **nothing escapes except `CancellationException`** (rethrow that one). `call` handles `401`/`429`. **Do not call `NetBudget.awaitQuiet()` anywhere in this file**: `player()` and `pause()` are the safety path and must never wait behind the camera video.

**Create** `spotify/SpotifyLibrary.kt`:

```kotlin
object SpotifyLibrary {
    suspend fun albums(artistId: String): List<AlbumRow>      // approved only; pages of 50 until hasNext is false or 200 albums
    suspend fun tracks(albumId: String): List<TrackRow>       // approved only; pages of 50 until done or 300 tracks
}
```

- Both read `SpotifyPrefs.current().approvedIds` **at call time** and pass it to `parseAlbums` / `parseTracks`.
- `albums()` returns an empty list immediately if `artistId` isn't in `approvedIds` (never ask Spotify about an unapproved artist).
- **Saved copies, instant screens, prefetch: follow section 11.5 exactly.** In memory use `ConcurrentHashMap<String, Pair<Long, List<…>>>`; on disk one entry per artist (`spotify_lib_<artistId>`) holding only filtered rows. Removing an artist deletes its saved entry in the same step; at start delete saved entries of artists that are no longer approved. Clear the memory copy completely whenever the approved id set changes.
- Add these functions to `SpotifyLibrary` (in addition to `albums` and `tracks`): `fun cachedAlbums(artistId: String): List<AlbumRow>?` and `fun cachedTracks(albumId: String): List<TrackRow>?` (no network, no suspend; null when nothing is saved), `suspend fun albums(artistId: String, refresh: Boolean = false)` (returns the saved copy at once unless `refresh` or it is missing; the refresh then runs and updates the saved copy), and `fun prefetchTracks(albumIds: List<String>)` (launches in `SpotifyLibrary`'s own scope, two at a time, **calls `NetBudget.awaitQuiet()` before each request**, only first 6 ids, silently ignores failures).
- Remember which artist each album belongs to (a `Map<albumId, artistId>` filled by `albums()`), so a tracks entry is saved inside the right artist's saved copy and deleted with it.
- Empty list on any failure (never throw). An album with zero allowed tracks is dropped by the caller of `tracks()` only when the user opens it; show "No songs available." there.

**Add tests** `SpotifyRulesTest` additions only if you changed `SpotifyRules`; `SpotifyApi` and `SpotifyLibrary` talk to the network and have no tests. Keep their logic thin: all decisions are already in `SpotifyRules`.

**As built in Phase 4 (read this before Phases 5 to 7; where it differs from the text above, this is what exists):**

- `SpotifyApi` also has `albumsPage(artistId, offset)` and `tracksPage(albumId, offset)` (they return Spotify's unparsed text, or null) so that `SpotifyLibrary` never builds an address. `SpotifyApi.CODE_FAILED` is the `-1`.
- A 429 is waited out only when `Retry-After` is 30 seconds or less (`SpotifyRules.rateLimitWaitMs`); a longer one returns the 429 at once.
- `SpotifyAuth.refreshAfterRejected(rejectedToken)` is new: the 401 handling needs a refresh that works even while the old token still looks fresh.
- `SpotifyLibrary` has `albumsResult` / `tracksResult` (they return `LibraryResult(rows, failed)`) next to the plain `albums` / `tracks`. **Use these in the screens** to tell "nothing here" from "couldn't load" (the error state with the Try again button). `SpotifyLibrary.revision` is a `StateFlow<Int>` that goes up when a quiet refresh changed a list: a screen that shows `cachedAlbums` / `cachedTracks` collects it and reads again.
- A saved copy is trusted only while the approved list is exactly the one it was made with (`SpotifyCopies.signature`). Any change of the approved list deletes every saved entry (stricter than "delete the removed artist's entry": an album shared with a removed artist must not stay in another artist's copy). `SpotifyCopies.kt` is the pure saved-copy format, with `SpotifyCopiesTest`.
- New pure helpers in `SpotifyRules` (all tested): `isTrackUri`, `withQuery`, `playBody` (only track addresses, at most 100, window around the chosen song), `parseDevices`, `rateLimitWaitMs`, `copyIsOld`, `mergeAlbums`, `nextPageOffset`.

**Checklist Phase 4:** no `awaitQuiet` in `SpotifyApi.kt` (it is allowed only in `SpotifyLibrary.prefetchTracks` and `SpotifyArt`). One shared `OkHttpClient` for the whole app's Spotify code. Saved copies contain only approved rows. No function can throw. Branch `feature/spotify-4-api`.

---

### Phase 5: the remote and the gate (R2, R4)

**Create** `spotify/SpotifyRemote.kt`. Study `zemer/ZemerRemote.kt` for its state flow, notice handling and Shabbos check (`grep -n blockedNow` shows lines ~611 and ~652) and copy that style.

```kotlin
data class SpotifyState(
    val link: Link = Link.OFF,
    val message: String = "",       // fixed sentences from section 5 only
    val notice: String = "",        // "Stopped: that isn't on the approved list." and similar, fixed text only
    val playing: Playing? = null,   // non-null ONLY for an ALLOWED track
    val pending: Pending? = null,   // a song that was just asked for (approved text the UI already had); shown at once (section 11.3)
)
/** What the screen shows between the tap and Spotify's first answer. Built only from rows that are already approved. */
data class Pending(val title: String, val artists: String, val album: String, val art: String)
enum class Link { OFF, NEEDS_LOGIN, NEEDS_DEVICE, READY, LOCKED }

object SpotifyRemote {
    val state: StateFlow<SpotifyState>
    fun start(context: Context)                       // idempotent; starts the poll loop once
    suspend fun playTracks(tracks: List<TrackRow>, startIndex: Int, info: Pending): String?   // error text or null. The UI passes the rows it already has: NO lookup at tap time.
    suspend fun playAlbum(albumId: String, startTrackId: String?): String?    // thin wrapper for "Play a test": loads tracks, then calls playTracks
    val position: StateFlow<Long>                      // progress in ms, interpolated locally every 500 ms while playing (section 11.3)
    fun pauseFromOtherSource()                         // used in Phase 8
    suspend fun pause(); suspend fun resume(); suspend fun next(); suspend fun previous()
    suspend fun setShuffle(on: Boolean); suspend fun setRepeat(mode: String)
}
```

The poll loop (one coroutine on `Dispatchers.IO`, started by `start`, wrapped so an exception is logged as a generic line and the loop continues; `CancellationException` is rethrown):

1. If `!Prefs.ready` wait 1 s and continue.
2. Read `cfg = SpotifyPrefs.current()`.
3. If `!SpotifyAuth.hasLogin()` → publish `NEEDS_LOGIN`, sleep 5 s, continue.
4. If `!cfg.hasDevice` → publish `NEEDS_DEVICE`, sleep 5 s, continue.
5. **The gate does not depend on the Spotify switch.** The switch only shows or hides the Spotify tab and allows starting songs from CamDeck (`playTracks` checks `cfg.enabled`). As long as someone is signed in and a device is chosen, the loop keeps checking and pausing anything unapproved on the tablet, even when the tab is hidden. To stop all checking, sign out. If `!cfg.enabled`, publish `Link.OFF` **after** steps 6-10 ran (so the state shown by the tab is OFF but the pause still happened).
   Note for the docs: with **no** approved artists, everything playing on the tablet's Spotify is paused. That is the whitelist working as designed.
6. `lock = ShabbosGuard.blockedNow()`.
7. `body = SpotifyApi.player()`. If `null` (network failure): publish an empty `READY` state with message `"Spotify: can't check what is playing right now"`-style text, log it **once per outage**, sleep 5 s, continue.
8. `d = SpotifyRules.judge(body, cfg.approvedIds, cfg.deviceId, cfg.deviceName)`.
9. If `lock != null`: if `d.mustPause || d.playing?.isPlaying == true` → `SpotifyApi.pause(deviceId)` and log `"Spotify: paused for Shabbos / Yom Tov"` (once per lock, not per poll). Publish `Link.LOCKED` with message `"Music is locked for Shabbos / Yom Tov until " + <same formatting ZemerRemote uses, near line 652>`, `playing = null`. Sleep 2 s, continue.
10. Otherwise: `d.verdict == BLOCKED` → if `d.mustPause` call `SpotifyApi.pause(deviceId)` and log `"Spotify: stopped something that isn't approved"`; publish `READY` with `playing = null` and `notice = "Stopped: that isn't on the approved list."` (keep the notice for 8 seconds, then clear). `ALLOWED` → publish `READY` with `playing = d.playing`. `IDLE` / `OTHER_DEVICE` → publish `READY` with `playing = null`.
11. Sleep `SpotifyRules.nextPollDelayMs(now - lastCommandAt)` (350 / 700 / 2000 ms; section 11.4). On a `429` the API layer already waited. After a failure use `SpotifyRules.backoffMs(failures)` but never more than 5000 ms.

**Add to the loop (section 11):** call `SpotifyAuth.refreshAheadIfNeeded()` once per cycle before step 7; before step 7 read `epochBefore = commandEpoch`; after the answer, if `SpotifyRules.isStale(epochBefore, commandEpoch, commandsInFlight)` and the previous answer was not also stale, ignore this answer completely (skip steps 8-10) and sleep 350 ms. Time every poll and every command with `SystemClock.elapsedRealtime()` and write the `SPOTIFY` debug lines from section 11.7.

`deviceId` for pause/next/etc: use `cfg.deviceId`; if it is blank use the `device.id` found by name (add a small lookup in the list from `SpotifyApi.devicesResult()` by `cfg.deviceName`, then store it with `SpotifyPrefs.update`).

`playAlbum`: checks in this order and returns the fixed text on the first failure: lock (`ShabbosGuard.blockedNow()` non-null → the same locked sentence); `!enabled || !hasLogin` → `"Connect Spotify in Settings → Music."`; `!hasDevice` → `"Choose this tablet's Spotify in Settings → Music."`. Then `tracks = SpotifyLibrary.tracks(albumId)`; empty → `"No songs available."`. Make `uris = tracks.map { it.uri }.take(100)`, `position = tracks.indexOfFirst { it.id == startTrackId }` (use 0 if not found or `>= 100`). Call `SpotifyApi.play(...)`. Map the code: 204 or 200 → null (success); 404 → `"Open the Spotify app on this tablet once, then try again."`; 403 → `"Spotify Premium is needed."`; 429 → `"Spotify is busy, try again in a moment."`; anything else → `"Spotify didn't start. Try again."`.

`playTracks` (this is the fast path; read section 11.2-11.4 first): do the lock / enabled / login / device checks above **without any network call**, then in this order: (1) bump `commandEpoch`, `commandsInFlight++`, record the tap time; (2) set `state.pending` from `info` (and clear `state.notice`); (3) take `uris = tracks.map { it.uri }.take(100)` and `position = startIndex` (use 0 if `startIndex >= 100`); (4) call `SpotifyApi.play(...)`; (5) in a `finally`: `commandsInFlight--`, bump `commandEpoch`, set `lastCommandAt`; (6) map the code to the fixed sentences below, and on failure clear `pending`. Pending is also cleared by the poll as described in 11.3. `playAlbum` just loads `SpotifyLibrary.tracks(albumId)`, finds the index and calls `playTracks`. `pause`, `resume`, `next`, `previous`, `setShuffle`, `setRepeat` follow the same epoch/in-flight bookkeeping and update `state` optimistically first (flip the value, restore it on failure).

**Start it:** in `CamDeckApp.kt` add one line next to the other `startSafely` calls: `startSafely("Spotify") { SpotifyRemote.start(this) }` (copy the neighbouring style; add the import).

**Add tests?** The loop is not unit tested. Instead put the one decision it makes (what to do for a `Decision` + lock state) into a **pure function in SpotifyRules.kt** with tests, so a cheap model can't get it wrong:

```kotlin
enum class Action { NONE, PAUSE }
fun actionFor(d: Decision, locked: Boolean): Action =
    if (d.mustPause || (locked && d.playing?.isPlaying == true)) Action.PAUSE else Action.NONE
```

Add `actionForTests` (BLOCKED+playing → PAUSE; BLOCKED+paused → NONE; ALLOWED playing unlocked → NONE; ALLOWED playing locked → PAUSE; ALLOWED paused locked → NONE; IDLE locked → NONE; OTHER_DEVICE locked → NONE). The loop must call `actionFor` and nothing else to decide pausing.

**Checklist Phase 5:** nothing from `d.playing` is logged; state `playing` is only ever assigned from an `ALLOWED` decision (search the file for `playing =` and confirm each one); the `PAUSE` decision uses `actionFor`. Branch `feature/spotify-5-remote`.

---

### Phase 6A: setup logic (pure Kotlin) and tests

**Create** `app/src/main/java/app/camdeck/spotify/SpotifySetup.kt`. No `android.*` imports. It holds every decision the guide makes, so the UI is only drawing.

```kotlin
package app.camdeck.spotify

enum class SetupStep { APP_INSTALLED, REGISTER, CLIENT_ID, SIGN_IN, DEVICE, ARTISTS, DONE }

data class SetupInputs(
    val spotifyInstalled: Boolean,
    val clientId: String,
    val signedIn: Boolean,
    val deviceChosen: Boolean,
    val approvedCount: Int,
)

enum class Problem { NONE, CANCELLED, BAD_CLIENT, NOT_REGISTERED, NO_PREMIUM, NO_DEVICE, BUSY, NETWORK, LOGIN_EXPIRED }

object SpotifySetup {
    /** A Client ID is 32 lower-case hexadecimal characters. Trims first. */
    fun isClientId(text: String): Boolean = Regex("^[0-9a-f]{32}$").matches(text.trim())

    /** Which rows of the checklist are done (section 3). REGISTER is done when the Client ID is valid; DONE is never "done". */
    fun done(i: SetupInputs): Set<SetupStep>

    /** The first step that is not done, in the order of the enum; DONE when all six are done. */
    fun next(i: SetupInputs): SetupStep

    /** The fixed sentence for a problem (section 3 table). NONE gives "". */
    fun helpFor(p: Problem): String

    /** From an HTTP answer. [where] is one of "token", "devices", "play". Never throws. */
    fun problemFromCode(where: String, code: Int, body: String): Problem
}
```

`problemFromCode` rules: `code == -1` → `NETWORK`; `429` → `BUSY`; where `token` and (`code` 400 or 401) and body contains `invalid_client` → `BAD_CLIENT`; where `token` and body contains `invalid_grant` → `LOGIN_EXPIRED`; where `devices` and `403` → `NOT_REGISTERED`; where `play` and `403` → `NO_PREMIUM`; where `play` and `404` → `NO_DEVICE`; everything else `NONE`.

**Create** `app/src/test/java/app/camdeck/spotify/SpotifySetupTest.kt`. Required tests: `isClientId` true for 32 lower-case hex, true with surrounding spaces, false for 31 chars, 33 chars, upper case, a non-hex letter, blank; `next` gives `APP_INSTALLED` when nothing is done, then `REGISTER` once the app is installed, then `SIGN_IN` once the Client ID is valid (rows 2 and 3 are done together), then `DEVICE`, then `ARTISTS`, then `DONE`: write one test per step by switching one more input on each time; `done` shows `REGISTER` and `CLIENT_ID` together; every `Problem` except `NONE` has a non-blank `helpFor`; the eight `problemFromCode` cases above plus `NONE` for 200.

**Also change (small) in earlier files, in this same phase:**
- `SpotifyAuth` gets `val problem: StateFlow<Problem>`. `handleRedirect` sets `CANCELLED` for `error=access_denied`, and uses `problemFromCode("token", …)` for token failures. `accessToken()` sets `LOGIN_EXPIRED` on `invalid_grant`. A successful sign-in sets `NONE`. `SpotifyRemote.playAlbum` and the devices button set their own problems through `SpotifyAuth.reportProblem(p: Problem)` (a one-line function that sets the flow).

Branch `feature/spotify-6a-setup-logic`.

---

### Phase 6B: the settings screen (manage things)

This is the **management** part: switch, Client ID field, sign-in buttons, device list, approved artists and adding artists. The guide in 6C is a layer on top.

**Create** `ui/SpotifySettings.kt` with `@Composable fun SpotifySettings()`.
**Edit** `ui/MusicViews.kt`: in `MusicSettings()` add the call `SpotifySettings()` on its own line after `ZemerNasSettings()` (line ~888) and before `NetShareSettings()`. Add the import.

Copy the look from `ui/ProtectSettings.kt` (text fields with `OutlinedTextField`, a draft state, `AppState.touch()` on edits) and use the components in `ui/SettingsComponents.kt`: `SectionHeader`, `SettingsCard`, `SwitchRow`, `CheckRow`, `Hint`, `ThinDivider`, `SpacerV`. Use `rememberCoroutineScope()` for the network buttons and show errors as `Hint(...)` text under the button.

Build these as **separate private composables** in the same file so 6C can place them in the checklist: `ClientIdField()`, `SignInButtons()`, `DevicePicker()`, `ApprovedArtistsList()`, `AddArtistCard()`, plus the master `SwitchRow("Spotify", "Adds a Spotify tab to the music player", cfg.enabled)`. `SpotifySettings()` for now just calls them in this order under `SectionHeader("Spotify", "Play music from Spotify. Only artists you approve ever appear or play.")` in one `SettingsCard`.

- **ClientIdField**: `OutlinedTextField` (draft state, saved on every change, trimmed) and a **Paste** button (reads `ClipboardManager`, accepts only `SpotifySetup.isClientId`). Under it, if the text isn't blank and isn't valid: "That doesn't look like a Client ID. It is 32 letters and numbers."
- **SignInButtons**: **Sign in** (`SpotifyAuth.begin(context)`; show its returned error) and **Sign out**. Status text "Signed in" / "Not signed in". Under the row show `SpotifySetup.helpFor(problem)` when not blank, and the permanent "Invalid redirect URI" hint from section 3.
- **DevicePicker**: **Find devices** → `SpotifyApi.devicesResult()`. Map the code with `problemFromCode("devices", code, "")` and show its help sentence; for an empty 200 list show the `NO_DEVICE` sentence. Each device is a button; tapping saves `deviceId` and `deviceName`. Show the chosen device. Also **Open Spotify** (`SpotifyApp.open(context)` in `spotify/SpotifyApp.kt`: copy `ZemerApp.open` with package `com.spotify.music` and without the PIN check; its not-installed text is "The Spotify app isn't installed on this tablet.").
- **ApprovedArtistsList**: rows with picture (if loaded), name, **Remove**. Empty: "No artists approved yet."
- **AddArtistCard**: (a) **Paste a Spotify artist link** field and **Add**: `SpotifyRules.artistIdFrom` → null shows "That isn't an artist link."; otherwise `SpotifyApi.artist(id)` → `SpotifyPrefs.update { it.withApproved(…) }`. (b) **Search** field and **Search** button → `SpotifyApi.searchArtists` → up to 10 rows with **Approve**. Results live only in `remember` state of this composable and are cleared after an approval or when it leaves the screen.
- At the end: `Hint("Anyone with this account can still start songs from the Spotify app on this tablet. CamDeck pauses anything not approved within a couple of seconds, but can't hide the Spotify app's own screen or notifications.")`.

Two rules: `SpotifySettings.kt` is the only file that may call `SpotifyApi.searchArtists`; and `MusicSettings` must only be reachable through Settings. Read `SettingsScreen.kt` and `docs/pins.md` to confirm; if it can be reached without the Settings PIN **stop and ask**.

Branch `feature/spotify-6b-settings`.

---

### Phase 6C: the setup guide

**Create** `ui/SpotifySetupGuide.kt` with `@Composable fun SpotifySetupGuide()` and **edit** `ui/SpotifySettings.kt` so `SpotifySettings()` shows the guide at the top of the card (replace the plain stack of controls order from 6B with: the guide first, then the "Manage" part below under a `ThinDivider()`, containing everything from 6B that the guide doesn't already include: the master switch, approved list).

Build it from `CheckRow(title, detail, ok, button, onClick)` in `ui/SettingsComponents.kt` (read it first), one per row of the table in section 3, in that order, with the exact titles, buttons and wording from section 3. Inputs for `SpotifySetupGuide` come from:

```kotlin
val cfg by SpotifyPrefs.config.collectAsState()
val login by SpotifyAuth.login.collectAsState()
val problem by SpotifyAuth.problem.collectAsState()
val installed = remember(refreshKey) { context.packageManager.getLaunchIntentForPackage("com.spotify.music") != null }
val inputs = SetupInputs(installed, cfg.clientId, login == SpotifyAuth.Login.SIGNED_IN, cfg.hasDevice, cfg.approved.size)
val next = SpotifySetup.next(inputs)
```

`refreshKey` is a counter that increases when the screen resumes (use `LifecycleResumeEffect` or a `DisposableEffect` with a `LifecycleEventObserver` on `ON_RESUME`; if the project has no lifecycle-compose dependency, use the `LifecycleOwner` from `LocalLifecycleOwner` in `androidx.lifecycle`, already a dependency through `lifecycle-runtime-ktx`; read how other screens observe resume before choosing). This way the row 1 tick appears right after the user installs Spotify and comes back.

Behaviour:

- Show a short paragraph at the top: "Spotify needs a Premium account. Setting it up takes about 5 minutes, once. CamDeck will show what is done and what is next." Then the rows. The row equal to `next` shows the word **Next** in the row's detail text.
- Row 2's **Show me how** opens the instructions `AlertDialog` described in section 3, with the seven steps verbatim, the boxed redirect address (`SpotifyHosts.REDIRECT`), **Copy address** (`ClipboardManager.setPrimaryClip`), **Open Spotify dashboard** (open the browser; use the same kiosk unpin step as `SpotifyAuth.begin`; call `SpotifyApp.openExternal(context, intent)`, the same function `SpotifyAuth.begin` uses, also for the Play Store button) and **Send these steps to my phone or computer** (`Intent.createChooser(Intent(ACTION_SEND).setType("text/plain").putExtra(EXTRA_TEXT, steps), "Send steps")`, where `steps` is the seven steps as numbered plain text plus the redirect address).
- Row 3 contains the `ClientIdField()` from 6B directly under the row.
- Row 4 contains `SignInButtons()`, row 5 `DevicePicker()`, row 6 `AddArtistCard()`.
- Row 7 **Play a test**: only enabled when row 6 is done and the device is chosen; calls `SpotifyRemote.playAlbum` for the first approved artist's first album in the library (`SpotifyLibrary.albums(id).firstOrNull()` then `playAlbum(album.id, null)`); shows the returned error text, or "Playing. Check the Spotify tab in the music player." when it returns null.
- When `next == DONE` for the first time (use `rememberSaveable` flag and compare with `cfg.enabled`), call `SpotifyPrefs.update { it.copy(enabled = true) }` once and show "Spotify is on. Open the music player and tap the Spotify tab."
- Problems: under each row, show `SpotifySetup.helpFor(problem)` if the problem belongs to that row (`CANCELLED`/`LOGIN_EXPIRED`/`BAD_CLIENT` → rows 3-4, `NOT_REGISTERED` → row 4, `NO_DEVICE`/`NO_PREMIUM`/`BUSY`/`NETWORK` → the row last pressed).

At the bottom of the guide, under a `SectionHeader("Before you hand the tablet over")`, add a static card (plain `Text` lines, no buttons) with exactly these tips:

- "Use a Spotify account that only this tablet uses. Anyone else playing from that account could send songs here."
- "In Android Settings → Apps → Spotify → Notifications, turn notifications off, so song names don't show in the notification shade."
- "In the Spotify app, turn Autoplay off (Settings → Playback), so it doesn't continue into other songs."
- "CamDeck pauses anything that isn't on your list within a couple of seconds, but can't hide the Spotify app's own screen."

Never put approved-artist details or search results in the guide except through the `AddArtistCard` and list composables from 6B.

**Checklist 6C:** every row title and sentence is copied from section 3 (no rewording); no literal address anywhere (`"https://" + listOf(...)`); the Play Store link uses `"market" + "://details?id=com.spotify.music"`; a failed `startActivity` is caught and shown as text, never thrown; no new colours.

Branch `feature/spotify-6c-guide`. **Human test after merging:** do the whole checklist on a tablet that has never used Spotify with CamDeck, starting from row 1, and write down every place you weren't sure what to do. Those notes are the next job.

---

### Phase 7: the Spotify tab in the player (R1)

**Create** `ui/SpotifyBrowse.kt` with `@Composable fun SpotifyBrowser(modifier: Modifier)`.
**Edit** `ui/MusicViews.kt`:
- In `private enum class MpTab` (line ~366) add `SPOTIFY("Spotify")` right after `ZEMER("Zemer")`.
- Where `tabs` is built (line ~382: `MpTab.entries.filter { it != MpTab.RIP || ripOn }`), also hide `SPOTIFY` unless the Spotify setting is on: read `SpotifyPrefs.config.collectAsState()` the same way `ripOn` is read just above, and use `it != MpTab.SPOTIFY || spotifyOn`.
- In `MpTabBody` (line ~474) add `MpTab.SPOTIFY -> SpotifyBrowser(modifier)`.
Open the real code first and mirror exactly how `ripOn` is computed.

What `SpotifyBrowser` shows (three levels kept in `rememberSaveable` state: nothing / artist id / album id; a **Back** button at levels 2 and 3):

- If `state.link` is `OFF`, `NEEDS_LOGIN` or `NEEDS_DEVICE`: only "Spotify isn't set up yet. Open Settings → Music → Spotify." No lists, no buttons, no setup in the player. If it is `LOCKED`: only `state.message`.
- Level 1: a grid or list of `cfg.approved` (picture loaded with the cover loader below, name).
- Level 2: show `SpotifyLibrary.cachedAlbums(artistId)` at once if there is one, and call `SpotifyLibrary.albums(artistId, refresh = true)` in a `LaunchedEffect(artistId)` to update it in place (stale-while-revalidate, section 11.5). With nothing saved, show placeholder tiles (not an empty screen). Once albums show, call `SpotifyLibrary.prefetchTracks(first six album ids)`. Empty: "No albums available." Failure: a sentence and **Try again**.
- Level 3: `SpotifyLibrary.tracks(albumId)`: a list of track number + name. Use `SpotifyLibrary.cachedTracks(albumId)` first, then refresh. Tapping a row calls `SpotifyRemote.playTracks(rows, index, Pending(...))` in the scope **with the rows already on screen** and a `Pending` built from the track name, the artist's approved name and the album name and cover (no lookup, no network call before the request; section 11.2); if it returns text, show it in a small text line under the list. A **Play album** button calls `playTracks(rows, 0, …)`.
- Now-playing bar at the bottom of the tab (always visible once the tab is open): if `state.playing != null` show the cover (**required**: always show the cover with a song), title, artists, and the buttons previous / play-pause / next / shuffle / repeat (cycle `off` → `context` → `track` → `off`). Otherwise show `state.notice` if not blank, else "Nothing playing". The play/pause button calls `SpotifyRemote.pause()` or `.resume()`. **Everything shown there comes from `state.playing`, never from anything else.**
- Never show a search box, a "paste link" box, or the whole approved list's detail anywhere else.

Covers: open `zemer/ZemerArt.kt` fully. It loads any `https` address through `NetBudget` and keeps bitmaps in memory (`ZemerArt.load(context, uri, maxPx)`). If its code is generic for any https address, call it directly. If it is tied to Zemer, **copy** it to `spotify/SpotifyArt.kt` (rename the object, remove the Zemer-package resource branch) rather than editing it. Load a picture only for things already approved (artists in `cfg.approved`, albums/tracks returned by the filtered library, `state.playing.art`).

Landscape tablet: keep rows tall enough to tap (at least 48 dp) and follow `ui/Theme.kt` colors; do not introduce new colors.

**Spotify's own display rules (section 13) are part of this phase:** add the `SpotifyBrand()` composable and follow the artwork rules there.

**Speed and look are part of this phase's definition of done:** follow section 11.3 (optimistic now-playing bar from `state.pending`; progress bar reads `SpotifyRemote.position` in its own composable), section 11.6 (cover sizes, placeholders, crossfade) and sections 12.5 and 12.6 (smallest-composable collection, lazy list keys, reuse of the music screens' parts, M3 tokens, four states per list). Before opening the PR run the self-review list in 12.9.

**Checklist Phase 7:** search the new file for `searchArtists` (must be absent), `approved` used only as the list of artists to show; every `Text(` shows a value that came from `cfg.approved`, a filtered library list, `state.playing`, or a fixed sentence. Branch `feature/spotify-7-tab`.

---

### Phase 8 (small, last): do not play two things at once

Open `music/MusicPlayer.kt` around `takeOverFromZemer()` (line ~708) and `refuseIfLocked`. Goal: starting Spotify pauses the CamDeck player, and starting something in the CamDeck player pauses Spotify.

- Spotify → local: at the top of `SpotifyRemote.playAlbum`, after the checks, call the existing way of pausing the app's own player. Find it by reading how `takeOverFromZemer` and the `toggle()` function (line ~953) work. If there is no public pause function, add a **three-line** public function `fun pauseForOtherSource()` to `MusicPlayer` that does what pausing there already does (copy from existing code; do not invent new player calls), and call it.
- Local → Spotify: in `MusicPlayer`, next to each place `takeOverFromZemer()` is called, add one line `SpotifyRemote.pauseFromOtherSource()`; define that function in `SpotifyRemote` as a non-suspending fire-and-forget (`scope.launch { pause() }`) that does nothing if Spotify isn't enabled/connected.

If any of this needs more than these small edits, **stop and ask**. Branch `feature/spotify-8-handover`.

---

### Phase 9: docs and acceptance list

- **Create** `docs/spotify.md`: what it does, the setup steps (section 3), how the gate works (copy section 2 rows 3-5 and section 5), the list under "What it can't do" below, the files, the tests.
- **Edit** `AGENTS.md`: add a row to the source map table for `spotify/` (one line per file: `SpotifyRules.kt`, `SpotifyPrefs.kt`, `SpotifyAuth.kt`, `SpotifyHttp.kt`, `SpotifyApi.kt`, `SpotifyLibrary.kt`, `SpotifyRemote.kt`, `SpotifyApp.kt`, `ui/SpotifySettings.kt`, `ui/SpotifyBrowse.kt`) and one line in the Docs list for `docs/spotify.md`. Add `spotify_auth` to the "PINs and secrets" notes if there is a list of locked stores. Edit `docs/secrets.md`: add a table row "Spotify refresh token — `spotify_auth` file".
- **Edit** `docs/tablet-ui-acceptance.md`: append the checklist in section 8 below.
- In `docs/spotify.md` add a short "Setting it up" section that lists the seven checklist rows from section 3 and the problem table, so the written guide and the in-app guide say the same things.
- **Edit** `README.md`: one line under features: "Spotify (approved artists only), played through the Spotify app on the tablet."

**What it can't do** (write these in `docs/spotify.md`, plainly):
- CamDeck can't lock the Spotify app. Anyone can open it on the tablet; CamDeck pauses anything unapproved within about 2 seconds and sound can be heard until then.
- The Spotify app's own screen and Android's notification and lock screen can show what it plays. Turn Spotify's notifications off in Android.
- Titles can contain a name that isn't credited as an artist; CamDeck can only check credited artists.
- Spotify's app must be running on the tablet for CamDeck to find it. After a restart or after Android closes it, open Spotify once.
- If Spotify can't be reached, CamDeck can't pause anything.
- Development Mode: Premium account, up to 5 authorized users, and Spotify may change or remove API endpoints.
- While Spotify is limiting how often CamDeck may ask (the answer "429"), CamDeck can't see what is playing and can't pause until the wait is over (usually seconds).
- An artist can have more than one Spotify profile (for example a duplicate or a label profile). If a song is missing, approve the other profile too.
- With no approved artists, everything on the tablet's Spotify is paused.
- Spotify's own rules for showing its content (logo, artwork, link back) are in section 13; one of them is deliberately not followed (the link back), and why.

Branch `docs/spotify`.

---

### Phase 10: measure and tune (after the human has used it for a few days)

Not a coding phase until the human brings numbers. The human pastes the Diagnostics lines (section 11.7) from at least 10 song starts and says which actions felt slow. The agent then:

1. Computes, for the 10 starts, the median and the slowest of: tap → request sent, request → answered, tap → playing. Reports them in a small table.
2. If tap → request sent is over 300 ms: finds what runs between them (it should be nothing) and removes it.
3. If request → answered is slow: checks whether a new `OkHttpClient` was created anywhere, whether the connection is being reused (look for repeated slow first calls), and whether the token was refreshed at tap time.
4. If answered → playing is the slow part, say so plainly: that is Spotify's side. Suggest, but do **not** start without being asked, the App Remote SDK fallback in section 10.
5. One small pull request per fix, each with the before and after numbers in its description.

---

## 7. Checks to run before every pull request

Run these in the repo root and **paste the output into the PR description**. Fix anything unexpected.

```sh
# 1. No literal web addresses with a host (only the "https://" + listOf(...) pieces are fine)
grep -rn -E 'https?://[a-z0-9]' app/src/main/java/app/camdeck/spotify app/src/main/java/app/camdeck/ui/Spotify*.kt app/src/test/java/app/camdeck/spotify
# expected: nothing

# 2. Nothing logs more than fixed sentences
grep -rn -E 'EventLog\.log|Log\.|println|Toast' app/src/main/java/app/camdeck/spotify app/src/main/java/app/camdeck/ui/Spotify*.kt
# expected: every hit uses a sentence from section 5 and nothing else is concatenated into it ($ or + variables)

# 3. Wait-behind-video is never used on the safety path
grep -rn 'awaitQuiet' app/src/main/java/app/camdeck/spotify
# expected: only SpotifyLibrary.kt (inside prefetchTracks) and SpotifyArt.kt, never SpotifyApi.kt, SpotifyRemote.kt or SpotifyAuth.kt

# 3b. Things that must not exist
grep -rn -E '!!|GlobalScope|runBlocking|runCatching|Thread\.sleep' app/src/main/java/app/camdeck/spotify app/src/main/java/app/camdeck/ui/Spotify*.kt
# expected: nothing

# 3c. One shared HTTP client
grep -rn 'OkHttpClient' app/src/main/java/app/camdeck/spotify
# expected: exactly one construction (in SpotifyHttp.kt)

# 4. Search is only in the admin screen
grep -rn 'searchArtists' app/src/main/java
# expected: SpotifyApi.kt (definition) and ui/SpotifySettings.kt only

# 5. No Spotify SDK or new dependency
git diff main -- app/build.gradle.kts gradle
# expected: empty

# 6. The player-only state
grep -n 'playing =' app/src/main/java/app/camdeck/spotify/SpotifyRemote.kt
# expected: every assignment is null, or d.playing inside the ALLOWED branch
```

Also confirm: every new Kotlin file has all its imports (read it once as the compiler would), tests have correct numbers, and the pull request is opened **after** the last commit was pushed.

## 8. Tablet acceptance list (add to `docs/tablet-ui-acceptance.md`)

Do each and note the result:

0. **Fresh-user test.** Use a tablet (or a reset install) and a Spotify account that has never been used with CamDeck, and follow only the in-app checklist, no other help. Write down every place you were unsure. Also try each mistake on purpose: a wrong Client ID, forgetting to add the account in User Management, a wrong redirect address, cancelling the sign-in, Spotify not installed. Each must show its plain sentence from section 3.
1. Settings → Music → Spotify: connect, choose the tablet, approve two artists (one by link, one by search). The Spotify tab appears in the player and lists only those two.
2. Open an artist, an album, tap a song: it plays within a few seconds with the cover, title and artist shown.
3. Previous, next, pause, shuffle and repeat work.
4. **Approved list is closed:** open the Spotify app on the tablet, play a song by an artist that is **not** approved. Within about 2 seconds it pauses. The CamDeck Spotify tab shows only "Stopped: that isn't on the approved list." and no name or picture. Diagnostics shows only the generic line.
5. Play an approved album that contains a song with a guest artist who isn't approved (find one): the song is not in CamDeck's list, and CamDeck never starts it.
6. Let an album finish. If Spotify continues into other songs (autoplay), they are paused.
7. Play something from a phone logged in to the same account on **another** device: the tablet is not affected and the phone isn't paused.
8. Shabbos / Yom Tov lock: during a lock (or by setting the lock to cover now), playing is refused with the lock sentence and playing music is paused.
9. Close Spotify's app completely, then press play in CamDeck: you get "Open the Spotify app on this tablet once, then try again."
10. Turn Wi-Fi off for 30 seconds while music plays and back on: no crash, the tab recovers by itself.
11. Disconnect in Settings, then play: "Connect Spotify in Settings → Music."
12. Reboot the tablet: Spotify tab still works after opening Spotify once; no sign-in needed again.
13. **Speed.** Switch on Settings → Diagnostics → More logging → *Spotify music*. Tap 10 different songs and read the numbers in the log: the screen changes in under 100 ms; "Play request sent after" is under 300 ms; "Song playing" is about 1 s (write down what you really get). Pause, next and previous respond on screen at once.
14. **Instant screens.** Open an artist and an album, go back, open them again: they appear at once. Turn Wi-Fi off and open them again: the saved lists still show.
15. **No pause-the-wrong-song race.** While an unapproved song is playing from the Spotify app, press an approved song in CamDeck: the approved song starts and keeps playing (it is not paused by the gate). Repeat 5 times.
16. **Smooth.** Watch the progress bar and covers while music plays and while scrolling a big artist: no stutter, no flicker when you press buttons quickly.

## 9. Prompts to paste to the agent (one per phase)

> Read `AGENTS.md` and `docs/SPOTIFY_PLAN.md` completely, including sections 11 (speed and feel) and 12 (code quality), which are requirements. Do **only Phase N** of the plan, on branch `feature/spotify-N-…`. Follow section 0 exactly. Do not start any other phase. Re-read every file you changed before pushing. Push all commits first, then open one pull request with a plain-words title. Paste the section 7 check output into the pull request description. If anything in the plan doesn't match the real code, stop and tell me what you found instead of guessing.

For Phase 0 there is no agent prompt: the human does it.
For Phase 1b add: "The human has put the real Spotify answers in `app/src/test/resources/spotify/`. Read each file before writing the tests."
For Phase 1 add: "Also read `zemer/ZemerRules.kt` and `app/src/test/java/app/camdeck/zemer/ZemerRulesTest.kt` to see the style used here."
For Phase 2 add: "Read `zemer/ZemerPrefs.kt` in full before writing anything."
For Phase 3 add: "Read `protect/ProtectEvents.kt` lines 150–270, `zemer/ZemerApp.kt` and `ui/MainActivity.kt` in full first."
For Phase 5 add: "Read `zemer/ZemerRemote.kt` around `blockedNow` (lines ~600-660) first."
For Phase 6A add: "This phase is pure Kotlin plus the small edits it lists. Read `spotify/SpotifyAuth.kt` and `spotify/SpotifyApi.kt` in full first."
For Phase 6B add: "Read `ui/ProtectSettings.kt`, `ui/SettingsComponents.kt` and `docs/pins.md` first."
For Phase 6C add: "Read `ui/SettingsComponents.kt` (especially `CheckRow`), `ui/SpotifySettings.kt` and `zemer/ZemerApp.kt` first. Copy every row title, button label and sentence from section 3 exactly."
For Phase 7 add: "Also read section 13 (Spotify's display rules)." Then: "Read `ui/MusicViews.kt` lines 360–500, `ui/ZemerBrowse.kt` and `zemer/ZemerArt.kt` first."

## 10. If the web-API approach doesn't work on the tablet

The weakest link is that Spotify's Android app must be running for CamDeck to find it. If testing shows it is unreliable, the fallback is Spotify's **Android App Remote SDK**, which can start the Spotify app itself and tells CamDeck about every track change immediately. It needs a binary `.aar` file committed under `app/libs` and the signing key's SHA-1 registered in the Spotify dashboard. That is a human step plus a new plan; do **not** start it without being asked.

---

## 11. Speed and feel (required, not optional)

Your Zemer experience: a long delay between pressing play and sound. The Dec 13 log (`docs/zemer-slow-start-log.md`) shows why: Zemer's own player had to find the song (sometimes online), CamDeck removed hundreds of queued songs from Zemer's player one at a time, and library reads competed with it. Spotify is different (no queue surgery), but it has its own ways to feel slow. The rules below remove each of them.

### 11.1 Targets (measure them, don't guess)

| What | Target |
|---|---|
| Tap a song → something changes on screen | **under 100 ms** (the cover, title and a "Starting…" state appear at once) |
| Tap a song → the play request leaves the tablet | **under 300 ms**, with **no network call before it** |
| Tap a song → sound | about **1 second** on good Wi-Fi. This part is Spotify's servers and the Spotify app, so it is an expectation, not a promise. Measure it (11.6). |
| Pause / next / previous | the button changes **at once**; sound follows within about 0.5 s |
| Open an artist or album that was opened before | **instant** (from the saved copy), refreshed quietly behind it |
| First open of an artist | placeholders at once, albums within about 1 s on good Wi-Fi |
| Unapproved song paused | within about 2 s of it starting (the safety poll) |
| While music plays | no stutter: polling and JSON work never run on the main thread, and only the parts of the screen that changed redraw |

### 11.2 Nothing slow happens at tap time

The old design fetched the album's tracks inside `playAlbum`. That is a network round trip **between the tap and the sound**. Change it:

1. **The UI already has the track list** (the user is looking at it), so it passes the rows straight to `SpotifyRemote.playTracks(...)`. There is no lookup at tap time.
2. **The token is refreshed ahead of time**: the poll loop refreshes it when fewer than 5 minutes are left, so a tap never waits for a refresh.
3. **The device id is already saved** (set in the guide), so nothing is searched at tap time.
4. **The connection is already warm**: the 2-second poll keeps one HTTPS connection open. Use **one shared `OkHttpClient`** for everything and never create another (a new client means a new TLS handshake, about 100-300 ms).
5. **No queue editing.** We send an explicit `uris` list, so there is nothing to trim afterwards. Never add code that removes or reorders songs in Spotify's queue.
6. **Prefetch while the user is looking**: when an artist's albums appear, quietly load the track lists of the first 6 albums, two at a time, so opening an album and tapping a song needs no network.

### 11.3 The screen answers before Spotify does (optimistic UI)

- `SpotifyRemote.playTracks(tracks, startIndex, info)` sets `state.pending` **immediately** (before any network call). `info` carries the already-approved text the UI knows (artist name, album name, cover address). The now-playing bar shows the pending song with a small progress indicator.
- `pending` is cleared when (a) a poll says the same track id is playing (the real state replaces it), (b) the play call fails (show the fixed error sentence), (c) 8 seconds pass (show "Spotify didn't start. Try again."), or (d) a poll reports something unapproved (show the stopped notice instead).
- Pause, play, next, previous, shuffle and repeat flip the button **before** the call returns. If the call fails, flip it back and show the sentence.
- After any command, poll **fast** for a few seconds (11.4), then go back to 2 s.
- The progress bar does **not** wait for the poll. `SpotifyRemote.position` is a separate `StateFlow<Long>` computed locally from the last answer with `SpotifyRules.interpolateProgress`, updated every 500 ms **only while a song is playing**, so only the progress bar redraws (this is how `MusicPlayer.position` works too).

### 11.4 Polling that is quick when it matters and safe when it races

- `SpotifyRules.nextPollDelayMs(sinceCommandMs)`: **350 ms** for the first 1.5 s after a command, **700 ms** until 4 s, then **2000 ms**. Never more than 2000 ms (the safety gate depends on it). After a failure use `backoffMs`, but **never longer than 5000 ms** while something was last seen playing.
- **A poll that overlapped a command is thrown away.** Without this there is a real bug: you press play on an approved song, but a poll that started a moment earlier still sees the old unapproved song, and the gate pauses your new song. So the loop keeps an integer `commandEpoch` and `commandsInFlight`. Every command increments the epoch when it starts and again when it finishes. The loop reads the epoch before it asks and after it gets the answer, and passes both and `commandsInFlight` to `SpotifyRules.isStale(...)`. A stale answer is ignored completely (no UI update, no pause); the next poll starts after 350 ms.
- Ignore a stale answer **only once**: if two polls in a row are stale, the second is used anyway (the user can't be pressing buttons forever).

### 11.5 Saved copies, so screens open instantly (and still obey R1)

- `SpotifyLibrary` keeps lists in memory **and** in one saved entry per artist: `Prefs.putCache("spotify_lib_" + artistId, json)`. The JSON holds `fetchedAt`, the albums and, for albums that were opened, their tracks. **Only filtered (approved) rows are ever written**, so a saved copy never holds an unapproved name.
- **Stale-while-revalidate:** the UI shows the saved copy immediately and, if it is older than 24 hours or the user opened it, `SpotifyLibrary` refreshes it in the background and the list updates in place. `cachedAlbums(artistId)` and `cachedTracks(albumId)` are non-suspending reads for this.
- **Removing an artist deletes its saved entry in the same step** (`SpotifyPrefs` change listener in `SpotifyLibrary`). At start, delete every `spotify_lib_*` entry whose artist is not approved. If you can't list cache keys, keep a small index entry `spotify_lib_index` (a JSON array of artist ids) and use that.
- Keep each entry under about 200 KB (skip saving a bigger one, keep it in memory only).
- Background prefetch (11.2 item 6) **must call `NetBudget.awaitQuiet()` first**, because the camera video has network priority (`AGENTS.md`). User-initiated loads, the poll and `pause` never wait.

### 11.6 Cover pictures

- Ask for the right size: tiles about 150 dp use `pickImage(images, 300)`; the now-playing bar uses 64 dp so `pickImage(images, 128)`; the big view uses `pickImage(images, 640)`. Never decode a 640 px picture for a 64 dp slot.
- Decode off the main thread with `inSampleSize` (copy how `ZemerArt` does it); keep decoded bitmaps in an `LruCache` bounded in bytes (`SpotifyArt`: 24 MB like `ZemerArt`).
- Never show an empty gap: draw a neutral placeholder (`MaterialTheme.colorScheme.surfaceVariant` rounded box with the music note from `MusicIcons`), then `Crossfade` to the picture over 150 ms.
- Preload the covers of the next ~8 rows in the list while the user scrolls (`LaunchedEffect(firstVisibleIndex)`), still through `NetBudget`.

### 11.7 Measure it (so the next change is based on numbers)

Add a debug area so you can see real timings on the tablet, the way Zemer has one:

- **Edit** `util/DebugLogRules.kt`: add after `ZEMER(...)` (change its trailing `;` position accordingly; read the enum first):

```kotlin
    SPOTIFY(
        "spotify", "Spotify music",
        "How long a song takes to start after it was asked for, how long each check of what is playing takes, and when an answer was thrown away. Numbers only, never names."
    );
```
- In `SpotifyRemote`, write lines with `DebugLog.d(DebugArea.SPOTIFY) { … }` (lambda, so it costs nothing when off). **Numbers and fixed words only.** Lines: `"Play asked"`, `"Play request sent after " + ms + " ms"`, `"Play answered " + ms + " ms later, code " + code`, `"Song playing " + ms + " ms after the tap"`, `"Check took " + ms + " ms"`, `"Ignored a check that overlapped a command"`.
- Use `SystemClock.elapsedRealtime()` for every timing. Keep the tap time in `SpotifyRemote` when `playTracks` is called.
- Verify the Settings → Diagnostics → More logging card lists areas by iterating `DebugArea.entries` (read `ui/DebugLogSettings.kt`). If it hard-codes the list, add the new area there too.

### 11.8 Pure helpers to add to `SpotifyRules.kt` (Phase 1) with tests

```kotlin
/** True while a token with this expiry is good enough to use: more than [skewMs] left. */
fun isFresh(expiresAtMs: Long, nowMs: Long, skewMs: Long = 60_000L): Boolean = expiresAtMs - nowMs > skewMs
/** True when it is time to refresh quietly in the background: less than 5 minutes left. */
fun shouldRefreshAhead(expiresAtMs: Long, nowMs: Long): Boolean = expiresAtMs - nowMs < 300_000L
/** 350 ms right after a command, 700 ms a little later, then 2000 ms. Never more than 2000. Negative input counts as 0. */
fun nextPollDelayMs(sinceCommandMs: Long): Long
/** 2000 * 2^(failures-1), at most 30000. 0 or fewer failures gives 0. */
fun backoffMs(failures: Int): Long
/** While playing: progress + elapsed since it was read, at most [durationMs]; while paused: progress. Never negative. */
fun interpolateProgress(progressMs: Long, readAtMs: Long, nowMs: Long, durationMs: Long, playing: Boolean): Long
/** An answer is stale when a command started or finished while it was being fetched, or one is still running. */
fun isStale(epochBefore: Int, epochAfter: Int, commandsInFlight: Int): Boolean = epochBefore != epochAfter || commandsInFlight > 0
```

Tests (table-driven, one `@Test` each group): `isFresh` just inside and just outside 60 s; `shouldRefreshAhead` at 299 999 and 300 000 ms; `nextPollDelayMs` at 0, 1499, 1500, 3999, 4000, 100000 and at -5; `backoffMs` for 0, 1, 2, 3, 4, 10; `interpolateProgress` playing, paused, past the end of the song, negative elapsed; `isStale` for all four combinations.

---

## 12. Code quality rules (what "written well" means here)

Follow the style already in the repo (long explanatory KDoc, small pure objects, tests next to the rule). Specifically:

### 12.1 Structure

- **Layers, in one direction only:** `SpotifyRules` (pure) → `SpotifyPrefs` / `SpotifyAuth` (storage) → `SpotifyHttp` → `SpotifyApi` → `SpotifyLibrary` → `SpotifyRemote` (state) → `ui/*`. A lower layer never imports a higher one. The UI never calls `SpotifyHttp` or builds a URL.
- One object = one job. A file over about 400 lines is a sign to split it (`ZemerRemote.kt` is 1182 lines; don't repeat that).
- Pure logic goes in files with **no `android.*` imports** so it can be tested on a computer. If a function has more than one `if`, it is a pure function with a test.
- Every public object and function gets a KDoc comment that says **why** and states what it never does (for example "Never throws"). Match the tone of `ZemerRules.kt`.
- Names: `SpotifyThing` for files and objects, verbs for functions, no abbreviations except `id`, `uri`, `ms`.

### 12.2 Kotlin

- `val` over `var`. Immutable `data class`es for state. No `!!` anywhere. `when` over an enum covers every case (no `else` that hides a new case).
- No `runCatching` inside suspend code (it swallows `CancellationException`). Use `try { … } catch (e: CancellationException) { throw e } catch (e: Exception) { … }`.
- Never swallow an error silently: either handle it, or write one fixed log sentence (once, not on every loop).
- No magic numbers: `private const val` with a name and a comment (poll delay, cache size, limits).
- Parse JSON with `optString`/`optJSONArray`/`isNull` (never `getString` on data from the network). Check `isNull` before `optString` for ids (Android returns the text "null").

### 12.3 Coroutines and threads

- One scope per object: `CoroutineScope(SupervisorJob() + Dispatchers.Default)` inside `SpotifyRemote`. No `GlobalScope`, no `runBlocking`, no `Thread.sleep` (use `delay`).
- Network on `Dispatchers.IO` (`withContext`), JSON parsing and filtering on `Dispatchers.Default`, **nothing but drawing on the main thread**.
- Use `ensureActive()` or `isActive` in loops. Rethrow `CancellationException`.
- Guard shared state: `Mutex` for the token refresh, `@Volatile` for simple flags, `ConcurrentHashMap` for caches, `AtomicInteger` for the command counters.

### 12.4 State exposure

- `private val _state = MutableStateFlow(...)`, public `val state: StateFlow<...> = _state`. Change with `_state.update { it.copy(...) }`. Equal states don't re-emit (data class equality), so don't add your own "changed?" checks.
- Keep fast-moving values (position) in **separate** flows from slow ones (title, cover).

### 12.5 Compose (this is what makes it look and feel good)

- Collect a flow **in the smallest composable that needs it** (`collectAsState()` in the progress bar, not in the whole tab).
- Lazy lists always have `key = { it.id }`. Use `LazyVerticalGrid(GridCells.Adaptive(150.dp))` for artists and albums (the same 150 dp width the music home uses) and `LazyColumn` for tracks.
- Don't allocate in composition: `remember(key) { … }` for anything built from state; `derivedStateOf` for values computed from state that change less often than the state.
- State goes **up**, events go **down**: `SpotifyBrowser` owns "which artist/album" state; child composables take values and lambdas.
- Pass plain values and lambdas into children (not the whole `SpotifyState`) so unrelated changes don't redraw them.
- No heavy work in a `@Composable` body. Network and parsing live in `LaunchedEffect` or in the objects above.
- Animations are short and quiet: `Crossfade` 150 ms for covers, no looping animation except the existing `EqBars` while playing. Never animate something that changes every poll.
- Call `AppState.touch()` where the other music screens do (taps), so the idle timer behaves the same.

### 12.6 Look and consistency

- **Reuse the music screens' building blocks** instead of inventing new ones. Open `ui/MusicUi.kt`, `ui/MusicRows.kt`, `ui/MusicHome.kt`, `ui/MusicViews.kt` and find: `MusicIcons` (media icons with spoken labels), `EqBars` (playing bars), `MpBackRow`, `MpSectionLabel`, `mpTime`, `mpWhen`, the album tile in `MusicHome.kt` (`MpAlbumTile`, private: copy its look), and `MusicArtSeed` (a colour scheme from the cover). Several of these take `MusicPlayer.Track` and can't be used directly: **copy their layout** into Spotify versions rather than editing them.
- **Cover-coloured now-playing bar:** if `MusicArtSeed` exposes a function that takes a bitmap and returns a colour scheme (read `ui/MusicArtSeed.kt` and `MusicArtSeedTest`), use it for the Spotify now-playing bar exactly as the main player does, so Spotify looks like the rest of the music player. If its API is tied to `Track`, skip this and use the theme's colours.
- **Material 3 tokens only:** `MaterialTheme.typography` roles (titleMedium, titleSmall, bodyMedium, bodySmall, labelMedium) instead of fixed sizes; `MaterialTheme.shapes` (**small** for Spotify covers, as Spotify's artwork rules require rounded corners and no cropping; medium for tiles); colours from `MaterialTheme.colorScheme`. No hard-coded colours or text sizes. Follow `ui/TextSizing.kt` the way other music screens do (read how `MusicViews.kt` handles text size).
- Touch targets **48 dp** minimum; icons from `MusicIcons` with `contentDescription` (Previous, Play, Pause, Next, Shuffle, Repeat). Contrast 4.5:1 (the cover scheme in `MusicArtSeed` already guarantees it).
- **Every list has four designed states:** loading (placeholders, not a spinner on an empty screen), empty (a plain sentence), error (a sentence and a **Try again** button), and content.
- Landscape tablet first: artists as a grid of 150 dp tiles, albums as a grid, tracks as rows with number, title, time. The now-playing bar stays pinned to the bottom.

### 12.7 Security

- Tokens, codes, verifiers and the state value are never logged, never put in an exception message, never put in a URL except the places the OAuth flow requires.
- HTTPS only (`CleartextRule.requireAllowed`). No WebView for the sign-in: use the external browser (already the plan).
- Check the `state` value on the redirect and the 15-minute limit. One shared `OkHttpClient`; no custom trust managers; never disable certificate checks.
- The redirect intent filter lists the exact scheme **and** host only.

### 12.8 Tests

- Every rule is a pure function with a table-driven test (a list of input → expected rows).
- No network, no sleeping, no real clock in tests (pass time in as a number, as in 11.8).
- Name tests as sentences: `blocksATrackWhenOneArtistIsNotApproved`.
- A bug found later gets a test first.

### 12.9 Self-review before pushing (the agent runs this list)

1. Every file re-read top to bottom; every import exists; every called function exists with that signature.
2. No `!!`, no `GlobalScope`, no `runBlocking`, no `runCatching` in suspend code, no `Thread.sleep`.
3. Nothing on the main thread except UI. No network call in a `@Composable`.
4. Every `Text(` shows something approved or a fixed sentence.
5. Every log line is a fixed sentence (or numbers only in the `SPOTIFY` debug area).
6. No literal web address, no new dependency, no unrelated edit.
7. Lazy lists have keys; images are sized to their slots; placeholders exist.
8. Section 11 targets: nothing slow was added between the tap and the play request.
9. The pull request title is plain words.

---

## 13. Spotify's display rules and our one deliberate exception

Spotify publishes design and branding guidelines and a developer policy. For an app in Development Mode nobody reviews them, but CamDeck is public and follows them where they don't fight the point of the project. What they say (checked December 2026):

- **Show Spotify's logo or icon** whenever Spotify content (names, artwork, playback) is shown. The icon is the short version of the logo, for when there is little room.
- **Artwork stays as Spotify gives it:** not cropped, not overlaid (no play buttons, text or logos on top of the cover), corners rounded slightly. Playback must always show the cover and the metadata (policy: no playback without them).
- Metadata is shown as given (no rewriting the names). Long names are shortened with an ellipsis.
- **Link back to Spotify** wherever Spotify metadata is shown: the link text is **Open Spotify**, **Play on Spotify** or **Listen on Spotify** when the app is installed, and **Get Spotify Free** when it isn't.
- Never present Spotify content as someone else's, and never sell access to it (no ads, no payments).

What we do:

1. **Attribution.** A `SpotifyBrand()` composable in `ui/SpotifyBrowse.kt` shows the Spotify icon next to the tab title and in the now-playing bar. The picture file is **not in the repository yet and the agents can't download it**: the human downloads the Spotify icon from Spotify's logo guidelines and adds it as `app/src/main/res/drawable-nodpi/spotify_icon.png` (GitHub web upload is fine). So the code must not break without it:

```kotlin
@Suppress("DiscouragedApi")
@Composable
internal fun SpotifyBrand(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val id = remember { ctx.resources.getIdentifier("spotify_icon", "drawable", ctx.packageName) }
    if (id != 0) Image(painterResource(id), contentDescription = "Spotify", modifier = modifier.size(20.dp))
    else Text("Spotify", style = MaterialTheme.typography.labelMedium, modifier = modifier)
}
```

   Use it as the code above shows, no tint, no recolouring.
2. **Artwork.** Covers are shown in a square slot with `ContentScale.Fit`, the theme's `shapes.small` corners, **no overlay of any kind on top of a cover** (the play button goes beside or below, never on it; no gradient; no text). Do not tint a cover. A fade-in from the placeholder is fine; no zoom, pan or other motion on the picture itself.
3. **Metadata.** Display names exactly as received. Shorten only with `TextOverflow.Ellipsis` and `maxLines`.
4. **Playback shows cover and metadata:** already required (R2 and Phase 7).
5. **Link back: deliberately not in the player.** Following Spotify's rule would put an **Open Spotify** button on the now-playing bar, which gives anyone at the tablet a way into the full Spotify app and every unapproved song in it. That defeats the purpose of CamDeck's approved list. So in the player the Spotify icon is **not** a link. The only **Open Spotify** / **Get Spotify** buttons are in Settings (behind the PIN), in the guide row 1. If CamDeck ever applies to Spotify for wider access, this is the rule that must be revisited. Put this paragraph in `docs/spotify.md`.

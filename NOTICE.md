# Notices

CamDeck
Copyright CamDeck contributors.
Licensed under the GNU General Public License, version 3 (see `LICENSE`).

Parts of the CD ripper (`app/src/main/java/app/camdeck/rip/ScsiDrive.kt`, `CdRipper.kt` and `Flac.kt`) are adapted from the
Uyatame CD Ripping Tool (UCRT), which is licensed under the GNU General Public License, version 3. The burning commands were
removed, messages were translated to English, and the code was changed to fit CamDeck.

## Libraries

CamDeck uses these published libraries without modifying them:

| Library | License |
|---|---|
| libVLC for Android (VideoLAN), `org.videolan.android:libvlc-all` | LGPL-2.1-or-later |
| AndroidX Media3 ExoPlayer, RTSP and UI | Apache-2.0 |
| AndroidX Jetpack Compose, Activity, Core, Lifecycle, CameraX, ExifInterface | Apache-2.0 |
| Kotlin standard library and kotlinx.coroutines | Apache-2.0 |
| OkHttp (Square), `com.squareup.okhttp3:okhttp` (UniFi Protect) | Apache-2.0 |
| smbj, `com.hierynomus:smbj` (music from network shares) | Apache-2.0 |
| LAME MP3 encoder through the TAndroidLame wrapper, `com.github.naman14:TAndroidLame` (optional Convert to MP3 for the Zemer copy) | LGPL (LAME); see the wrapper's own repository for its terms |
| Google ML Kit image labeling and text recognition, bundled models (optional photo check and English invitation reader) | Google ML Kit terms |

libVLC is dynamically linked as a separate library inside the APK, as published by VideoLAN. Under the LGPL you may replace it with a modified version: change the `libvlc-all` dependency in `app/build.gradle.kts` and rebuild. The complete source of libVLC is available from the VideoLAN project.

The LAME encoder is likewise a separate native library inside the APK, as published through TAndroidLame. To replace it, change the `TAndroidLame` dependency in `app/build.gradle.kts` and rebuild.

## Data sources

| Source | Used for | Terms |
|---|---|---|
| Hebcal.com | Jewish calendar, holidays, parsha, zmanim | Data under CC BY 4.0 |
| Chabad.org | Optional zmanim source | Unofficial use of the public website's service; may change or stop |
| Open-Meteo.com | Weather (optional) | Data under CC BY 4.0 |
| US National Weather Service | Weather (default) | US government public data |
| Google Weather API | Weather (optional, user's own key) | Google's terms |
| OpenAI, Google Gemini, Anthropic, OpenRouter | Optional AI features with the user's own key | Each provider's terms |
| UniFi Protect (the user's own console) | Optional detections and camera stream addresses through its local integration API, with the user's own key | Ubiquiti's terms |
| MusicBrainz | Identifying a CD and its album details (CD ripper) | Used under the MusicBrainz terms of service; its core data is CC0 |
| Cover Art Archive | Album cover pictures (CD ripper) | Used under the Cover Art Archive terms; the pictures belong to their owners |

The sunrise and sunset fallback uses the public-domain US Naval Observatory "Almanac for Computers" algorithm.

The Zemer feature is a remote control for the Zemer app installed on the same tablet. No Zemer code or data is part of CamDeck: it connects to Zemer's own media service and only asks it to play.

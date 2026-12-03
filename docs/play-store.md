# Radioly on Google Play

The Play version is the `play` build flavor of this repo. It's a separate app with id `com.radioly.app`, so it installs beside the GitHub version (`com.sonora.player`).

| | GitHub / radioly.in (`github`) | Google Play (`play`) |
|---|---|---|
| App id | com.sonora.player | com.radioly.app |
| Your music, radio, sky, lyrics, Driving mode, cast, Recap | ✓ | ✓ |
| YouTube Music (InnerTube + NewPipe), sign-in, video artwork | ✓ | none: R8 strips it, and NewPipe isn't in the APK |
| Offline downloads | ✓ | none: the service and its permission are removed |
| Self-updater, REQUEST_INSTALL_PACKAGES | ✓ | none: Play updates it |
| Place mixes (Overpass every few minutes) | on by default | off until the user turns them on |
| Location prompt on Home | straight to Android's dialog | an in-app disclosure first |
| What's new history | full | starts at its own first release |

The switches are `BuildConfig.YOUTUBE`, `SELF_UPDATE` and `PLAY`. Only the Play flavor has these files:
- `app/src/play/AndroidManifest.xml` (removes the permissions and components)
- the `StreamResolver` stub
- its own `res/xml/shortcuts.xml` (its target package differs)

## Build

```powershell
.\gradlew.bat bundlePlayRelease
```

This writes `app/build/outputs/bundle/playRelease/app-play-release.aab`, which is what you upload to Play. For a test APK use `assemblePlayRelease`. For the GitHub release, build `assembleGithubRelease`; it writes `app/build/outputs/apk/github/release/app-github-release.apk`. The GitHub release asset name used by the updater is unchanged.

Before uploading, check the Play bundle has no YouTube code. All of these must be 0: `music.youtube.com`, `youtubei`, `InnerTube`, `googlevideo`, `NewPipe`, `REQUEST_INSTALL`. On 2 Dec 2026 they were all 0.

## Rules for the Play version

- Never mention YouTube, the APK, or "full version" inside the Play app or in its store listing. Never link to the APK from them either. The website offers both versions; the Play app only links to radioly.in/privacy.
- Don't add any download-from-a-website or self-install code paths behind `PLAY`.
- When `versionCode` is bumped for a GitHub release, bump it for Play too. Both share `defaultConfig`.

## Launch checklist

1. **Developer account.** You need a Google Play Console account (US$25 once).
   - A new *personal* account must run a closed test with at least 12 testers for 14 days in a row before it can publish to production.
   - An *organisation* account (it needs a D-U-N-S number) skips that.
2. **Signing.**
   - Turn on Play App Signing and let Google hold the app signing key.
   - Upload with a **separate upload key**; don't use the GitHub release key. Create one with `keytool -genkeypair -v -keystore radioly-upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000`.
   - Point a `play` signing config at it, and back it up with `secrets.properties`.
3. **App content forms in Play Console:**
   - Privacy policy: `https://radioly.in/privacy.html` (the page must be live first).
   - Ads: no ads.
   - App access: everything works without an account.
   - Content rating (IARC questionnaire): a music player that streams internet radio. Answer "yes" to "users can access unrestricted internet content (radio streams)". Expect a Teen or 12+ style rating.
   - Target audience: 13+. Don't choose under-13 age groups; that brings Families policy.
   - News app: no. Government app: no. Financial features: none. Health: none.
   - **Foreground service declaration:** `mediaPlayback`, for music and radio that keep playing with the screen off. Play asks for a short video: start a song, lock the screen, and show it still playing with the notification controls.
   - **Data safety** (see below).
4. **Notification listener (Driving mode turn card).** This is optional and off until the user grants it in Android settings. It reads only navigation notifications, on the phone. Play has no declaration form for it, but reviewers do ask about it sometimes. If a review rejects it, remove `.ui.drive.NavListener` in `app/src/play/AndroidManifest.xml` with `tools:node="remove"`.
5. **Store listing assets:**
   - 512×512 icon
   - 1024×500 feature graphic
   - 2–8 phone screenshots: take them from the Play build, so there's no YouTube UI and nothing like your name or avatar
6. **Testing track:** internal, then closed (the 12 testers for 14 days), then production.
7. **Website:**
   - Once the listing is live, remove the "Coming soon" line under the Play badge in `website/index.html`.
   - Replace the hand-drawn badge with Google's official badge image from https://play.google.com/intl/en_us/badges/, as Google's brand rules require.

## Store listing text

**App name:** Radioly: Music & Radio

**Short description (80 max):** Your music and live radio, with a living sky, synced lyrics and liquid design.

**Full description:**

> Radioly is a music player for the songs on your phone and live radio from around the world, with an interface that moves like water.
>
> LIVE RADIO
> Tens of thousands of stations, by mood, genre or country. Home finds radio for the time of day, Sky Mix tunes in to the weather, and your favourite stations are a tap away.
>
> A SKY THAT'S REALLY OUTSIDE
> Home follows the sun, the clouds and the rain where you are, with the weather and air quality in liquid glass beside it.
>
> YOUR MUSIC, BEAUTIFULLY
> • Synced, karaoke-style lyrics
> • Neon visualizers that move with the beat
> • Smart mix: songs blend into each other like a DJ set
> • Radioly Enhance: 10-band EQ, bass, space, pre-amp, bit-perfect USB DAC output
> • Gapless playback; FLAC, Opus, AAC, MP3 and more
> • Driving mode with big buttons, your speed and a live map
> • Cast to Chromecast, Google TV and DLNA speakers
> • Wave a hand over the phone to skip or pause
> • Always-On clock with lyrics, home-screen widgets, sleep timer
> • Your yearly Recap, worked out on your phone
>
> PRIVATE BY DESIGN
> No accounts, no ads, no analytics. Your library and listening history stay on your phone.

**Category:** Music & Audio. **Tags:** Music player, Radio.

## Data safety answers

On Play's form, data that leaves the device counts as "collected" even when it goes straight from the phone to a third-party service. Radioly has no server of its own.

| Question | Answer |
|---|---|
| Does the app collect or share any of the required user data types? | Yes |
| Is all user data encrypted in transit? | **No**. Many radio streams and casting on the local network use plain HTTP. |
| Can users request that data be deleted? | Yes. Clear the app's storage or uninstall; nothing is stored off the phone. |

**Data types collected** (none are shared, none are used for ads, analytics or personalisation off the device):

| Data type | Collected | Optional? | Processed ephemerally | Purpose |
|---|---|---|---|---|
| Location → Approximate location | Yes | Optional (the user can pick a city instead) | Yes | App functionality (weather, sky, air quality, place mixes) |
| Location → Precise location | Yes | Optional (Driving mode only) | Yes | App functionality (speed, map, routes, traffic) |
| App activity → In-app search history | Yes | Optional | Yes | App functionality (radio station search sent to Radio Browser) |
| App activity → Other actions | Yes | Optional | Yes | App functionality (title and artist of the playing song sent to LRCLIB for lyrics; station play counts sent to Radio Browser) |

Answer **not collected** for these:
- personal info, financial info, health, messages, photos/videos, contacts, calendar, device IDs, crash logs and diagnostics
- audio files: songs are read on the phone and only sent to your own TV or speaker when you cast

Scrobbling to Last.fm or ListenBrainz happens only after the user connects their own account and chooses it. That falls under Play's "user-initiated" exemption for sharing.

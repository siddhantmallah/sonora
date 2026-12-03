# Radioly on F-Droid and IzzyOnDroid

This folder has everything needed to list the GitHub app (`com.sonora.player`) on F-Droid and IzzyOnDroid:

- [`com.sonora.player.yml`](com.sonora.player.yml) — the metadata file for a merge request to [fdroiddata](https://gitlab.com/fdroid/fdroiddata). It passes `fdroid lint` and `fdroid rewritemeta` (fdroidserver 2.4.6).
- [`rfp.md`](rfp.md) — the text for a Request For Packaging, if you'd rather F-Droid's volunteers package it.
- [`izzyondroid.md`](izzyondroid.md) — the inclusion request for IzzyOnDroid.

The store listing (title, descriptions, changelogs, icon and screenshots) lives in [`fastlane/metadata/android/en-US`](../../fastlane/metadata/android/en-US). F-Droid and IzzyOnDroid both read it from the repo.

## The three builds

| Flavor | App id | YouTube Music, downloads | Google Cast | Self-updater | Where |
|---|---|---|---|---|---|
| `github` | com.sonora.player | yes | yes (Play services) | yes | GitHub releases, `Radioly.apk` |
| `fdroid` | com.sonora.player | yes | no, DLNA only | no | F-Droid, IzzyOnDroid |
| `play` | com.radioly.app | no | yes | no | Google Play |

`fdroid` is the GitHub app built only from free software. Google Cast needs Google Play services: its code lives in `app/src/gms` (GitHub and Play) and the F-Droid build gets an empty stand-in from `app/src/fdroid`. Everything else is the same code. Release builds of `fdroid` are unsigned, because F-Droid signs them itself.

```powershell
.\gradlew.bat assembleFdroidRelease
```

The output is `app\build\outputs\apk\fdroid\release\app-fdroid-release-unsigned.apk`.

## What was checked (2026-12-03)

- **No proprietary code in the F-Droid build.** The dependency tree for `fdroidReleaseRuntimeClasspath` has nothing from `com.google.android.gms`, Firebase or `datatransport`. Those came only from `media3-cast`, which is now GitHub and Play only. `fdroid scanner` finds 0 problems in the F-Droid APK. The current GitHub APK has 25, all from Google Cast. MapLibre 13.7, NewPipe Extractor (JitPack, which F-Droid allows), OkHttp, Coil, Haze and Lucide are all free software.
- **No updater.** The F-Droid APK has no `REQUEST_INSTALL_PACKAGES` or update receivers, and never contacts GitHub.
- **No local secrets needed.** A fresh clone builds with no `keystore.properties`, `sonora-release.jks` or `secrets.properties`. Without the TomTom key, Driving mode's live traffic is simply off. The description says so.
- **No Google dependency blob.** `dependenciesInfo { includeInApk = false }` keeps Google's encrypted dependency report out of APKs. The Play bundle still carries it.
- **Fixed versions.** `versionCode` and `versionName` are literals in `app/build.gradle.kts`. `fdroid checkupdates` reads them from the `vX.Y.Z` tags correctly: it found 29 at `v1.7.1`.
- **Anti-features.** Only **NonFreeNet** applies, because of YouTube Music through NewPipe and the optional Spotify and Last.fm imports. **Tracking** doesn't apply: there are no analytics or crash reporters, ListenBrainz is opt-in, and the update check is gone in this build. Weather, radio, lyrics and maps use free or open services.
- **One soft spot.** Fonts other than "Match system" come from Google Fonts through the Play-services font provider (`ui-text-google-fonts`, Apache-2.0, no Google code). Without Play services the app just uses the system font. A reviewer may ask about it. If they do, bundle the five fonts (all OFL) in `app/src/fdroid/res/font` and point `appFontFamily` at them for that flavor.

## `fdroid build` itself

`fdroid build` runs only on Linux. Run it inside your fdroiddata fork, with the metadata file copied to `metadata/`:

```bash
# Any Linux machine with Docker (this PC has WSL Ubuntu, but Docker isn't installed in it yet):
docker run --rm -v "$PWD":/repo registry.gitlab.com/fdroid/fdroidserver:buildserver \
  bash -c "cd /repo && fdroid lint com.sonora.player && fdroid build -v -l com.sonora.player"
```

`-l` builds the latest version entry. The commit in the metadata must exist on GitHub, so the first build has to wait until the release below is tagged and pushed. The equivalent local Gradle build (`assembleFdroidRelease` from a clean checkout) passes. The fdroiddata merge-request pipeline also runs `fdroid build` for you.

## Signing: reproducible builds (chosen in 1.7.3)

1. **F-Droid signs it.** The fallback if the builds stop matching. Nothing to do. F-Droid users get an F-Droid-signed `com.sonora.player`, and switching between it and the GitHub APK means uninstalling first, because Android won't update across signatures.
2. **Reproducible builds, signed by you (what we do).** The F-Droid reviewer asked for this on the first merge request (!60381). Each GitHub release has a release-key-signed `fdroid` APK as `Radioly_fdroid.apk`. F-Droid rebuilds it, checks that the two are identical, and ships your signature. `com.sonora.player.yml` already has:
   ```yaml
   Binaries: https://github.com/siddhantmallah/sonora/releases/download/v%v/Radioly_fdroid.apk
   AllowedAPKSigningKeys: 53b67a105eb7ef0a680a58e360971f8183fa937c61673609a7ccbb89d1d28eb3
   ```
   That fingerprint is the current release key (CN=Sonora), read from the v1.7.1 APK. All three builds can then update over each other. Builds have to match byte for byte. Watch for baseline profiles, R8 and the JDK, and sign with build-tools 34's `apksigner` (see F-Droid's Reproducible Builds page). Expect a few rounds of fixes.

IzzyOnDroid works with either option: it takes the signed APK from GitHub (see [`izzyondroid.md`](izzyondroid.md)).

## Your checklist

1. **Licence.** Done: `LICENSE` is GPL-3.0, and the README states "version 3 or later". Merge this branch so it's on the default branch before submitting.
2. **Release 1.7.2.** Done: tag `v1.7.2` at `9284985b90e13e6b7073706ee8fa6fda51db0644`, with `Radioly.apk` as its only asset. That SHA is already in `com.sonora.player.yml`. From 1.7.2 the updater picks `Radioly.apk` by name, but older installs still take the first `.apk` asset, so always upload `Radioly.apk` first.
3. **Every release:** build `assembleFdroidRelease`, sign `app-fdroid-release-unsigned.apk` with build-tools 34's `apksigner sign --ks sonora-release.jks …`, and attach it as `Radioly_fdroid.apk`. GitHub lists a release's files by name and the updater in 1.7.1 and older takes the first `.apk`, so the free build's name has to sort after `Radioly.apk` (an underscore does; a hyphen doesn't). Before tagging, build the `fdroid` flavor a second time from a clean clone in another folder and check it with `apksigcopier compare Radioly_fdroid.apk --unsigned <clone's unsigned APK>`. The `fdroid` flavor never reads `secrets.properties` (no built-in TomTom key), because F-Droid builds without it; keep any new local-only setting out of that flavor too.
4. **F-Droid.** The first merge request (gitlab.com/fdroid/fdroiddata/-/merge_requests/60381) was closed on 3 Dec 2026 under Quality point 6: the repo is too new. Come back from about 27 Feb 2027, three months after the first commit: update `metadata/com.sonora.player.yml` on the fork's `com.sonora.player` branch from this folder's copy (bump it to the latest release first) and open a new merge request, or ask for !60381 to be reopened. Alternatively, file the RFP in `rfp.md` and let a volunteer do it, which is slower.
5. **IzzyOnDroid.** With a Codeberg account, open an app request at codeberg.org/IzzyOnDroid/repodata with the text in `izzyondroid.md`.
6. **Obtainium.** Nothing to submit: users add `https://github.com/siddhantmallah/sonora`. A README badge for it is optional.

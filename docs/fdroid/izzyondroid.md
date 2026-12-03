# IzzyOnDroid inclusion request

IzzyOnDroid takes the signed APK straight from GitHub releases. Requests go to https://codeberg.org/IzzyOnDroid/repodata/issues (label `app-request`; a Codeberg account is needed). Their policy is at https://izzyondroid.org/docs/general/AppInclusionPolicy/.

## Before filing

- **Give them the free build, not `Radioly.apk`.** The GitHub APK contains Google Cast (Play services, Firebase encoders, Google's transport library). It also checks GitHub for updates by default. IzzyOnDroid's policy says "there should be no proprietary components" and allows self-updaters only as an opt-in with explicit consent. So attach the `fdroid` flavor, signed with your release key, to each release as **`Radioly_fdroid.apk`** (see README.md, checklist step 3), and point them at that file.
- APK size is about 15 MB, under their 30 MB limit.
- The `LICENSE` file and fastlane metadata (short and full description, icon, screenshots) must be on the default branch.
- **Read their AI policy before filing.** Their site currently says vibe-coded apps are rejected and that LLM-generated code is not accepted (documentation is fine). Much of Radioly's code was written with an AI assistant, so this request may well be declined on that ground. F-Droid's inclusion policy has no such rule.

## Request text

**Title:** Radioly (com.sonora.player)

* **App name:** Radioly
* **Package name:** com.sonora.player
* **Source code:** https://github.com/siddhantmallah/sonora
* **License:** GPL-3.0-or-later
* **Releases:** https://github.com/siddhantmallah/sonora/releases (tags `vX.Y.Z`)
* **APK to use:** `Radioly_fdroid.apk` (regex `Radioly_fdroid\.apk`). This is the free-software build: no Google Play services, no self-updater. `Radioly.apk` in the same release is the variant with Google Cast and should be ignored.
* **Signing certificate SHA-256:** 53b67a105eb7ef0a680a58e360971f8183fa937c61673609a7ccbb89d1d28eb3
* **Fastlane metadata:** `fastlane/metadata/android/en-US`
* **Category:** Multimedia / music player, internet radio
* **Anti-features:** NonFreeNet (YouTube Music through NewPipe Extractor; optional Spotify and Last.fm imports)
* **Reproducible build:** the APK comes from `./gradlew assembleFdroidRelease` (unsigned output, then signed with apksigner). A recipe can be provided if you'd like to verify it.

**Description:** Radioly is a music player for the songs on your phone, tens of thousands of internet radio stations (Radio Browser) and YouTube Music (NewPipe Extractor). It has visualizers driven by the audio, synced lyrics from LRCLIB, hi-res and bit-perfect USB DAC output, DLNA casting, widgets and an OpenStreetMap Driving mode. There are no ads, analytics or trackers.

I'm the developer.

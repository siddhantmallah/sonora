# Request For Packaging (F-Droid)

File at https://gitlab.com/fdroid/rfp/-/issues/new only if you're **not** opening the fdroiddata merge request yourself. That MR (see README.md) is faster. Fill in the issue template's fields with the text below.

---

**Title:** Radioly (com.sonora.player)

* **Name:** Radioly
* **Summary:** Music player for your own songs, internet radio and YouTube Music
* **Category:** Local Media Player, Online Media Player, Radio
* **License:** GPL-3.0-or-later
* **Source code:** https://github.com/siddhantmallah/sonora
* **Website:** https://radioly.com
* **Issue tracker:** https://github.com/siddhantmallah/sonora/issues
* **Changelog:** https://github.com/siddhantmallah/sonora/releases
* **Author:** I'm the developer and I'd like it on F-Droid.

**Description**

Radioly plays the music on your phone, tens of thousands of internet radio stations from Radio Browser, and YouTube Music through NewPipe Extractor. It has gapless playback and an overlapping "Smart mix", visualizers driven by the audio, time-synced lyrics from LRCLIB, hi-res and bit-perfect USB DAC output, DLNA casting, widgets and a Driving mode on OpenStreetMap.

**Build notes**

* Gradle flavor **`fdroid`**, in `subdir: app`. It's the GitHub app built only from free software: no Google Cast (Play services) and no self-updater. The `github` and `play` flavors are for other channels.
* Fastlane metadata is in `fastlane/metadata/android/en-US`.
* NewPipe Extractor comes from JitPack (`com.github.TeamNewPipe`). Everything else is from Maven Central or Google's Maven.
* No API keys are needed. Driving mode's live traffic, which needs a TomTom key, is off in builds without one.
* Release tags are `vX.Y.Z`, and versionCode/versionName are literals in `app/build.gradle.kts`.

**Anti-features:** NonFreeNet (YouTube Music; optional Spotify and Last.fm imports). No trackers, ads or analytics.

Draft metadata that passes `fdroid lint` is in the repo at `docs/fdroid/com.sonora.player.yml`.

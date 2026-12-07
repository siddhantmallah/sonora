# Baseline Profile

Radioly ships a Baseline Profile (`app/src/main/baseline-prof.txt`): the classes and methods Android compiles ahead
of time when the app is installed, so the first launches start and scroll as fast as later ones. Play uses it at
install; GitHub and F-Droid installs get it through `androidx.profileinstaller`.

Regenerate it after big UI changes, on an emulator or phone with Android 13 or later, with some music on it and a song
played once (so the journey can open the player):

```
./gradlew -Pradioly.baselineprofile :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.radioly.baselineprofile.BaselineProfileGenerator
```

The profile lands in `tools/baselineprofile/build/outputs/connected_android_test_additional_output/` as
`BaselineProfileGenerator_generate-startup-prof.txt` (the journey counts as startup, so it covers both). It is taken
from the app's `benchmark` build type (release without R8, which only exists with `-Pradioly.baselineprofile`), so it
names Radioly's real classes; R8 rewrites it for the minified release. Keep only Radioly's own lines and the libraries' that are
not already covered, and copy it over `app/src/main/baseline-prof.txt`:

```
grep -E '^[HSPL]*L(com/sonora|androidx/compose|androidx/media3|dev/chrisbanes|coil3|kotlinx/coroutines|okhttp3)' <file> > app/src/main/baseline-prof.txt
```

Timing (cold start, and frames while scrolling, switching tabs and opening the player), with and without it:

```
./gradlew -Pradioly.baselineprofile :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.radioly.baselineprofile.StartupBenchmark
```

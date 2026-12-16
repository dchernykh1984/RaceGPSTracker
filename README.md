# RaceGPSTracker

The rider's Android tracker for the races and rides of the cycling site
([universalbicycle.team](https://universalbicycle.team)). During a ride it:

- records a position a second, with the screen off, through other apps and after the phone went flat;
- sends the newest position, the track and a call for help to the site over any link the phone has --
  a slow or a satellite one included -- and goes on after the ride until the site holds the whole track;
- keeps the ride as a plain file a computer reads without the app.

It knows nothing of gates: the site counts the crossings from the track and writes them into the event's
timing streams, beside the chronometers' marks. Android 7.0 and later, no Google Play services needed;
English, Russian and Kazakh.

## Status

Built by its plan in [`specs/001-rider-tracker/`](specs/001-rider-tracker/): recording, signing in through
the site, sending the track and the newest position, the call for help and the screen. What is still to
prove on phones -- Doze, a satellite link, the oldest Android versions -- is marked "to prove" in its research.

## Building

JDK 17 and the Android SDK (compileSdk 36):

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
./gradlew ktlintCheck detekt lintDebug testDebugUnitTest koverVerify assembleDebug
```

The toolchain is pinned on purpose (see [`CLAUDE.md`](CLAUDE.md)). Dependencies are locked in
`app/gradle.lockfile`; after changing one, run `./gradlew :app:dependencies --write-locks` or the
"Update lockfiles" workflow.

## Releases

release-please keeps a release pull request from the Conventional Commits on `main`; merging it tags the
release, and the "Build and Distribute" workflow attaches a signed APK to it.

## License

MIT, see [LICENSE](LICENSE).

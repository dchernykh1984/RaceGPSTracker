---
name: instrumented-tests
description: Run and debug the instrumented tests (app/src/androidTest) - JDK 17, connectedDebugAndroidTest, targeting one emulator with ANDROID_SERIAL, booting AVDs headless, the three API levels CI runs (24, 29, 34), and reading CI failure logs and artifacts. Use whenever a connected job fails or flakes, or before pushing a change to the UI or to what the phone does in the background.
---

# Instrumented tests

CI runs `connectedDebugAndroidTest` on three emulators (`.github/workflows/instrumented-tests.yml`):
API 24 (Android 7.0, the oldest phones the app runs on, and the public-folder ride file), API 29 (the
first MediaStore path) and API 34 (the newest foreground-service rules). A test that passes on one and
not another is usually an Android version difference, not a flake: say which in the test's name.

## Running locally

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
export ANDROID_SERIAL=emulator-5560          # target ONE device (AGP honours this)
./gradlew :app:connectedDebugAndroidTest --max-workers=10 --parallel \
  -Pandroid.testInstrumentationRunnerArguments.class=com.dchernykh.racegpstracker.MainActivityTest
```

## Managing emulators

Boot an AVD headless and wait for it, then target it by serial:

```bash
EMU=~/Library/Android/sdk/emulator/emulator; ADB=~/Library/Android/sdk/platform-tools/adb
nohup $EMU -avd <name> -no-window -no-snapshot -no-audio -gpu swiftshader_indirect -port 5560 >/tmp/emu.log 2>&1 &
$ADB -s emulator-5560 wait-for-device
until [ "$($ADB -s emulator-5560 shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 5; done
$ADB -s emulator-5560 shell input keyevent 82   # dismiss keyguard
# ... run tests ...
$ADB -s emulator-5560 emu kill                   # clean up only the ones you booted
```

Leave other people's running emulators alone. Recording tests play a ride through the emulator's mock
locations (`adb emu geo fix`, or a GPX file in the emulator's extended controls).

## Reading a CI failure

`gh run view <run-id> --log-failed` shows the failing test names; for the exact line, download the
report artifact (`connected-report-<api>`):

```bash
gh api repos/<owner>/<repo>/actions/runs/<run-id>/artifacts --jq '.artifacts[]|"\(.id)\t\(.name)"'
gh api repos/<owner>/<repo>/actions/artifacts/<id>/zip > r.zip && unzip -q r.zip
```

## Patterns

- Compose state is asynchronous: assert with `waitUntil` on what should appear, not `waitForIdle`.
- Do not use Espresso's keyboard helpers in Compose tests: they wait on Android root-view focus and
  throw on a busy emulator.
- A run can fail on pure GitHub-Actions infra (runner `startup_failure`, jobs stuck `queued`, "adb
  failed with exit code 1" at boot, a Maven download refused). That is not a code bug - re-run. The
  toolchain's rules are in the root `CLAUDE.md`.

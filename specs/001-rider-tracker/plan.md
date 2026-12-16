# Implementation Plan: The rider's tracker -- a phone app that sends a ride's positions and track to the site

**Repository**: RaceGPSTracker, made by the maintainer on 2026-12-14 | **Date**: 2026-12-14 | **Spec**:
[spec.md](spec.md)

**Status**: A plan, made at the maintainer's word of 2026-12-14. Slice 1, the repository's base, built at their
word of the same day; slices 2-5 and the screen built at their word of 2026-12-16 ("we start the implementation").

## Summary

An Android app that does three things and no more: it records a position a second, sends the newest position,
the track and a call for help to the site, and keeps the ride as a file a computer can read without it. A
foreground service records into a Room database first; a sender of its own sends from that database, the newest
position first and then the track's pieces from the earliest the site lacks, over any link the phone has -- a
satellite link the system marks as constrained too --, and goes on after the ride until the site holds it whole.
A phone that went flat or was killed picks the ride up where it was. A call for help goes ahead of everything
until the site has it. The repository is made like ChronometerAndroid's, with Spec Kit. The site's side is
cycling-site `specs/447-online-judge/contracts/tracker-api.md`. Decisions in [research.md](research.md), the
entities in [data-model.md](data-model.md), the ride's file in [contracts/ride-file.md](contracts/ride-file.md),
the proofs in [quickstart.md](quickstart.md).

## Technical Context

**Language/Version**: Kotlin with Jetpack Compose on ChronometerAndroid's pinned toolchain (AGP 8.13, Kotlin
2.2, compileSdk 36, compose 1.8, lifecycle 2.8), minSdk 24 (Android 7.0).

**Primary Dependencies**: AndroidX (Room, WorkManager, Compose) as ChronometerAndroid has them; positions from
the platform's `LocationManager` (GNSS), no Google Play services.

**Storage**: Room for the rides with their keys, their positions, pieces and calls; the ride's file in the phone's
shared Downloads; the installation id in the private preferences; nothing backed up or carried to a new phone.

**Testing**: unit tests under `app/src/test` (the pieces, the exchange's answers, the file, the restart, the
call), instrumented tests under `app/src/androidTest` (the service on an emulator with mock locations) on API 24,
29 and 34 or later -- the old file path, the first MediaStore one and the newest service rules --, field tests by
the maintainer over the satellite link, in several rounds before the first event.

**Target Platform**: Android 7.0 and later; phones without Google Play services too.

**Project Type**: mobile application.

**Performance Goals**: a twelve-hour ride on one charge of a five-year-old phone with the screen off (SC-004); a
minute's piece of about half a kilobyte.

**Constraints**: a position is on the phone's storage before the next is taken (FR-004); sending never slows
recording (FR-007); the app knows nothing of gates (FR-017).

**Scale/Scope**: one rider, one event at a time; 43,200 positions in twelve hours.

## Constitution Check

The repository's constitution is made with it, from ChronometerAndroid's, its principles adapted: positions
only (the app counts nothing), durable first, offline first, nothing stops the recording, the exchange is the
site's contract, three languages, the pinned toolchain, proven by tests and plainly recorded. The plan keeps
each:

| Principle | How the plan keeps it |
| --- | --- |
| Positions only | No gate, no crossing, no place is known to the app (FR-017). |
| Durable first | Room before anything; the file appended after; a send never decides whether a position exists. |
| Offline first | Recording, the file and the help call's storing need no network; sending happens when there is one. |
| Nothing stops the recording | The sender runs apart from the recorder; a failing link only waits. |
| The exchange is a contract | The site's `tracker-api.md`; no field the site does not define. |
| Three languages | Every word in `values`, `values-ru`, `values-kk`. |
| The pinned toolchain | ChronometerAndroid's versions and its Dependabot ignores. |
| Tests, plain history | Each slice names its tests; one-line commits, pull requests, no AI credit. |

## Project Structure

### Documentation

```text
specs/001-rider-tracker/
  spec.md, plan.md, research.md, data-model.md, quickstart.md
  contracts/ride-file.md       the ride's file, which the site reads when an organizer uploads it
```

### Source Code

```text
app/src/main/kotlin/<package>/
  record/RecordingService.kt     the foreground service: location updates, the break flag, the ride's state
  record/Positions.kt            a fix to a position: satellites' time, phone's clock, accuracy, speed, battery, mock
  data/                          Room: Ride, Position, Piece, HelpCall; their DAOs; the settings and the key
  record/Watchdog.kt             WorkManager, every 15 minutes: a ride recording with no position and no service
  record/BootReceiver.kt         the phone's start and the app's update: the service again where it may record, else
                                 sending only, with the notice
  send/Sender.kt                 the exchange loop: newest position, a call, finished, the next piece; answers;
                                 pauses
  send/SendAfterRide.kt          WorkManager, enqueued at Start and End: what is left, until whole
  send/Cutter.kt                 one cutter behind a mutex: pieces cut in a transaction with the ride's next number
  send/HelpSender.kt             the call's own sender, beside a piece in flight; the service for the call alone
  send/HelpWork.kt               the call's fallback: WorkManager, from every press and the phone's start, first run expedited
  net/TrackerClient.kt           the site's operations (keys, exchange, state), HttpURLConnection as ChronometerAndroid
  file/RideFile.kt               the ride's file in Downloads, appended and flushed
  signin/                        the app link; the site's sign-in with PKCE and its `state` (R6); the scanner
                                 screen (CameraX, ZXing core) only once the site draws its code
  ui/                            start, the agreement, recording, sending, help, settings
app/src/main/AndroidManifest.xml the foreground service's types, location and special use; the permissions of R1;
                                 the receivers of the phone's start and of the app's update; the app link (the site
                                 alone; a test site's in the debug build); the constrained satellite network's
                                 meta-data; `allowBackup=false` and `dataExtractionRules` that exclude everything; the
                                 network security configuration with the roots the site's edge may use
app/src/main/res/values*/        three languages
```

**Structure Decision**: one app module, as ChronometerAndroid; packages by what they do.

## The order of work

| # | Slice | Proves | Needs |
| --- | --- | --- | --- |
| 1 | The repository, made like ChronometerAndroid's: agents' guide, skills, hooks, its CI gates (ktlint, detekt, lint, kover, unit and instrumented tests, CodeQL, osv-scan, actionlint, commitizen, pre-commit with the ASCII check, Gradle lockfiles), release-please, Spec Kit with this specification; an app that builds | -- | the repository from the maintainer |
| 2 | Recording: the service, Room, the break flag, the ride's file, picking the ride up after a restart | US1, US3, US5; FR-003..FR-006, FR-012, FR-016, FR-019..FR-021 | -- |
| 3 | Signing in: the app link, another phone's address, the site's sign-in with its `state`; the agreement; the key | FR-001, FR-002 | the site's slice 2 |
| 4 | Sending: pieces, the exchange, the answers, backoff, the constrained network, after the ride | US2; FR-007..FR-011, FR-013, FR-014 | the site's slice 3 |
| 5 | The help button | US4; FR-015 | the site's slice 7 |

Recording comes before signing in: it can be tried on a ride without the site, and the field tests of the
satellite link need slices 2 and 4.

## Complexity Tracking

No violations to justify.

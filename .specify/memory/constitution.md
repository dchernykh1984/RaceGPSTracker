<!--
Sync Impact Report
- Version: none -> 1.0.0 (first constitution, made with the repository from ChronometerAndroid's, its
  principles adapted to the rider's tracker, as specs/001-rider-tracker/plan.md names them).
- Principles: I comes from the tracker's specification (FR-017: the app knows nothing of gates);
  II-IV from its FR-003..FR-012 and ChronometerAndroid's own; V from cycling-site
  specs/447-online-judge/contracts/tracker-api.md; VI-VIII from CLAUDE.md, AGENTS.md and the skills.
- Templates: plan-template.md's "Constitution Check" gate reads these principles; no template
  needed changes.
-->

# RaceGPSTracker Constitution

RaceGPSTracker is the rider's phone tracker for races and rides of the cycling site: it records the
rider's positions, sends the newest of them, the track and a call for help to the site over any link
the phone has, and keeps the ride as a file a computer reads without the app.

## Core Principles

### I. Positions only

The app records positions and sends them; it does not count crossings, laps or places. Gates, crossings
and ranks are the site's and FinishProtocolGeneratorPython's: the app knows nothing of them.

### II. Durable first

Every position is stored in Room before the next is taken; the ride's file and the sending follow and
never decide whether a position exists. A piece of the track, once cut, is the same content every time it
is sent.

### III. Offline first

Recording, the ride's file and the storing of a call for help need no network. Sending happens when a
link is there -- a slow or a satellite one included -- and goes on after the ride until the site holds
the whole track.

### IV. Nothing stops the recording

A failing link, a refused piece or the site's answer never stops the recording; the sender runs apart
from the recorder. A foreground service keeps the recording alive, and a recording the system stopped is
said to the rider at once.

### V. The exchange is a contract

What the app sends and how it reads the answers is cycling-site's
`specs/447-online-judge/contracts/tracker-api.md`; the ride's file is
`specs/001-rider-tracker/contracts/ride-file.md`, which the site reads too. The app sends no field the
site does not define; a change to either is a change for both.

### VI. Three languages

Every string the rider reads exists in English, Russian and Kazakh (`values`, `values-ru`,
`values-kk`).

### VII. The pinned toolchain stays pinned

AGP, Kotlin, compileSdk, Compose and lifecycle stay on the versions `gradle/libs.versions.toml` pins,
ChronometerAndroid's, because detekt and CodeQL gate CI; a dependency that needs the next train is
capped, not bumped.

### VIII. Proven by tests, plainly recorded

A behaviour change ships with unit tests (`app/src/test`) and, for what the rider does on screen or the
phone does in the background, instrumented tests on the Android versions the plan names. Tracked files
are ASCII (Russian and Kazakh live only in the XML string resources). Commits are one-line Conventional
Commits with no trailers and no AI credit; every change goes through a pull request.

## Development Workflow

- A feature gets a specification in `specs/<NNN>-<short-name>/` made with the Spec Kit skills,
  reviewed by the maintainer before implementation; a slice of a plan is built only on the
  maintainer's word.
- `README.md` describes the app as it works today; a change that alters described behaviour updates it
  in the same pull request.

## Governance

This constitution states the principles; `CLAUDE.md`, `AGENTS.md` and the skills they list hold the
detail and are kept consistent with it. The maintainer amends it through a pull request that bumps the
version -- MAJOR for a principle removed or redefined, MINOR for one added or materially expanded, PATCH
for wording -- and updates the Last Amended date.

**Version**: 1.0.0 | **Ratified**: 2026-12-14 | **Last Amended**: 2026-12-14

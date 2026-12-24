# Feature Specification: The rider's tracker -- a phone app that sends a ride's positions and track to the site

**Created**: 2026-12-14

**Status**: Draft. A specification only. The maintainer, 2026-12-14: "we only analyse, clarify and write the
specification now; then a plan, and only then the building. Do not go on to building without my direct word."

**Input**: cycling-site issue [#447](https://github.com/dchernykh1984/cycling-site/issues/447) ("Online judge"),
the maintainer's request of 2026-12-14 and their answers of the same day. The site's part is cycling-site
`specs/447-online-judge/`.

## Decisions taken (the maintainer, 2026-12-14)

- **An Android app**, on the oldest Android the phone chronometer runs on (ChronometerAndroid: API 24, Android
  7.0).
- **The repository is made like ChronometerAndroid's**: its layout, its skills, its hooks, release-please, the
  agents' part -- and Spec Kit as well.
- **The app does three things and no more**: it sends the position, the track and a call for help. It knows
  nothing of gates and counts nothing: "the simpler the mechanism the more reliable; the part that is not there
  does not break".
- **Positions are taken evenly**, the same interval the whole ride.
- **With a thin link** the newest position goes first -- it is small, and it is what a rescue needs --, then the
  track from its earliest piece not sent on to the latest.
- **A phone that went flat** picks up, when it is on again, where it was before.
- **A phone that drowned with its storage alive**: the track's file is taken off it without the app and handed to
  the organizers, who upload it on the site. A rider uploads no file.
- **A button for an emergency**: "I am in trouble and need help now".
- **Riders without an account** are left out at this stage (second round of answers).
- **A position a second.** The disk is dealt with when it fills.
- **A break in the recording is told as a break**, as track files tell it: a position says whether it follows
  the one before or comes after a break, and the site counts nothing across it.
- **The rider starts and ends the recording** with the app's own buttons; a rider who starts it at home is their
  own doing -- the site shows readers a track only from near the start to the finish.
- **The maintainer tests the satellite link themselves**, in several rounds before the first start.

## User Scenarios & Testing

### User Story 1 - A rider starts tracking for their event in a few taps (Priority: P1)

The rider ties the phone to their place in the event, reads who will see where they are and agrees, and starts.
The app says it is recording, in words and in an ongoing notification, and keeps recording with the screen off
and the phone in a pocket.

**Why this priority**: A rider who cannot start it at the start line rides without it.

**Independent Test**: Tie a phone to a rider of an event with timing by tracks on, start, lock the phone and
walk for ten minutes: the app holds a position for every interval of that time.

**Acceptance Scenarios**:

1. **Given** tracking started, **When** the phone is locked, another app is opened, or the system is short of
   memory, **Then** the recording goes on.
2. **Given** location turned off or its permission taken away, **Then** the app says what is wrong and how to
   put it right, at once and in the notification.
3. **Given** the system's settings would stop the app in the background, **Then** the app says so before the
   start and leads to the setting.
4. **Given** a tap on "End" while recording, **Then** the app asks before it ends: "End" stands where "Start"
   did, and a second tap on "Start" or a wet screen must not end the ride unseen.
5. **Given** a tap on "Start" on a day that is not the event's, **Then** the app names the event's day and asks
   whether to record anyway (the maintainer, 2026-12-24): what is recorded then does not count.

---

### User Story 2 - Everything recorded reaches the site, whatever the link (Priority: P1)

Every position is written to the phone's storage first. Whenever a link is there the app sends the newest
position, then what the site lacks of the track in small numbered pieces, earliest first, and tries again after
a growing pause when a request fails. The rider sees how much is recorded, sent and waiting.

**Why this priority**: The maintainer's word: this data must reach the site, all of it.

**Independent Test**: Ride an hour with the network off, then turn on a link throttled to a few kilobits a
second that drops every minute: the site ends with the whole hour, once, and the app says "all sent".

**Acceptance Scenarios**:

1. **Given** no link for hours, **Then** nothing is lost.
2. **Given** a request cut in the middle, **Then** the same piece is sent again and the site holds it once.
3. **Given** a link that carries one small request a minute, **Then** the site learns the rider's newest
   position every minute while the track goes on arriving from its beginning.
4. **Given** the ride ended, **Then** the app goes on sending until the site confirms it holds all of it, and
   says plainly that the app must stay until then.
5. **Given** a satellite link the system marks as constrained, **Then** the app is allowed to use it and sends
   in short bursts.
6. **Given** the site refuses a piece, or keeps it for later -- outside the event's days, timing by tracks off,
   the event closed, no room --, **Then** the app says why and keeps the track; "The site has the whole track"
   is said only when nothing waits, and once all but what waits for the dates to change is there -- a try at home
   before the event -- the app says that the rest is on the site. A piece refused for good, one the app itself made
   wrong, is counted as sent and not told yet.

---

### User Story 3 - A phone that died goes on where it stopped (Priority: P1)

The battery ran out, the phone restarted, or the system killed the app. When the app is opened again it has the
ride as it was -- every position taken before, what was sent and what was not -- and goes on recording and
sending the same ride.

**Why this priority**: On a ride of days it will happen to somebody.

**Independent Test**: Kill the app and cut the phone's power in the middle of a ride and of an upload: after
the restart nothing recorded is missing, nothing is sent twice, and the ride goes on.

**Acceptance Scenarios**:

1. **Given** the app killed or the phone off at any moment, **When** it is back, **Then** at most the position
   being taken is lost.
2. **Given** the phone restarted during a ride, **Then** the app goes on with the ride without the rider having
   to choose anything, or asks once when it cannot tell.

---

### User Story 4 - The rider calls for help (Priority: P1)

A large button, guarded against a touch by chance, sends "I am in trouble and need help now" with the newest
position, ahead of everything else, again and again until the site has it. The app says plainly whether the
call has reached the site, and that it does not replace the emergency service.

**Why this priority**: It may be the one thing a rider needs of the phone.

**Independent Test**: Press it with no link: the app says "not delivered yet" and goes on trying; with the link
back the call is the first thing sent, and the app says "delivered".

**Acceptance Scenarios**:

1. **Given** the button pressed and confirmed, **Then** the call is stored on the phone at once and sent before
   any position or piece.
2. **Given** no link, **Then** the app says the call has not been delivered and names the emergency number.
3. **Given** the call delivered, **Then** the app says so, and when the organizers mark it answered, that too.
4. **Given** a press by chance, **Then** nothing is sent without the confirmation, and a sent call can be
   called off.

---

### User Story 5 - The track is taken off the phone without the app (Priority: P2)

The app keeps the ride in a folder of the phone's storage as a file that other programs read. A phone that will
not start, or an app that will not open, still gives the track: the file is copied off and handed to the
organizers, who upload it on the site.

**Why this priority**: The last way for a track the app could not send.

**Independent Test**: With the app removed from memory, copy the ride's file off the phone by cable: the site
reads it as that rider's track.

**Acceptance Scenarios**:

1. **Given** a ride recorded, **Then** its file is in the folder, whole up to the last position written, at any
   moment the phone is cut off.
2. **Given** the app, **Then** it shares the same file by the system's sharing.

### Edge Cases

- The phone's clock is wrong, or set by the rider: positions carry the satellites' time.
- The system reports a position as mocked.
- Two phones tied to one rider for one event.
- Storage is full.
- The rider's key is taken back on the site in the middle of a ride.
- The rider starts tracking at home hours before the start, or forgets to stop it after the finish.
- An old phone: the lowest Android the app runs on, no satellite link, a weak battery.
- A second event the same day.

## Requirements

### Functional Requirements

- **FR-001**: A phone MUST be tied to its rider through the rider's account on the site, and hold only a key of
  its own that sends that rider's positions, tracks and calls and that the rider can take back on the site --
  nothing else that opens the account; signed in to the account, it holds besides the account's token, which lists
  the rider's entries and gets their keys and nothing else, taken back on the site too. The ways in (the maintainer, 2026-12-14: "it suits; we will put it right by
  what real use shows"): the event's page has a button "Link the phone to the entry" -- on the rider's own phone,
  signed in to the site, one tap opens the app tied to that event; for another phone the page gives the same
  address, which the rider sends to that phone (a messenger) and opens there -- and, once the site draws one (the
  maintainer's decision on its QR library), a code the app scans; and the app has a "Sign in" that signs in to the
  rider's account on the site, with entries or none (the maintainer, 2026-12-20): the app then lists the rider's
  entries in events with timing by tracks itself, takes the one the site picks by itself -- the event today, its days
  in its own zone, else one that ended yesterday with its window still open while no later window has opened, else
  the next by date -- and offers the rest to choose where the site picks none; "Sign out" ends it, the rides
  staying. Nothing is typed but the site's own sign-in.
- **FR-002**: Before the first ride of an event the app MUST say who will see where the rider is and take the
  rider's agreement; without it nothing is sent.
- **FR-003**: Recording MUST go on with the screen off, in a pocket, through other apps, shown by an ongoing
  notification, until the rider stops it or the event's days are over.
- **FR-004**: Every position MUST be on the phone's storage before the next one is taken.
- **FR-005**: Positions MUST be taken once a second the whole ride.
- **FR-006**: A position MUST carry the satellites' time, the phone's own clock, its accuracy, its speed,
  whether the system called it mocked, the battery's level, and whether it follows the position before it or
  comes after a break -- the phone off, the app killed, the recording stopped, the satellites lost.
- **FR-021**: The rider MUST start and end the recording with buttons of the app; nothing is recorded before
  the one or after the other.
- **FR-007**: Sending MUST be apart from recording: a link's absence, slowness or errors never stop or slow the
  recording.
- **FR-008**: The track MUST go in small numbered pieces the site keeps once each; the app MUST send what the
  site says it lacks, earliest first, and hold every piece until the site says it has it.
- **FR-009**: Every exchange MUST begin with the newest position.
- **FR-010**: A failed request MUST be tried again after a pause that grows to a limit, and at once when the
  system says a link is back.
- **FR-011**: The app MUST be allowed to use a constrained satellite network, and send in short bursts there.
- **FR-012**: After the phone was off or the app killed, the app MUST have the ride as it was and go on with
  it.
- **FR-013**: The rider MUST always see: recording or not and why not, positions recorded, sent and waiting,
  when the site last answered, the battery. While a recording has had no position for a minute -- none yet, or the
  satellites lost -- its state MUST say that it looks for them (the maintainer, 2026-12-24). The events that are over, with nothing more to send, MUST be one line
  that opens to their cards, and beside the version the app MUST show the letters the site names this phone by
  (the maintainer, 2026-12-24).
- **FR-014**: After the ride the app MUST go on sending until the site confirms the whole track, and say so.
- **FR-015**: A call for help MUST be confirmed before it is sent, stored at once, sent ahead of everything,
  repeated until the site has it, and shown as delivered or not; the app MUST say it does not replace the
  emergency service. The button MUST stay at the bottom of the screen at any scroll (the maintainer, 2026-12-24):
  a third race's card pushed it off. The calls stand at the top, where the screen goes once one is sent, until a
  day past their event's end or their press, whichever is later.
- **FR-016**: The ride MUST be kept as a file in a folder of the phone's storage that is read without the app,
  whole up to the last position written, in a format the site reads; the app MUST share it too.
- **FR-017**: The app MUST know nothing of the event's gates and count no crossing.
- **FR-018**: The app MUST speak English, Russian and Kazakh.
- **FR-019**: The app MUST run on Android 7.0 (API 24) and later, as ChronometerAndroid does.
- **FR-020**: The app MUST say before the start when the system's settings would stop it in the background, and
  lead to the setting.

### Key Entities

- **Ride**: one rider's tracking of one event on this phone: its positions, its pieces, what the site holds.
- **Position**: place, satellites' time, phone's time, accuracy, speed, mocked or not, battery.
- **Piece**: a numbered run of positions, sent or waiting.
- **Call for help**: a moment, a position, delivered or not, answered or not.
- **Key**: which rider's key this phone holds, for which event.

## Success Criteria

- **SC-001**: A rider starts tracking within a minute of opening the app at the start line.
- **SC-002**: A ten-hour ride with the link there one minute in twenty is whole on the site within ten minutes
  of the link staying up after the finish.
- **SC-003**: Killing the app or cutting the phone's power at any moment loses at most the position being taken.
- **SC-004**: A phone of five years ago records a twelve-hour ride on one charge with the screen off.
- **SC-005**: A rider can say at any moment, from one screen, whether everything is sent.
- **SC-006**: A call for help pressed with a link is on the site within a minute; pressed without one, it is the
  first thing sent when a link appears.
- **SC-007**: The ride's file copied off a phone whose app never opens again gives the site the whole ride.

## Repository (the maintainer, 2026-12-14)

Made like ChronometerAndroid's: Kotlin and its pinned toolchain, the same checks in CI, release-please, the
agents' guide, skills and hooks, one-line commits, pull requests with a review, files in ASCII with Russian and
Kazakh in the resources -- and Spec Kit, with this file as its first feature.

## Assumptions

Each stands until the maintainer confirms it (asked 2026-12-14).

- The app shows the rider nothing the site counted -- no crossings, no places: it only sends.
- iPhone is out of this specification: the satellite link the maintainer names does not serve it yet.
- The site's exchange for positions, pieces and calls is cycling-site's to specify; this app follows it.
- Clients for watches and bike computers come later, as more clients of the same exchange.

# Research: decisions of the plan and their reasons

Statements about Android below are from its documentation as known on 2026-12-14; those marked "to prove" are
checked on phones in the slice that needs them.

## R1. Where positions come from

- **Decision**: the platform's `LocationManager`, the GNSS provider, a fix a second. A fix's `time` is the
  satellites' (UTC) -- on some old chipsets it is 1024 weeks behind (the 2019 week rollover): a fix whose time is
  before the moment the app was built cannot be right and is put right by adding 1024 weeks -- a check that never
  leans on the phone's clock, which may be wrong (the spec's edge case) (to prove on an old phone, not only an
  emulator); `elapsedRealtimeNanos` orders fixes when the clock moves; the mock flag is
  the platform's (`isFromMockProvider` before API 31, `isMock` from it).
- **Permissions**: precise location (`ACCESS_FINE_LOCATION`, asked together with `ACCESS_COARSE_LOCATION`, as
  Android 12 and later need; a rider who grants only the approximate one is told the GNSS provider needs the precise
  one); the foreground service's and, on Android 14 and later, its location type's; notifications on Android 13 and
  later (`POST_NOTIFICATIONS`), which the recording's notification needs; the network's state and the internet; the
  foreground service's special-use type (`FOREGROUND_SERVICE_SPECIAL_USE`, Android 14 and later) and the wake lock
  (`WAKE_LOCK`), as ChronometerAndroid's manifest has them; the request to be let off battery optimisation
  (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, so the app asks it directly, not through the list of every app); the
  phone's start (`RECEIVE_BOOT_COMPLETED`); the camera only once the scanner is built, asked when the rider scans a
  code (R6); the storage
  permission up to Android 9 for the ride's file. Not asked: background location, the phone's state.
- **Why**: no Google Play services needed -- old phones and phones without them --, and the satellites' time is
  what the site counts with. The maintainer: the simpler the mechanism, the more reliable.
- **Weighed**: Google's fused location -- better indoors and on battery, but a dependency the old phones may
  lack, and no promise of a fix a second.

## R2. Recording that survives

- **Decision**: a foreground service of the types location and, where the system has it, special use -- as
  ChronometerAndroid declares its own --, started from the app's screen by "Start"; its notification shows what it
  does. Each fix goes into Room in its own transaction before the next is asked for; the database keeps a rollback
  journal (`JournalMode.TRUNCATE`, set explicitly) with `synchronous=FULL`, so a committed position survives a power
  cut (to prove by cutting a phone's power). Without WAL Android gives the database one connection, the one that
  writes, so the PRAGMA run in the database's open callback is that connection's own. In WAL it would not be sure
  to be: SQLite counts the PRAGMA read-only, Android may run a read-only statement on a reading connection of its
  pool, and the writes would keep the system's WAL setting, NORMAL on recent Android. One position a second makes
  the one connection no bottleneck. Room runs over Android's own SQLite, its framework open helper -- not over a
  bundled SQLite driver, on which Room 2.8.5 sets `synchronous = NORMAL` itself (checked in its bytecode) --, and a
  test reads `PRAGMA synchronous` back as 2 (FULL) inside a write transaction. The
  ride's state (waiting, recording, ended) is in Room. A position that cannot be saved -- the storage full --
  stops the recording with the notice "Storage full", never a crash of the service; the backlog waits for room. Nor
  of the screen: an entry's card that cannot be written then stays as it was, and a tap that writes -- Start, End,
  the agreement, an entry taken, the sign-in -- says that the storage is full and asks to be pressed again.
- **After a kill**: the service asks to be started again (`START_STICKY`). Whether a service started again can
  record is decided by the Android version and by how it was started -- a sticky restart (no intent) or the
  receivers below --, never by waiting for fixes, since Android 11-13 give such a service no positions and say
  nothing, and a missing fix looks like a tunnel: on Android 7-10 it goes to the foreground with the location type
  and records (Android 10 to prove); on 11 and later it goes to the foreground as special use, records nothing, goes
  on sending the backlog and any call, and posts "Recording stopped -- tap to go on". Where even that is refused --
  `ForegroundServiceStartNotAllowedException` on Android 12 and later, whatever the type, unless the app is exempt
  from battery optimisation -- it posts the notice and ends, and the works send (R4). The rider's tap opens the app,
  which stops the service and starts it again from the screen with the location type -- a service started in the
  background does not gain location because the app is now in front --; the first position after carries the break
  flag.
- **After a reboot or an update** -- a flat battery, US3; the app updated mid-ride --: a receiver of the phone's
  start and of the app's own replacement (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`), with a ride recording, starts
  the service by the same rule: recording on Android 7-10 (to prove), sending only from 11. A phone with encrypted
  storage runs it only after its first unlock: a phone that restarts by itself in a pocket records nothing until
  then, said in the app's help.
- **A maker's battery killer**: a periodic work, every 15 minutes, posts the notice when a ride is recording, no
  position came for two minutes and the service is not running. Such makers may defer or block that work too:
  FR-020 holds as far as the phone's maker lets it -- to prove on a Xiaomi, a Huawei and a Samsung phone. To prove
  as well: what a restart gets on Android 7, 10, 11, 13, 14 and the newest.
- **The event's end**: checked every minute by `elapsedRealtime` -- at a fix while fixes come, and by the alarm of R4
  when none come or the service only sends, never by a coroutine's `delay` or a handler's timer, whose clock stops
  while the phone sleeps -- (a service only sending, after a restart, ends its ride too, and so does each run of the
  after-ride work when no service runs), recording stops by itself
  -- an End, with everything End does (R3) -- when the event's end passes as the site gives it (`ends_at`, in the
  key's answer, every exchange's answer and `/tracker/state`), and only an end the site has given since this Start:
  with no answer since, it goes on until the rider stops it, so a postponed or extended event never loses a ride to
  a stale end. The moment is the satellites' time, or, with no fix, the phone's clock set right by its last known
  difference from the satellites' (the contract's rule for `t`) -- not the phone's clock alone, which may be wrong.
  A phone forgotten after the finish stops.
- **The break flag**: the first position after a restart of the service, after "Start" again, or after more than
  60 seconds without a fix, carries "after a break" (the site's contract: bit 1 of `flags`). The site finds no gate
  crossing across a break (cycling-site `crossings.steps`), so a few seconds without the satellites -- a bridge, a
  short tunnel, a forest -- must not be one, or the gate there loses its lap or its finish; a minute's hole, some
  700 m at 40 km/h, is where a straight line across it may cross a gate the rider never passed. The choice is the
  plan's, to prove in the field (quickstart 7).
- **Notifications off** -- the permission denied on Android 13 and later, or the app's notifications or one of its
  channels turned off on any version (`areNotificationsEnabled`, each channel's importance) --: the start screen says
  the recording's and the stall notices need them and leads to the setting; recording goes on without them.
- **Location off or its permission taken away** mid-ride (US1, scenario 2; FR-013): the service listens for the
  GNSS provider turned off and on (`onProviderDisabled`, `onProviderEnabled`) and at once posts "Location is off --
  turn it on", the screen saying the same; recording goes on when it is back, the break flag on its first position.
  A permission taken away kills the app's process (Android does so); every start of the service -- the screen's, a
  sticky restart, a receiver's -- checks the location permission first, and without it records nothing, sends as on
  Android 11 and later, and posts "Location permission taken away -- tap to give it". The watchdog does not see
  these: the service runs.
- **Battery**: when a key is first taken and before each start the app checks whether the system would stop it in the background
  (`isIgnoringBatteryOptimizations`) or holds it back there (`isBackgroundRestricted`, Android 9 and later, which
  stops the works, the watchdog and the restarts) and leads to each setting; it says what a ride of days needs (a
  power bank). The fix rate stays a second (the maintainer: positions evenly). An exchange every 15 s is about
  2,900 in twelve hours, 3-6 MB with their headers on a kept connection, and keeps the cellular radio awake much of
  the time: the field test (SC-004) measures the battery and may lengthen the rate.

## R3. Pieces

- **Decision**: a piece is cut when it is first sent: when at least 60 positions are in no piece -- a minute --,
  the next piece takes the oldest of them, up to 600 on a good link -- not constrained, its last three exchanges
  each answered within two seconds -- and 60 on any other, a minute's piece, as the site asks of a thin link
  (cycling-site research R17).
- **Numbered by the ride**: a ride is the phone's track of one entry in one event, as the site's track is, known by
  the key's answer's `entry` (the registration's id; a member may hold two entries in one event); a new key for an
  entry the phone already rides for joins that ride, the old key replaced. A piece's number counts from 1 for the
  ride, as the site counts a source's pieces a track; two events the same day are two rides, each with its own
  numbers and its own key. The next number is the ride's (`Ride.next_seq`): one cutter, behind a mutex, which the
  service's loop and the works ask, cuts a piece in one Room transaction with that number, so no number is skipped
  or given twice. Its body is built once, at the cut, and stored with the piece as its JSON text, so a piece sent
  again is the same content -- after an update of the app too; the request is gzipped around it each time -- and the site's `conflict` never arises from the app. A piece
  may span a break: the flag marks it.
- **The site's numbers first**: a ride cuts its first piece -- after its first key, a new key, or a database lost
  and the rider signed in again -- only once an answer has come, and sets `next_seq` to the larger of its own and
  one above the highest number that answer's `held`, `refused` and `waiting` name; every answer carries them. The
  ride's first such answer also sets `first_seq` to that `next_seq`, once -- 1 for a ride the site held nothing of, above the site's
  highest after a database lost, whose pieces below it that the site never got are gone with it (R4 says what ends
  the sending then) --, before any cut and before an End with nothing to cut, so a ride of no piece has the empty
  range `first_seq` to `finished_pieces`.
- **At End** the ride is marked ended and the cutter goes on cutting its positions by the link's rule as they are
  sent, the minimum of 60 dropped -- the last few positions are a piece too --; when the last is cut,
  `finished_pieces` is set to its number in the same transaction, and `finished` goes from then. With no position
  waiting at End -- a ride with no fix, or End just after a cut that took them all -- `finished_pieces` is set to
  `next_seq - 1` (0 for a ride of no piece) in End's own transaction -- once an answer since Start has set
  `next_seq` above the site's numbers (R3); before that, `finished` waits for the first answer. A position is saved
  only while its ride is recording, checked in the insert's own transaction, so a fix delivered after End never
  makes a piece after the last.
- **The source**: the first 12 of the installation id's 32 lowercase hex digits -- a random UUID written without
  its dashes, made at the app's first start and kept in the private preferences --, the same string in the pieces and
  the file's first line; the key's request carries the whole 32 as `installation` (the site's contract). A reinstall or a new phone is a new source: nothing of the app is
  restored (R6).
- **Why**: a minute's piece is about half a kilobyte gzipped (cycling-site research R4); on a good link a
  ten-hour backlog is 60 requests, under the site's allowance of requests a key.

## R4. Sending

- **Decision**: the service sends while it runs -- recording, or, after End or with the recording refused, as
  special use with its notice "Sending the ride" -- until the site says `whole`, then stops; for each ride a
  WorkManager unique work, enqueued at Start, is the fallback when the service is not running in the foreground, and
  does nothing while it is. It never leans on WorkManager's backoff (30 s doubling to five hours): each run ends
  with success and enqueues the next with a delay of at most five minutes (`ExistingWorkPolicy.APPEND_OR_REPLACE`,
  chained after the run in progress -- KEEP would drop it while the work runs), while anything is unsent -- the ride's
  pieces and any call of its key --, until the site says `whole` and no call waits; then it stops, as the service
  does. The site's `whole` ends the sending only for an ended ride whose `finished` it has answered `true` since the
  ride's last End and whose answer's `held`, `refused` and `waiting` together name every number from the ride's
  `first_seq` to its own `finished_pieces`: after Start again the site says `finished` and `whole` from the earlier
  word until a piece above it arrives (its contract) -- and goes on saying them when it was too busy to take the new
  word or piece (`later`, `busy`) --, so a recording ride, one with positions not yet cut, or one whose last number
  the answer does not name, sends on whatever `whole` says. A ride cut after its phone's database was lost (R3)
  never hears `whole` when the site lacks numbers below its `first_seq`: its sending ends when the site has answered
  `finished: true` since the ride's last End, and the answer names every number from `first_seq` to
  `finished_pieces` and lacks none above `first_seq - 1`, and the screen says that
  the part cut before the data was lost is not on the site. Pieces waiting as `outside_days` are checked once a day after `whole` by a periodic work of their own while
  the key lives. A 401 counts only for the key the ride holds now: a request sent with a key a new one has since
  replaced (a new key for the same entry, R3) -- the site deletes the old key when it gives the new -- is sent again
  with the new key, and a new key clears `key_gone` and starts the ride's sending again. A 401 for the ride's key
  stops the service's sending and the works for that ride, and its
  recording stops at the last `ends_at` the site gave, whenever it gave it (with none, the rider is told to stop the
  ride by hand); at the phone's start a ride whose key is gone is ended (an End, R3) rather than started again, and the watchdog
  passes it by. A ride whose pieces a 400 blocks stops sending them alone: a service that only sends ends,
  the five-minute chain stops, and an hourly work tries them while the key lives; a service that records goes on
  recording and sending the newest position and calls (constitution IV). A 403 -- the entry rejected -- refuses
  every request of the key before any part is read: the service that records goes on recording and sends neither
  the newest position nor pieces; a service that only sends ends; the hourly work tries them while the key lives.
  A call is the exception: pressed, it is tried at once and keeps its own pace (R7) whatever an earlier 403 said, the
  screen naming the emergency number while the site answers 403 -- an editor may undo the rejection. Each ride sends
  with its own key. Every request carries `Accept-Language` with the app's language, and every body is gzipped (the
  site's contract).
- **An exchange** begins with the newest position (FR-009), then the word `finished` with the last piece's number,
  once every position is cut, until the site answers `finished: true`; then the next piece: the lowest the site
  holds in neither `held` nor `refused`, cut if none is waiting (R3). On a thin link a burst begins with a request
  of the newest position alone. A call for help has a sender of its own (R7), beside a piece in flight.
- **How often**: while recording, an exchange every 15 s on an ordinary link -- the live map's rate (cycling-site
  research R11) --, and the next at once while pieces wait and the site answered; an answer resets the pause. The
  waits are counted by `elapsedRealtime` and checked at each fix while recording -- a coroutine's `delay` or a
  handler's timer counts on a clock that stops while the phone sleeps --; a longer wait, and every wait of a service
  that only sends, by an alarm allowed while idle (`setAndAllowWhileIdle` on `ELAPSED_REALTIME_WAKEUP`, at most
  about once in nine minutes in Doze) -- to prove with the screen off. When
  not recording, a partial wake lock is held while a burst of requests runs, so the phone does not sleep in the
  middle of a slow request.
- **The answers** are applied in Room in one transaction; `ends_at` from each refreshes the ride's:
  - a piece `later` for the whole event -- timing by tracks off, the event closed (deleted, hidden or sent back to
    review: it still takes the calls), the disk full or the track busy --: it waits one minute, doubling to 30;
    meanwhile exchanges carry the newest position and calls only;
  - a piece `later` with `outside_days` -- its own positions outside the event's days, which may yet change --:
    that piece waits an hour and more, and the pieces after it go on; the site counts it settled for `whole` while
    its positions stay outside the dates. After `whole` the app asks `/tracker/state` once a day while it keeps such
    pieces and the key lives: a change of the dates that takes one in makes `whole` false, and it is sent;
  - a piece the site cannot read comes back inside a 200, `refused`, and is never sent again;
  - a 400 answers that request alone (the contract: "sends that request no more"): a piece's request -- the pieces
    stop, none given up, the screen asks to update the app, and a try is made every hour and after an update; the
    newest position's and a call's own requests go on;
  - 401: that key is gone -- pieces stop for that ride, recording goes on until the event's end (R2), the screen
    says so, of a track already whole on the site only until that end;
  - 403: the entry rejected, which an editor may undo -- pieces wait and are tried every hour while the key lives;
    the screen says so;
  - a failed request, 429 or 5xx: it waits 5 s, doubling to 5 minutes; the system's word that a link is back cuts
    the wait.
- **Values the phone lacks** -- a fix with no speed or accuracy, a battery it cannot read -- go as -1, as the site's
  contract reads them.
- **`/tracker/state`** of the ride's key is asked at every Start: the event's end, what the site holds, the calls'
  states.
- **Timeouts**: 10 s to connect and 30 s for the answer on an ordinary link; 30 s and 120 s on a constrained one.
- **The site's certificate**: the app's network security configuration carries the roots of every authority the
  site's edge may pick at a renewal -- Google Trust Services, Let's Encrypt's ISRG roots, which Android 7.0 lacks,
  and SSL.com's, which Cloudflare may use too --, so the oldest phones go on trusting it; checked at each release
  and whenever the site's edge changes.
- **A constrained satellite network**: the manifest's meta-data that lets the app use it, as Android's guide says.
  Every network request the app makes -- the callback behind "a link is back" and the WorkManager works'
  (`setRequiredNetworkRequest`, from Android 9) -- removes `NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED` where the
  system has it, since a request includes it by default and would never see that network. On such a network (no
  `NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED`, or the satellite transport) the sender sends in bursts on one
  connection opened on that `Network` (`Network.openConnection`, since it may not be the app's default one, for the
  sender, the call's own sender and the works -- these through their `getNetwork()` --; to prove) -- the newest
  position and up to five minute's pieces -- then waits a minute: a ten-hour backlog takes about two hours there,
  the service running, the site's threads coming first (cycling-site research R17); SC-002's ten minutes is an
  ordinary link's. To prove in the field (the maintainer's SIM), and that the work runs with no other network.

## R5. The ride's file

- **Decision**: `Downloads/<app>/<event>-<entry>-<date>.track.txt`, appended with each position and synced to the
  storage every ten positions, at a break and at the end, in the format of
  [contracts/ride-file.md](contracts/ride-file.md); through MediaStore from Android 10, inserted without
  `IS_PENDING` so a cable sees it during the ride, through the public folder with the storage permission before it.
  Going on after a stop, the app first ends a line the stop cut -- a line break where the file does not end with one
  --, so the cut line stays a line of its own, which a reader skips. Every minute and at the end the app asks the
  system to scan the file (`MediaScannerConnection.scanFile`), so a cable lists it and copies it whole up to the
  last minute. A cable and a computer read it without the app; the app shares it too.
- **Why**: the spec's US5 -- a phone whose app does not open still gives its ride. A plain line format survives
  a cut at any byte: what is before the last line break is whole. Room is the record (R2); the file loses at most
  its last ten positions to a power cut.
- **To prove** (slice 2): that a cable's copy is whole up to the last minute on Android 7, 9, 10 and the newest.

## R6. Signing in

- **Decision**: the ways of the site's contract -- the event page's button (an app link of the site's own
  address); for another phone, the same address the page gives, sent to that phone (a messenger) and opened there,
  where the app link hands it to the app; and the app's own "Sign in" (the site's sign-in in the browser, PKCE, back
  by the same link). Nothing is typed but the site's own sign-in (the spec, FR-001).
  - **The code to scan**: the site draws none yet -- a QR library is a new dependency of the site, the
    maintainer's decision. Once it does (the same link in a QR code), the app scans it on a screen of its own with
    ZXing's core library and no Play services -- many cameras of Android 7-8 read no QR codes --, and a camera that
    reads them opens the same link; the scanner, CameraX and the camera's permission are built only then.
  - **The verifier**: the app's "Sign in" makes a PKCE verifier and a random `state`, keeps both in Room with their
    moment -- a process killed while the rider signs in in the browser loses neither --, and opens the site's
    sign-in with the challenge, the installation and the `state`, which the site gives back in its return link
    (cycling-site, as this plan's review asked, 2026-12-16). The page's button and another phone's address carry
    no `state`. The app sends the verifier only with a code whose link carries the `state` it keeps -- however
    long the sign-in took: a new account, a password reset by mail --, and no verifier with any other code -- the
    site refuses a code sent with the wrong one, or with one it does not need, and the code is spent on that try.
    One exchange clears the pair, right or wrong, and so does a new "Sign in", which makes a pair of its own. A 400
    -- the code used, too old or refused -- and an answer lost on the way lead the rider back to the page's button
    or the "Sign in": a code is good once, and a key the site made for an answer the phone never got is replaced
    by the next exchange (one key a phone an entry).
  - **Kept**: each key with its ride in Room. Nothing of the app is backed up or carried to a new phone: `allowBackup=false`, as ChronometerAndroid
  has it, and `dataExtractionRules` that exclude everything from cloud backup and device transfer alike.
- **A test site**: its address is set in the debug build, whose manifest names its host in an app-link filter of
  its own; the release's filter names the site alone, so a host that fails verification never fails the site's.
- **The account** (the maintainer, 2026-12-20): the "Sign in" asks the site with `account=1`, so the member gives
  the code on the site's "Allow" whatever entries there are; the code comes back with the `state` and goes, with
  the verifier, to `POST /tracker/accounts` for the account's token (kept with the member's name in the private
  preferences, out of every backup). The app asks `GET /tracker/entries` when it comes to the screen (once a minute
  has passed since the last ask), every five minutes while seen, on the half-minute tick while the site does not answer --
  never out of sight, never two at once: the
  entry the site picks is taken by itself (`POST /tracker/entries/{entry}/key`, its answer kept as a code's is),
  where it picks none the entries not on the phone are offered to choose; those on the phone have their cards
  brought up to date -- the event's name and day, the rider, the bib (the maintainer, 2026-12-24); a 401 signs the app
  out (taken back in
  the cabinet); "Sign out" sends `DELETE /tracker/accounts/current` and forgets the token, the rides and their
  keys staying. A link without the `state` -- the event page's button, another phone's address -- still brings
  one entry's code.
- **To prove first** (slice 3): that a tap on the site's own page and the sign-in's return open the app; the
  site's contract has the fallback.

## R7. The call for help

- **Decision**: a large button held for two seconds, then confirmed; the call is a row in Room at once with its
  own id -- a call that cannot be written there, the storage full, is kept in memory and sent all the same, the
  screen saying so --, and a sender of its own sends it at once, beside a piece in flight.
  - **Which key**: the key of the ride recording, else of the ride whose event is today, else the newest key still
    good, its event not over by more than a day -- later its judges look at no map; with none, the screen says the call
    reaches no one and names the emergency number. So does a call whose
    key the site answers 401 or 403 -- under a 403 the call is still tried at its own pace (R4), as an editor may
    undo the rejection.
  - **Recording or not**: when the service is not running, the press -- the app on screen -- starts it for the call
    alone, as special use where the location permission is not granted: it listens for the satellites from the
    press until a fix under a minute old comes, however long that takes -- a cold start, a gorge, a forest --, each
    newer fix becoming the call's kept place, which the work sends too; it holds a partial wake lock until the site
    says `received` (or answers 403: the call then goes every five minutes, by the alarm, the lock let go), and sends the call in a request of its own with the newest
    position until then; afterwards every five minutes, by an alarm allowed while idle (in Doze as often as Doze
    allows), until it says `answered` -- or, called off, `called_off`: the call settled --, at most until a day after
    the event's end or the press, whichever is later; then the service for the call alone stops. Every press also enqueues a WorkManager work
    for the call -- before Start and after `whole` alike, so a call outlives a killed process and a refused restart,
    and after a reboot it is enqueued again at the phone's start. Its first run is expedited, with
    `OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST` (a spent quota delays it, never drops it); on Android 7-11
    an expedited work runs as a foreground service, so the work gives `getForegroundInfo` the call's notice and a
    type the manifest declares for WorkManager's own service (to prove on 7, 11 and 14). Each later run is a plain
    work with its delay -- WorkManager refuses an expedited work with a delay. It paces itself as the call does
    (every minute until `received`, every five minutes after, each run ending with success and enqueuing the next),
    never WorkManager's own backoff, and sends nothing when the call's service tried the call within the last minute
    (the call's `last_try_at`), so the two never send it twice a minute; a call's requests never follow R4's pause
    for a failed request, and a link that is back sends a call the site has not yet received at once, whatever an
    earlier 403 said, and a received one whose last request, with a newer place, got no answer, before the track's
    pieces: in a gorge the link may be there for seconds. The link is back by the system's word -- a network
    that comes, or a mobile one suspended without signal that has it again (Android 9 and later say so) -- or, where
    the system never called it gone, by the track's first answer after a failure of
    its own or after a call's request that found no link; a call the site itself could not take (429, 5xx) keeps its
    own pace. A work takes no fix -- the app has
    no background location --: it sends the place kept with the call or the newest position in Room, whichever is
    newer. In Doze a plain work waits for the system's
    maintenance window unless the app is let off battery optimisation, which the app therefore asks for when a key
    is first taken (R2) -- to prove with a still phone and the screen off.
  - **Its place**: the newest fix if it is under a minute old, else the one the service takes, else the best the
    phone has. Every request of a call -- the service's and the work's, before `received` and after it -- carries
    the newest place the phone has as `now`, with that fix's own `t`, so a request that reaches the site first with
    an old place, or none, is put right by the fresh fix the service takes. That fix does not wait for the call's
    pace: when the place last sent for the call was older than a minute at the press, or there was none, the first
    newer fix sends the call at once, before `received` and after it alike. The site keeps the newest place a
    call's requests bring, with its time; its mail and pages say how old the place is, and when the mail went with
    no place or one older than a minute at the press, the first newer place sends one more mail with it
    (cycling-site R12, as this plan's review asked, 2026-12-16).
  - **Data**: a call's request is about 1 KB with its headers on a kept connection, about 5 KB with a new TLS
    handshake: sent every minute until `received`, some 60 KB an hour on the satellite SIM; afterwards, and while
    the site answers 403, every five minutes, some 12 KB an hour.
  - **Its moment**: a call's `t` follows the rule of a position's `t` -- the satellites' time, else the phone's
    clock set right by its last known difference from the satellites' --, so the site compares the press with the
    place's `t` on one clock. The phone's own "older than a minute at the press" compares the fix's elapsed-realtime
    moment (`Location.getElapsedRealtimeNanos`) with the press's, never two clocks.
  - The site keeps one call for its id (cycling-site research R12), so a repeat changes nothing.
  - **The screen** says "not delivered yet", "delivered", "answered", and the same of a calling off. It names
    the emergency number from the phone's own list where Android gives it without another permission, else 112,
    and says that the call does not replace it.

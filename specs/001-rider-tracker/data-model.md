# Data model (Room)

## Ride

| Field | Type | Rule |
| --- | --- | --- |
| id | Long | |
| event_id, entry_id | Long, Long | from the key's answer (`event.id`, `rider.entry`): a ride is one entry's |
| key | text | the ride's own key, from the key's answer; a new key for the same entry replaces it and clears `key_gone` (R4) |
| title | text | the event's name in the phone's language |
| ends_at | Long (ms, UTC) | the event's end and margin, from the key's answer, refreshed by every answer, the account's list of entries too |
| rider_name, bib | text | the entry's rider and bib as the key's answer names them: whose entry the agreement is for (FR-002) |
| blocked, blocked_since | none / update / key_gone / entry_rejected, Long | a 400, 401 or 403 on that ride and the moment of its last refusal, kept through a restart for the screen and the hourly tries (the next an hour after it; at once after the app's update for a 400) |
| file_uri | text | the ride's file as MediaStore or the folder named it, so a restart appends to that one, never to a "(1)" copy |
| last_answer_at | Long (ms), null | when the site last answered for this ride, for the screen after a restart (FR-013) |
| ends_known | Boolean | the site gave `ends_at` since this Start: only then does the recording stop by it (R2) |
| state | waiting / recording / ended | waiting: the key taken, not started; Start after End: recording again, `finished_pieces`, `finished_told`, `whole` and `ends_known` cleared |
| next_seq | Int | the next piece's number, from 1; changed only in the transaction that cuts a piece; set to the larger of its own and one above the site's highest before the ride's first cut (R3) |
| first_seq | Int, null | set with `next_seq` by the ride's first answer, before any cut: 1, or above the site's highest after a database lost (R3); the answer's ranges must name every number from it to `finished_pieces` before `whole` ends the sending (R4) |
| started_at, ended_at | Long (ms) | |
| finished_pieces | Int, null | the last piece's number, set when the last position of an ended ride is cut; sent until the site answers `finished: true` |
| finished_told | Boolean | the site answered `finished: true` since the last End |
| whole | Boolean | the site said it holds every piece, and its ranges named every number from `first_seq` to `finished_pieces` (R4) |

## Position

| Field | Type | Rule |
| --- | --- | --- |
| id | Long | |
| ride_id | Long | |
| t, clock | Long (ms) | the satellites' time; the phone's clock |
| lat, lon | Int | millionths of a degree |
| acc, speed, battery | Int | metres; tenths of a metre a second; per cent; -1 where the phone has none |
| flags | Int | bit 0 mocked, bit 1 after a break |
| piece_seq | Int, null | the piece it went into; null until a piece is cut |

## Piece

| Field | Type | Rule |
| --- | --- | --- |
| ride_id, seq | Long, Int | seq from 1 for the ride (`Ride.next_seq`) |
| first_position_id, last_position_id | Long | saved at the cut; never changed |
| body | text | the piece's JSON, built once at the cut: a piece sent again is the same content, after an update too; the exchange gzips the whole request around it each time |
| state | waiting / held / refused / later | from the site's answers |
| code | text | the site's code of a refusal or a later |
| next_try | Long (ms), null | for a later piece |

## HelpCall

| Field | Type | Rule |
| --- | --- | --- |
| id | text | the call's own id |
| ride_id | Long | the ride whose key carries it (R7) |
| t | Long (ms) | when pressed, by the rule of a position's `t` (R7) |
| place_elapsed | Long (ms), null | the kept place's fix moment by `elapsedRealtime`, null for a place from Room: the first fix under a minute old at the press, after an older place or none, sends the call at once (R7) |
| lat, lon, place_t | | where, and that fix's own time (the best fix, R7); every request of the call sends the newest place the phone has |
| called_off | Boolean | the rider's word |
| received, off_received, answered | Boolean | the site's answers |
| last_try_at | Long (ms), null | the last request for it by the service or the work, by `elapsedRealtime` and the clock: the other sender skips a minute after it (R7) |

## SignIn

At most one row: the app's own "Sign in" in progress (R6). A new "Sign in" replaces it; one exchange deletes it,
right or wrong.

| Field | Type | Rule |
| --- | --- | --- |
| verifier | text | the PKCE verifier, sent only with a code whose link carries `state` |
| state | text | random, given to the site's sign-in and back in its return link |
| made_at | Long (ms) | when the "Sign in" began; no limit is read from it (R6) |

## Settings

The site's address (built in; a test site's in the debug build), the installation id (private preferences, out
of backups and transfers), the agreements given (by event), the permissions asked for before (a refusal after one,
the system marking no rationale, is for good: R1), and the account signed in to -- its token and its member's
name, in the same private preferences; none when signed out (R6). The keys are the rides'.

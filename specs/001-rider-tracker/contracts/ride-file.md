# Contract: the ride's file

Written by the tracker app; read by the site when an organizer uploads it for a rider (cycling-site
`specs/447-online-judge/`, research R13), and by a person.

`<event>-<entry>-<date>.track.txt`, UTF-8, a line a position, appended and synced every ten positions; a first line
naming the file:

```text
# ride-track v1 event=1234 entry=5678 source=a1b2c3d4e5f6
1797236340000#43238100#76945000#6#83#71#0#
1797236341000#43238113#76945010#6#83#71#0#
```

- The first line: the format's version, the event's id, the entry's and the phone's source (the first 12 of its
  installation id's 32 lowercase hex digits), as the site's contract names them; a reader ignores a key it does not
  know.
- Fields: the satellites' time in milliseconds since 1970 (UTC), latitude and longitude in millionths of a
  degree, accuracy in metres, speed in tenths of a metre a second, battery in per cent, flags (bit 0 mocked,
  bit 1 after a break), each followed by `#`.
- A line that is not whole -- the phone cut off while writing it -- is skipped by a reader: the app ends it with a
  line break before it goes on, so it stays a line of its own. Accuracy, speed or battery the phone lacked is -1.
- A reader ignores a line beginning with `#` and a field after the seventh.

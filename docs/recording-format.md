# Reading a RuneLite replay

This guide covers the combat and movement rows in **MCCR 0.1, spatial profile 1,
OSRS profile 7**. It is a starting point for a raid analyser, a custom save
format or a converter for a tool such as Blert. The example writes a local
timeline. Mapping it to another tool's encounters and import API is up to that
tool's adapter.

## Try the reader

The [public E4D guide and offline JavaScript reader](https://github.com/embertide-inc/e4d)
include synthetic examples and tests. The [OSRS guide](https://github.com/embertide-inc/e4d/blob/main/OSRS.md)
explains how to read positions and hits.

From the plugin repository, run the [example reader](../examples/read_clip.py)
with Python 3.9 or newer. It uses only the standard library and works offline.
Use a completed recording or clip you have permission to read.

```sh
python3 examples/read_clip.py "my clip.e4d" > timeline.jsonl
python3 examples/read_clip.py --positions "my clip.e4d" > movement.jsonl
python3 -B -m unittest discover -s examples
```

Each output line is a JSON object. The first identifies the example's schema
`osrs-timeline/1`. Later lines keep the input event type, one-based source
`row`, `elapsed_s` and zero-based `scene`. The example flattens selected
payload fields and skips unrelated rows. Multiple samples in one input row
keep their array order and share the same `row`. Check the exit status before
using the output. A damaged recording can produce partial output before a
read error.

Here is an excerpt from a death clip, with an actor first seen on row 9.

```jsonl
{"type":"header","schema":"osrs-timeline/1","cache_revision":225,"clip":{"reason":"death","at_s":1.8,"after_s":5}}
{"type":"presence","row":9,"elapsed_s":0.6,"scene":0,"actor":"actor1","kind":"npc","npc_id":1228}
{"type":"osrs.hit","row":73,"elapsed_s":1.8,"scene":0,"source":"actor1","target":"player","amount":17,"health_ratio":0,"health_scale":99}
{"type":"player.death","row":74,"elapsed_s":1.8,"scene":0,"target":"player"}
{"type":"mccr.capture_end","row":76,"elapsed_s":6.8,"scene":0}
```

To find observed hits on the local player relative to the clip trigger, run
this from the repository root. Negative offsets precede the trigger. For a
full recording, the example measures from the start of the file.

```python
from examples.read_clip import read_clip

events = read_clip("my clip.e4d")
start = next(events).get("clip", {}).get("at_s", 0)
for event in events:
    if event["type"] == "osrs.hit" and event.get("target") == "player":
        print(f"{event['elapsed_s'] - start:+.3f}s", event.get("amount"))
```

The original file may include player names, account identifiers, public chat,
clicks, inventory and bank interfaces. Older files can also contain microphone
audio in `osrs.microphone` rows. The example omits these details and replaces
non-local actor IDs with file-local aliases such as
`actor1`. Its output can still reveal who fought what, when in the session
it happened and, with `--positions`, where they moved. Review it before sharing.
The reader never uploads anything.

## File layout and versions

New RuneLite recordings and saved clips use **E4D version 1** inside gzip.
Inspect the decompressed bytes. The prefix `45 34 44 01` in hexadecimal
identifies the binary container. Treat another version after `E4D` as
unsupported. Existing UTF-8 JSON Lines saves still work, including plain
coordinates, `delta-milli` and Base64 `binary-v1`. The filename alone cannot
tell you which decoder to use. Use a gzip library.
For uploads, the recorder expands E4D into gzip-compressed JSON Lines with
absolute motion coordinates, after applying the chosen sharing permissions.
The local recording stays binary. An uploaded copy can contain a JPEG in an optional gzip extra field. Decoding
the gzip stream leaves only the recording rows. A `.partial` may still be
open. Wait for the save to finish. A RuneLite plugin that requests a clip can
also receive the raw bytes through the
[clip result event](../README.md#getting-the-file-and-share-link).

The first row is a `mccr.header` object. This shortened example shows the
fields that identify how to read it.

```json
{
  "type": "mccr.header",
  "format": "mccr/0.1",
  "profile": "e4d.spatial/1",
  "game": "osrs",
  "osrs": {
    "profile": "e4d.osrs/7",
    "cache_revision": 225,
    "instance": false
  },
  "session": {"id": "osrs-example", "series": "example", "part": 1, "duration": 0},
  "clip": {"reason": "death", "at_s": 1.8, "after_s": 5}
}
```

- Optional `osrs.cache_id` identifies the LIVE graphics at capture. It is the
  first 16 bytes of SHA-256 in lowercase hex over the ordered reference
  tables. Each line starts with `index:version` and appends
  `;archive,signedCRC,version` for each archive. Lines are ASCII, separated
  by LF without a final LF. The recorder reads the 22 tables on its file
  worker before the first flush. Partial and completed files share that
  header. Keep `cache_revision` too. Several patches can share one revision.
  A missing ID must not be replaced with the newest graphics.
- For recovery, refresh `cache-revisions.properties` from reviewed patch
  history. Each line holds the exact ID, its revision and, where known,
  the next patch's first observation in UTC. This last value only rules
  out stale evidence. Recovery also requires an unchanged local reference
  index no newer than the recording, an original filename, matching world
  and client revisions, a final capture end within a minute of the file
  timestamp and no existing pin or asset stamp. Work on a copy only.
- Use the format and profiles for compatibility. The plugin build is in
  `recorder`. The example accepts plain JSON Lines and missing profile labels
  for older files with compatible rows. It rejects unrecognised explicit
  versions and motion encodings. Ignore unknown event types and extra fields.
- `session.id` identifies the file and matches the plugin's `clipId`.
  Full sessions can span several files. Group by `session.series`, order by
  `session.part` and reset all decode state at each file boundary. Each
  part has its own clock. The header's `session.duration` is a placeholder.
- A rolling clip has a `clip` object. `at_s` locates the trigger relative to
  the start of the saved buffer and `after_s` is the requested tail.
  Overlapping triggers can share one file, with the first choosing the title
  and reason. Later events can extend the tail. Loading, a short buffer or
  logging out can change the actual coverage. Use the rows for event timing.
- Reasons include `death`, `drop`, `level`, `pet`, `collection_log`, `kill`
  (boss kill), `pvp_kill`, `clip_key` and `plugin`. A hotkey can also add an
  `osrs.clip_mark` row to a full recording without creating a separate file.
- Each `pvp_kill` has its own clip and sharing route. Its `at_s` is the
  observed player death time. The recorder matches the death against an
  increase in the local server kill counter and doesn't add a player name,
  counter value or chat message to the clip header.

## Raw E4D v1

After the four magic bytes, read frames until EOF. Each frame contains a
one-byte tag, an unsigned body length and exactly that many bytes. All
lengths count bytes. Integers use canonical unsigned LEB128 up to 32 bits,
with ZigZag for signed values. Limit a body and its reconstructed row to
2 MiB each. A length-prefixed JSON field is a byte count followed by that
many UTF-8 bytes. JSON fields contain no literal CR or LF.

| Tag | Body in order |
| --- | --- |
| 0 | One UTF-8 JSON object occupying the entire body |
| 1 | Length-prefixed motion template, then raw sample bytes |
| 2 | Serial increment, elapsed tick increment, signed UTC correction in nanoseconds, then raw sample bytes |
| 5, 6 | Same as 1, 2 with a length-prefixed JSON boat array immediately before the sample bytes |

The first frame must be tag 0 with an OSRS header. Its `osrs` object omits
`motion_xy`. Ordinary events use tag 0. A motion batch with extra sample
fields or unsupported precision also uses tag 0 with **absolute** coordinates.
Tag 0 leaves the binary clock, template and actor dictionary untouched.

A template contains a complete `osrs.motion` row with its string ID, UTC
timestamp, elapsed seconds and other metadata. Its payload has an empty
`samples` array and omits `boats`. A new template replaces the previous
template and clock. Keep the actor dictionary across replacements. For tag
2 or 6 reuse the latest template, increment the previous serial by a positive
amount, and add the elapsed increment to the previous tick count. One tick
is 100,000 ns. Add the elapsed increment in nanoseconds and the signed
correction to the previous UTC time. Reconstruct the [ID and timestamp](#motion-row-ids-and-timestamps)
and divide the tick count by 10,000 for `elapsed_s`. Only the current frame
can supply `boats`.

The remaining body is the [sample stream](#binary-motion-v1) starting at its
count. It has no Base64 wrapper. Reject unknown tags, truncated frames and
trailing sample bytes. A growing file can end partway through a frame. Wait
for the rest before advancing any state. To seek or trim, decode from the
beginning or from a checkpoint containing the full dictionary and clock.

## Timeline and actors

Each remaining row is an event. For example, a shortened input row could be

```json
{"type":"osrs.hit","elapsed_s":1.8,"user_id":"player","payload":{"source":"npc:example#17","target":"player","amount":17,"health_ratio":0,"health_scale":99}}
```

- Read in file order. `elapsed_s` is monotonic time in seconds since this
  file's capture started. Keep equal-time rows in order. `ts` is the UTC
  start time plus that offset. The final `mccr.capture_end.elapsed_s` gives
  the duration. The example requires a complete file, limits expanded data
  to 128 MiB, individual rows to 2 MiB and the file to 250,000 rows.
- `player.position` samples the local player on game ticks while observable.
  Preserve the timestamps when stepping between poses. The RuneLite tick
  counter is present as `payload.tick` on selected rows such as
  `osrs.scene_loaded`, `osrs.game_state` and `osrs.clip_mark`. Dividing elapsed
  time by 0.6 can misplace events during a stall, hop or loading screen.
- `player` is the local actor. A `presence` row associates its `user_id`
  with `payload.kind` and, for an NPC, `npc_id` and sometimes `shown_npc_id`.
  `osrs.npc_variant` updates the displayed ID. Several NPCs can share one
  definition ID. Group events by actor, respecting `mccr.actor_lifecycle`
  transitions (`actor_id`, `state` of `left` or `joined`). Treat IDs as opaque
  and scoped to this recording.
- `mccr.scene` starts a new coordinate space. Reset scene baselines and
  avoid interpolating across that boundary. Keep the motion delta accumulator
  described below. The output `scene` increments at each boundary.

## Combat rows

These fields are inside each input row's `payload`. The recorder observes
the local client. An absent event or actor can be outside tracking range or
excluded by settings. Keep unknown values missing.

| Row | Information for an analyser |
| --- | --- |
| `osrs.fight` | `phase` of `start` or `end` and optional `npc_id` for a configured boss. This is a proximity marker. |
| `osrs.projectile` | `graphic`, optional actor IDs `source` and `target`, and `start_in` and `end_in` in seconds relative to the row. |
| `osrs.hit` | `target`, `amount`, optional `source`, `hitsplat_type` and `hitsplat_remaining` in seconds. Preserve zeroes. Check the type before interpreting a number as damage. A source can be inferred or absent. |
| `osrs.vitals` | Local `hp`, `hp_max`, `prayer`, `prayer_max`, run `energy` in hundredths of a percent and `special` in tenths of a percent, on change. |
| `osrs.boss_hp` | `shown`, `npc_id`, `hp`, `max` and sometimes an `actor` ID from the client's boss bar. |
| `player.near_death` | A low-health observation with `health_remaining`. Repeated warnings are rate limited. |
| `player.death` and `osrs.death` | The local player died, or another recorded actor in `target` died. Use the explicit event even when the lethal hit was missed. |

For `osrs.hit`, local `health_ratio` and `health_scale` hold the current and
base HP. For other actors these can be a fractional bar with unknown absolute
HP. A display bar reading of 3 out of 8 does not establish 3 remaining HP.

## Positions and compact motion

Enable `--positions` to include these rows. Coordinates are tile units with
x east, y north and a separate plane. Instanced scenes use their own map
coordinates. The spatial profile's `coords` uses different axes.

- `player.position` uses `payload.osrs.world_x`, `world_y` and `payload.plane`.
  Actor details such as `animation` and optional `interacting` are under
  `payload.osrs`.
- `osrs.poses` batches the other actors' game-tick tiles in `payload.poses`.
  Each entry starts with `[id, x, y, plane, height, orientation, animation,
  pose_animation, animation_frame, graphic, npc_id]`. Later fields are
  graphic height, client slot, logical height, health ratio, health scale
  and the interacting actor or null.
- `osrs.motion` carries changes observed on client cycles. Decoded entries in
  `payload.samples` use `[id, x, y, plane, orientation, animation,
  animation_frame, pose_animation]`. With `osrs.motion_xy` equal to
  `delta-milli`, start at integer (0, 0) per actor. Add each x and y to
  the previous integers for that actor and divide the totals by 1,000 for
  display. Keep these integers across scene boundaries, actor rejoins and
  the clip trigger. For example, (3200500, 3210500) followed by (125, -250)
  yields (3200.625, 3210.25) tiles. Without the encoding flag, x and y are
  already absolute tile values. Game-tick poses never update this accumulator.

### Binary motion v1

In legacy JSON Lines with `osrs.motion_xy` set to `binary-v1`, motion keeps its JSON
envelope, `elapsed_s`, dimension and any boat data. A string in
`payload.samples` contains standard Base64 without padding. Use a fresh
decoder per file, including a saved clip. Keep it across scene boundaries,
the clip trigger and gzip flushes. Decode in order before cutting or joining
recordings. Existing files need no migration.

Read canonical unsigned LEB128 integers of at most 32 bits. Signed values
use ZigZag, so 0, 1, 2, 3 decode to 0, −1, 1, −2. Reject overflow,
truncated or trailing data, unknown references and duplicate definitions.

1. Read the sample count, at most 16,384.
2. For each sample, read a one-based actor reference. Zero defines the next
   actor. Read the byte length and then 1 to 128 UTF-8 bytes for the ID.
   A file has at most 65,536 binary actor definitions.
3. Each actor starts at (0, 0) with seven zero fields. Read a one-byte mask.
   Bits 0 through 6 represent dx, dy, plane, orientation, animation, frame
   and pose animation. Bit 7 must be clear. For each set bit, in ascending
   order, add the next signed value to the corresponding field.
4. Add the resulting dx and dy to the actor's x and y **even when the mask
   is zero**. Fields and accumulated coordinates are signed 32-bit integers.
   Divide x and y by 1,000 for the decoded sample. A second sample for the
   same actor in this row sees the state left by the first.

In legacy `binary-v1` JSON Lines, a motion row can contain an array when it has
extension fields. Decode that array with the `delta-milli` rule above and
an independent per-actor table. Array rows leave the binary state alone.

### Motion row IDs and timestamps

A binary row with a full string ID and timestamp establishes a clock. The ID
ends in `:r` followed by a positive decimal serial. Use at most 96 bytes of
unescaped printable ASCII for the prefix including `:r`, UTC timestamps with
a four-digit year and elapsed times between zero and 10,800 seconds. Keep
the prefix, serial, UTC timestamp in nanoseconds and the elapsed time rounded
to 10,000 ticks per second. In legacy `binary-v1`, a later row can store integers in `id`
and `ts`. Add `id` to the previous serial. Add the increase in elapsed ticks
times 100,000 plus the signed `ts` correction to the previous timestamp.
Save these updated values for the next binary row.

The serial and correction fit signed 32-bit integers. Use the original prefix
and decimal serial for the ID. UTC timestamps use the shortest exact fraction
of 0, 3, 6 or 9 digits followed by Z. Use integer nanoseconds for this step.
A reader displaying only positions can use `elapsed_s` directly.
Other event types and array fallbacks do not advance this clock.

The [capture code](../src/main/java/gg/embertide/runelite/OsrsCapture.java)
defines the payloads. The [row encoder](../src/main/java/gg/embertide/runelite/RowEncoder.java)
applies motion deltas. The [reader tests](../examples/test_read_clip.py)
generate synthetic files with plain, delta and binary motion.

## Shared clip preview consent

Only the upload copy can carry this request. A gzip FEXTRA subfield named
`ET` carries the scene JPEG. If previews are enabled but the client cannot
draw a still, it uses `EV` with a zero-length payload instead. Both let the
media service queue a silent render after it verifies a shared upload.
Turning previews off omits both fields. Readers can skip the extra field
using XLEN. The compressed recording and its checksum are unchanged.

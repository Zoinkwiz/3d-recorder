# Recorder maintenance notes

Start with [the recording format](recording-format.md) for the on-disk schema.
These notes cover the boundaries where one subsystem depends on another.

## From an event to a clip

`EmbertidePlugin` handles RuneLite events on the client thread. A full session
and the rolling clip buffer can see the same event. Take its timestamp and any
credit decision once, then let each capture map it onto its own time axis.
For example, `PvpKillCredits` allows a short delay between seeing a death and
the local player's kill counter changing. Counting once per open window would
multiply the same kill.

`ClipBuffers` uses one rolling history for short and long saves. The first
event names the clip. Later events can extend
the tail, except credited PvP kills, which have independent windows.
Use the clip marker when seeking to the event. Hops and overlapping events
can extend the wall-clock length.

The rolling capture scans first on the game tick. `SceneSnapshot` shares
immutable terrain bands and object entries across checkpoints and with a
session starting on the same tick. Each scan checks the current object
signatures and ground items. A mutable bridge list belongs to one wrapper.
A later start without a checkpoint scan builds a fresh baseline. Drop the
snapshot on rediscovery, scene changes, hops and stop. The scene identity,
base coordinates, world and dimension also invalidate cached terrain.

`LongClips` keeps each requested start independent of checkpoint rotation.
A checkpoint contains the scene needed to resume decoding. Evict whole
checkpoints under pressure.
`ClipWindow` rebuilds the state at the cut and rebases events on a worker.
Treat its input as immutable because another pending save can still use it.
Check both ends of a PCM block against the selected window. Crossing an
internal checkpoint by itself should never cut a word short.

The sidebar uses the playable history observed on a game tick. Walking live
capture lists from Swing can race a rotation. A world hop pauses rotation
while the file keeps its wall clock. Resume only for the same account.
A full recording can roll to a new part while a manual clip stays available.

## Dense scenes and playback

`ClipMotion` reserves the player's 50 Hz motion and room for boats. It budgets
other actors across the history and carries fractional credit between ticks.
Cap credit after a stall so a quiet period cannot pay for an unbounded burst.
Keep the opening scene and test the local player's tick sequence separately
from the number of samples for other actors.

`OsrsCapture` seeds crews from each boat's own world view after loading a scene.
A bridge can place its deck on plane zero while the displaced ground occupies
slot three. In the viewer, prepare displaced paving before the props that stand
on it. Identify an object by its original definition even if its visible form
changed between spawn and despawn.

`RecordingReader` keeps actor lifetimes separate when a slot is reused.
Scrubbing backwards must find the lifetime at replay time. The clock of a
continuing spot animation survives intermediate motion rows, but a despawn
ends it. Bound the expanded input, individual rows and per-scene allocations
independently. Small compressed inputs can describe a large scene.

## Interface playback

Only the local file reader indexes the recorded screen. `ReplayScreen`
keeps clicks in canvas space, using the size on the click itself or, for
older files, the last widget canvas or camera viewport. The clock for a
click is the frame that finished rendering. Camera moves do not change it.
`ReplayWidgets` looks up the open groups and each component's state at that
time. Whole rows start fresh groups. Mounted groups use their parent's
origin, while children also subtract the parent's scroll. Keep cache access
on the client thread and leave thumbnails and party playback scene-only.

A long clip may start after the last scene reset, so the first enabled tick
after a reset must carry a full interface. Turning off capture writes an
`osrs.interface` row with `closed: true` and closes the previously recorded
groups. A cut after that point must discard stored inventory, layout and
widgets. Turning capture back on starts from a fresh snapshot.

## Rows, disk writes and recovery

`RowNumbers` shares only immutable primitives across ground and actor arrays.
`RowWriter` reuses a byte buffer for compact JSON. Gson supplies the keys,
escaping and separators, and the writer supplies decimal digits for integers.
The queue must own a copy of each frame. Only a synchronous consumer such as
the checkpoint compressor can read the scratch buffer directly.

1. `RowEncoder.encode` stages the actor dictionary, motion fields and row
   clock. Only `kept()` commits them. After a rejected
   row every delta refers to the last accepted state. The file budget counts
   the [expanded samples and timestamps](recording-format.md#raw-e4d-v1).
   A full file and a saved clip each begin with an empty dictionary. The
   long clip history keeps its independent raw checkpoints until the worker
   rebases and encodes the selected window. Party export expands binary
   motion to absolute coordinates so peers can play it with older readers.
2. A file can adopt a packed clip after its header. Transfer the encoder along
   with the chunks so the first live delta includes the buffered part.
   Snapshot pending chunks under the recorder monitor before disk I/O.
3. The file worker serializes drains, recovery, finishing and discard using
   the I/O lock. Advance the confirmed row count only after flushing. A retry
   copies exactly the confirmed frames before appending the pending batch.
   Newline bytes can occur anywhere inside a frame. Stop the retry if the
   confirmed prefix is damaged, since later rows can refer to earlier actors.
   Upload filters leave the motion template, clock and actor references intact.
4. A finished file has a gzip trailer. Publish its final path after the move
   succeeds. Keep that path with the saved item even if the player selects
   a different folder or a file elsewhere has the same name.

## Sound and consent

The recorder saves game sound IDs and volume changes. `ReplaySounds` uses
RuneLite to play effects from the cache. The recorder ignores its own replay
events so they do not feed back into a new clip.

Studio groups local recordings by `source.account`. For both native and
legacy clips, `ClipShare` removes the header's `source` field before hashing
or uploading the copy. Party replays also omit it. Gameplay rows can have
their own `source` fields, which describe events in the scene.

Older files can contain `osrs.microphone` rows. Keep their local file and
existing link badges independent. Playback ignores those rows. `ClipShare`
filters them out of every new upload before hashing, regardless of the
filename or the interface choice. Keep raw file access and link publication
separate.
Party replay has its own restricted row set. Check both sender and reader
when adding a new row type.

## Local checks

Run the Java tests and build with the Java 11 toolchain. The Python example
uses only the standard library.

```sh
./gradlew test jar
(cd examples && python3 -m unittest test_read_clip.py)
```

For the source budget, use Node 20 or newer from the repository root.
The tokenizer is a local development tool and is outside the plugin build.

```sh
npm install --prefix tools --no-save --no-package-lock --ignore-scripts js-tiktoken@1.0.21
node tools/check-tokens.cjs
```

The check encodes each Java file in `src/main/java` separately with
`cl100k_base` and `o200k_base`, including comments and license notices.
It fails if either total exceeds 190,000. That leaves a 10,000 token reserve
below the 200,000 auto-review limit. Keep code in the count. Tests, plain
text resources, examples and documentation are outside this Java source
budget. Keep the version in Gradle, the RuneLite
properties and `MccrSession.VERSION` in sync so a saved file identifies its build.

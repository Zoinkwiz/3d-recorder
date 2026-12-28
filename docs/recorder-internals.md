# Recorder maintenance notes

Start with [the recording format](recording-format.md) for the on-disk schema.
These notes cover the boundaries where one subsystem depends on another.

## From an event to a clip

`EmbertidePlugin` handles RuneLite events on the client thread. A full session
and several clip windows can see the same event. Take its timestamp and any
credit decision once, then let each capture map it onto its own time axis.
For example, `PvpKillCredits` allows a short delay between seeing a death and
the local player's kill counter changing. Counting once per open window would
multiply the same kill.

`ClipBuffers` staggers short windows so at least one can retain the requested
lead-in and continue through the tail. The oldest suitable window can contain
more than the requested history. The first event names the clip and chooses
webhook routes. Later events can extend the tail. Use the clip marker when
seeking to the event. Subtracting the configured lead-in from the file length
gives the wrong time for overlapping windows.

`SceneSnapshot` holds one scene for overlapping short windows. Treat its
terrain bands and object entries as immutable because an earlier clip may
still be compressing them. Recompute bridge coverage on a fresh wrapper.
Each window scans current objects and ground items. An object entry can be
reused only at the same tile with the same signature, including its current
transformation. Each window owns its mutable tracking state and writes a
complete baseline with its own times and IDs.

Short clips run first on the game tick. When a clip finishes its initial
scan or rediscovery, a recording opening on that tick can reuse the same
snapshot. The recording keeps its own object tracking and writes its own
rows. It never retains the cache. Starting a recording on a later tick
without a new clip scan builds a fresh baseline.

Drop the snapshot on rediscovery, scene changes, hops and stop. A change in
scene, base coordinates, world or dimension also invalidates it. Long clip
checkpoints run independently of this cache.

The worker compresses full batches in memory. At the cut, fewer than 64
remaining rows totalling at most 128 KiB of expanded data can enter the file
queue directly. This saves a deflate on the client thread and an inflate on
the file worker. The whole file still goes through gzip. After adoption the
buffer drops its reference to the packed history so each drain can free it.

`LongClips` shares a rolling history across longer saves. A checkpoint contains
the scene needed to resume decoding. Evict whole checkpoints under pressure.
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

## Rows, disk writes and recovery

`RowNumbers` shares only immutable primitives across ground and actor arrays.
`RowWriter` reuses a byte buffer for compact JSON. Gson supplies the keys,
escaping and separators, and the writer supplies decimal digits for integers.
The queue must own a copy of each frame. Only a synchronous consumer such as
the checkpoint compressor can read the scratch buffer directly.

1. `RowEncoder.encode` stages the actor dictionary, motion fields, row clock
   and a possible microphone row. Only `kept()` commits them. After a rejected
   row every delta refers to the last accepted state. The file budget counts
   the [expanded samples and timestamps](recording-format.md#raw-e4d-v1).
   A full file and a saved clip each begin with an empty dictionary. The
   long clip history keeps its independent raw checkpoints until the worker
   rebases and encodes the selected window. Party export expands binary
   motion to absolute coordinates so peers can play it with older readers.
2. A file can adopt a packed clip after its header. Transfer the encoder along
   with the chunks so the first live delta and microphone flag both include
   the buffered part. Snapshot pending chunks and their flag under the same
   monitor before performing disk I/O.
3. The file worker serializes drains, recovery, finishing and discard using
   the I/O lock. Advance the confirmed row count only after flushing. A retry
   copies exactly the confirmed frames before appending the pending batch.
   Newline bytes can occur anywhere inside a frame. Stop the retry if the
   confirmed prefix is damaged, since later rows can refer to earlier actors.
   Screen and voice filters can omit whole JSON frames without modifying
   the motion template, clock or actor references.
4. The first accepted mic packet switches both the partial and final names
   to the `mic-osrs-` prefix. A watcher can retain an open file descriptor
   across a rename. Close the game-only stream and copy its confirmed prefix
   to a fresh file before appending audio. On a failed copy, restore the
   source and row count before trying to remove the replacement.
5. A finished file has a gzip trailer. Publish its final path after the move
   succeeds. Keep that path with the saved item even if the player selects
   a different folder or a file elsewhere has the same name.

Older Studio watchers scan `osrs-` files, including quiet partials. They skip
the new voice files, so automatic discovery and recovery of these files need
a compatible watcher. A filename cannot protect data from someone with the
original file. Keep the upload filters independent of the naming convention.

## Sound and consent

The input worker timestamps microphone blocks. The client thread distributes
them to captures with different start times. Device enumeration must never
open a line. Keep an explicit selection when it disappears so another input
cannot silently take over. Stopping capture drops queued samples.

`VoiceTrack` represents gaps as silence. Skip a damaged packet and keep playing
the scene. `VoicePlayback` tracks the replay clock and discards queued samples
when seeking or switching tracks. Game sound events and voice have separate
controls. For timing regressions, inject impulses of known position, save
through both window implementations and compare decoded sample indices at 1×.
Test hardware latency separately.

`ClipShare` discovers optional content locally. Filter a fresh copy before
hashing it. An unattended upload omits voice, and a remembered interface choice
does not grant voice permission. A returned watch link can reach anyone with
the URL. Keep raw file access, link publication and webhook delivery separate.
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

# 3D Replay Recorder for Old School RuneScape

Record your gameplay as a 3D replay and [watch it in RuneLite](#watch-in-runelite).
Move the camera freely, [save clips](#how-to-make-a-clip) and
[watch together with your RuneLite party](#watch-with-your-runelite-party).
You can also [review game sounds and voice](#game-sounds-and-microphone) in RuneLite
and [send watch links to webhooks](#send-watch-links-to-webhooks).

You can record and watch replays in RuneLite without an Embertide account
or any additional software.

If you'd like to edit a recording, you can open it in
[Embertide Studio](https://embertide.gg/studio/) in your browser.

## How to make a clip

1. Install the plugin and log in. [Always clip](#always-clip) saves your
   deaths by default. **Save clip** is ready even if you turn off all
   automatic triggers. You can save clips without recording the whole session.
2. When something happens, press **Save clip** on the **Record** tab or use
   **Clip that hotkey** if you've set one. The times below the button show
   the available history and how long the clip will continue. Change
   **Seconds before** and **Seconds after** under **Always clip** in the
   plugin settings. Hover over **Save clip** to see your shortcut or
   where to set it. **Buffering** means the recorder is keeping recent
   play in memory while full-session recording is off.
3. Click **Watch replay** in the saved clip's chat message, or find the
   clip under **Recent clips**. Press **Watch** to replay it in
   RuneLite or **Upload** to [share a link](#privacy). The list shows the
   three newest clips and keeps pending decisions visible. Use **Show 4
   earlier** to reveal older clips (the number varies) and **Show fewer**
   to return to the short list.

To hide one clip, choose **… → Remove from list** on **Record** or press
**×** beside it on **Watch**. **Clear** next to **Recent clips** hides
unpinned clips on both tabs, including earlier clips. Pending uploads and
confirmation prompts stay visible. **Restore** brings the cleared clips back.

Clearing keeps your files and share links. To remove a file permanently
instead, choose **… → Delete local…** on its **Record** card. Check the
selected path, then choose **Delete file** or **Keep file**. Shared links
stay active. You can still find a hidden file under
**Watch → Open recording…**. The upload hotkey still targets your newest clip.

## Record a whole session

Press **Start recording** on the **Record** tab. The panel asks once whether
to record every time you log in. This stays off until you choose it. The tab
shows how long you've been recording. With **Show a recording light** on, a
small red light and REC appear on the game screen. Hold Alt to drag the light.

During a recording, **Clip that hotkey** marks the last 30 seconds. The
light says CLIPPED and Studio puts that clip first. Change **Session marker (s)** to adjust how much play it marks. When the clip buffer is active,
the hotkey and **Save clip** also save a separate clip using the before and
after times above.

Press **Stop** or log out to finish. Pressing **Start recording** again
while still logged in continues the same recording. Set **Start or stop
hotkey** to do this without opening the panel. **This session** lists the
parts by the time they began. Choose **Watch** on a finished part to replay it.

The plugin splits long sessions into several files. If you hop worlds or
reconnect within five minutes of losing your connection, the plugin starts
a new file in the same recording. Logging out ends it.

## Game sounds and microphone

**Record game effects** is on by default. The file saves the game's
sound effect IDs, their timing and your volume settings. Turn the setting
off to leave these out. On the **Watch** tab, tick **Play game effects**
to hear them alongside your recorded voice. This works with older clips
that include sound events too.

RuneLite plays the effects from the current game cache. Their start times
follow replay speed, but each effect plays at its usual speed. Check the
current master and sound effect volumes if the replay is silent. Distant
effects use the recorded player's position for range. Volume and distance
can sound different from the original game. Music, desktop audio and other
apps aren't captured.

Open **Record → Audio settings** to choose an input or use **System default**.
**Refresh** looks for new devices. Your choice stays on this computer.
If two inputs have identical device descriptions, set the one you want
as the system default.

Before recording, press **Test mic (3 s)** and confirm. Speak when the
panel prompts you. The meter should move as you speak. The plugin plays
your voice back once and discards the test. You can do this even with
**Record microphone** off. Mic capture in recordings and clips pauses
for the test. Press **Stop test** or leave the tab to cancel.

After playback, hover over the test result for advice on silence, quiet
audio or possible distortion. **Mic level OK** checks volume only.
For a comparison, use the same microphone and headphones in another
recording app, then listen to a clip at 1× with voice at 100% and game
effects off. The test plays the same 16 kHz mono input used for clips.

**Record microphone** is off by default. Turn it on to save your chosen
input inside local `.e4d` recordings and clips. Allow RuneLite to use
the microphone if your system asks. Get permission from anyone nearby
whose voice might be picked up.

**Always clip keeps listening between clips**, even after you stop a full
recording. Death clips are on by default. A **MIC** light stays visible
while the microphone is running, even if you hide the recording light.
Turn off **Record microphone** to stop listening. Logging out or hopping
also stops the input. The Record tab shows the live level in dB relative
to full scale. **Mic · quiet** means the input is connected and very
quiet. **Mic on standby** means the setting is on and the plugin is
waiting for a recording or clip buffer.

If the mic disconnects, gameplay recording continues. The plugin retries
the chosen input automatically. A named device never falls back to the
system default. If access is denied, check system permissions, then turn
**Record microphone** off and on. A saved file marked **MIC** contains
mic samples, which may include silence.

Open the file on the **Watch** tab in RuneLite. Voice follows the replay
when you pause, seek, loop or change speed. Speed also changes the pitch.
Use **Game** and **Voice** to adjust their levels separately. Select
**Mute recorded voice** to listen to game effects alone. Gaps in
microphone capture stay silent.

If your voice sounds late, move **Sync** left. For example, try −100 ms
for a Bluetooth microphone with a noticeable delay. Positive values
move voice later. **Reset audio** restores both levels to 100% and sync
to 0 ms without changing the mute or game effects checkboxes. These
Watch controls affect your current review session only.

To apply a correction to new recordings and clip buffers, set **Mic
shift (ms)** under **Record → Audio settings**. You can shift voice up to one
second either way. The adjustment is part of the file and applies on
the website too if you include voice. A buffer already running keeps
its previous setting. Use 0 to remove the adjustment for new files.

The track uses 16 kHz mono audio and adds up to about 2 MiB per minute
to the compressed file. Anyone who receives the original file can hear it.

New recordings with voice start with `mic-osrs-`. Older versions of Studio
skip these files when scanning for recordings and recovering interrupted
sessions. Keep the prefix. Opening the original manually in an older Studio
can include voice in account backups. This naming change does not protect
files you saved previously.

To hear your microphone on the website, press **Upload** on a saved clip
and tick **Include microphone audio**. The box appears only on clips with
a microphone track and starts unchecked every time. Anyone with the link
can hear the audio, including people who get the link from a webhook or
another plugin. Get permission before sharing other people's voices.

The choice applies to that upload only. **Remember choice** saves only
your interface setting. Automatic uploads without confirmation and
party replays always leave out your microphone. To choose for each
automatic upload, turn on **Always ask before uploading**. For a clip
with a local mic track, the panel shows **Link includes voice** or
**Link excludes voice** after upload.

## Boss fights

List your bosses under **Boss fights** in the plugin's settings, by name and
separated by commas (for example Zulrah, Vorkath). Each fight with one of them
is marked in the recording, from when it comes near until 30 seconds after it
is gone, so Studio can jump straight to it.

Tick **Record only these fights** to record nothing else: each attempt is its
own recording, named after the boss, and stops after 30 minutes at most. The
side panel says when it is waiting for one of your bosses.

## Watch in RuneLite

On the **Watch** tab, press **Open recording…** to search by title, date or
file name. Filter the list to see just clips or full recordings. You can also
press **Watch** beside a saved clip or finished part on the **Record** tab.

Every saved clip gets its own underlined **Watch replay** action in chat
when **Always clip → Tell me in chat** is on. It opens that local clip in
the floating window, even if you saved another clip since. Manual clips,
automatic clips and clips requested by another plugin all work the same
way. Watching from chat requires no upload. Deleting the local file or
disabling the plugin clears its chat action.

Pin one file to the top of **Recent clips** on both tabs. Pinning a different
file replaces the shortcut. Unpinning keeps the original file. The pin stays
on this computer and never uploads a recording.

Playback controls appear once a recording loads. Hover over its title for the
file name. When you're logged in, the replay starts in a floating window
wherever you are. Its camera follows the recorded player and moves independently
of your game camera. Click **Camera controls** to show or hide the gestures.

- Shift-drag to centre the subject. Release Shift, then drag to orbit it.
  Scroll to zoom.
  **Reset view** or a double middle-click resets the camera.
- Drag the title bar to move the window, or drag its bottom-right corner to
  resize it. Alt-drag also moves the window.
- Pause or resume with the button below the scene. Click or drag the
  timeline to pause at a moment. The **Watch** tab also has speed, loop
  and restart controls.
- Press **×** on the window or **Close** on the **Watch** tab. **Show window**
  resumes the same recording where you left off.

The window draws the recorded player's floor, nearby actors and scenery,
and Sailing boats when the recording includes their deck and motion data.
Local replays also show recorded projectiles, ground effects, dropped
items and sky colours. These extra records stay out of party clips.
Scenery that changes appearance keeps its original footprint when available.
When the file includes a matching projectile, spell impacts such as Ice
Barrage and powered staff splashes follow its recorded arrival time.
Foreground scenery fades when it would hide the recorded player.

When several people or NPCs stop on a tile, the window shows the one with
the lowest recorded client slot. It uses the nearest to the camera when a
slot is missing. Walkers and the recorded player stay visible.

The viewer prepares nearby scenery ahead of teleports. Jumping directly
to a new area can briefly show **Loading scene…** while the floor loads.
The window limits how much it draws in busy areas. For more camera options,
you can [edit the recording in your browser](#edit-in-your-browser-optional).

A recording saves the ground as you saw it. If one holds the floor only near
where you walked, or no floor at all, the panel says which.

### Review a death or capture clean footage

Death clips open three recorded ticks before the last nearby damaging
hit to your character, or before the death itself when the hit is missing.
Other clips start at the beginning. Use **Review death** on the **Watch**
tab to play that lead-up again, or **Restart** to see the whole clip.

- **-1 tick** and **+1 tick** pause and move to the previous or next
  recorded game tick. For older recordings without enough tick samples,
  each step moves 0.6 seconds.
- **Hits and prayers** shows game hitsplats, health bars and prayer icons
  above characters in a local replay. It works without recording the interface.
  Hitsplats use the game cache and the recorded tint and max hit settings.
  Missing sprites fall back to numbers, coloured bars and prayer names.
  The panel shows incoming damage and your recorded HP when available.
  The Prison of Raeun jump charge uses a yellow meter. This option is off
  by default and unavailable for party replays. The numbers come from the saved file.
- **Show game interface** shows recorded windows and side tabs, including
  inventory and bank items. **Show clicks** marks where you clicked on the
  original game screen. The marks stay at those screen positions if you turn
  the replay camera. Each option appears on **Watch** only when a local file
  has the corresponding data. Both start on and can be switched off separately.
  The switches change only what you see during playback.
- **Hide replay controls** hides the floating window's title, controls, notices,
  combat labels, recorded interface and click marks. The camera gestures still
  work. Alt-drag the scene to move it. Double-click the scene or untick
  **Hide replay controls** to bring the controls back.

### Watch with your RuneLite party

1. Join the same RuneLite party. Use matching recorder builds so the host
   and guests can tell when someone starts or stops following.
2. In **Record**, open **…** (More actions) beside a saved clip or finished part
   and choose **Share with party**. For longer sessions share one part at a
   time. Check the number of other party members and press **Send invitation**.
   The host's floating window opens paused at the start. Keep it open while
   sharing.
3. Guests get an on-screen alert and, with **Tell me in chat** on, a local
   chat message naming the host. In the Embertide panel, guests choose
   **Watch replay** to scrub through the clip on their own or
   **Watch together** to follow the host's play, pause, seek, speed and
   loop controls. Everyone can pan, rotate and zoom
   independently. Using a playback control breaks away from the host.
   **Follow host** brings you back to the host's current position.

The host sends playback updates only while someone follows. One update
serves the whole party every two seconds during playback or every six
seconds while paused. Scrubbing sends up to five updates per second,
including the final position.

Invitations cover the whole party at the time you confirm. Only members
still present can request the clip. To include someone who joined later,
**Stop sharing** and invite the party again. Leaving the party or closing
the host's window also ends sharing. The size limit is 32 MiB per file.

## What the plugin shows in game

The floating window plays saved recordings. It shows the recorded figures,
effects such as level-up fireworks, scenery and ground. For local recordings,
it draws recorded interface panels with sprites and item icons from RuneLite.
Older files with only the side tab and item slots use a simple inventory or
equipment grid. The floating window leaves out chat, the minimap picture,
3D interface models and the separate boss health panel. Party replays and
thumbnails omit the interface and clicks. The plugin adds no information
about live players or NPCs. For older recordings that missed scenery under
bridges, the viewer can fill gaps from the local map when the game revision
matches the recording. This applies only outside instances.

## What is recorded

- Where you and the NPCs and players around you move, what they look like
  and what they do: animations, projectiles, hits and deaths.
- The prayer and skull icons over heads, and the health bar the game shows
  at the top of the screen.
- [Game sound effects and volume settings](#game-sounds-and-microphone)
  by default, and microphone audio if you turn it on.
- The scenery and ground items in the area the game has loaded, and when
  they change.
- The ground of the area the game has loaded, with its colours, shapes and
  heights as the game draws them, and the ground around you for the block view.
- On a Sailing boat, the boat itself as it moves and turns: its deck, its
  objects and what they are doing, and its crew.
- Your camera, so a clip can start from the view you had.
- Your levels, XP, hitpoints, prayer, run energy and special attack.
- Your loot, with Grand Exchange prices, and milestone messages from the
  game: kill counts, personal bests, pets, collection log slots, clues,
  combat and Slayer tasks, quests and diaries. Only the kind of milestone and
  its numbers or names are kept, not the message.
- What NPCs say overhead, and your own public chat.

Other players are recorded as unnamed figures, "Adventurer 1", "Adventurer 2"
and so on. The plugin looks at their names only while you play, to keep each
one's number the same and to tell your own chat from theirs. It never records
their names, combat levels or chat, and never reads private, clan or friends
chat. It reads your bank only with Record the game interface on (below), and it
doesn't play for you.

You can turn off NPCs, other players, overhead text, your chat, and drops and
milestones in the plugin's settings.

**Record the game interface** is off until you turn it on. With it on, the
plugin also saves the following parts of your interface. Studio can use
all of them. The floating window shows the panels described above.

- Your inventory and the items you wear.
- Your active prayers and your spellbook.
- How your interface is laid out: fixed or resizable, which side tab is open,
  and the minimap zoom.
- The chatbox's game messages, NPC dialogue and examine text, and your own
  public chat if you record it.
- Every interface you have open, your bank included: shops, dialogues, skill
  menus and the rest, as the game lays them out.

Even with it on, other players' names and chat and private, clan and friends
chat are never recorded. Friends, ignore, chat channel, clan, trade, duel,
group and party screens keep their layout without any text; anywhere else
another player's name is replaced by their "Adventurer" number or left out,
and your own name reads "You". What you type, the bank PIN screen and the
login and welcome screens are never recorded.

**Record your clicks** is off until you turn it on. With it on, the plugin
also records each menu option you choose (like Chop down Tree), where you
clicked on the game screen, the tile you clicked or walked to, and the game
tick, so the floating window and Studio can show your clicks.
It never records what you type, never names another player (a click on one
points at their unnamed figure), leaves out what you click in the chatbox,
private chat and social screens, and records nothing while the bank PIN is
open.

## Always clip

**Always clip** can save your deaths, drops worth at least an amount you
choose, level-ups, pets, collection log slots, boss kills and PvP kills. Only deaths
are on by default. Any active trigger or **Allow clips from other plugins**
also keeps **Save clip** and **Clip that hotkey** ready.

For **manual clips only**, turn off the triggers and plugin requests.
**Manual clip buffer** is on by default. You can turn it off under
**Always clip** or on the **Record** tab when no triggers are active.
Turning off both manual buffering and all triggers stops buffering and
finishes any clip in progress. If **Record microphone** is on, the buffer keeps listening
between clips. Turn off **Record microphone** to capture gameplay alone.

The buffer keeps recent play in memory using your recording settings. It
starts collecting play when enabled and writes a clip only when requested
or triggered. **Seconds before** and **Seconds after** default to 20 and
5 seconds. Choose 5 to 600 seconds (10 minutes) before the event and 2 to
30 seconds after. **Session marker (s)** marks a moment in a full recording.

The time under **Save clip** shows how much recent play you can save.
Hover over it to see the requested time. **Buffer** shows progress toward
the longest enabled clip. Increasing the duration keeps the play already
in memory. If another event happens during the tail, the first event
names the clip and the tail extends to include both. Credited PvP kills
always get their own clip.

In busy scenes, clips keep tracking your movement every client tick
and spread extra updates for nearby actors across ticks. Replays
interpolate between updates. If a crowded scene or microphone audio
fills the buffer early, the oldest play drops out first. The saved
clip shows its actual duration. The 32 MiB party limit still applies.

Studio opens the file like any recording. Turn off **Tell me in chat**
to hide the saved file message. On the **Record** tab, open **REC, chat and clicks**
for help finding the settings for chat notifications, the light and saved clicks.

After a world hop on the same account, you can save a clip that includes play
from both worlds. The **Seconds before** and **Seconds after** timers pause
during the hop, within the recording limits. Logging out or losing
connection clears the buffer and finishes any clip already being saved.

Drops, pets, collection log slots and boss kills come from the drops and
milestones the plugin records, so they need **Record drops and milestones** on.

### PvP kills

Tick **Always clip → PvP kills** to save up to five minutes of play before
each credited kill, plus **Seconds after**. This works on its own, even
with **Record drops and milestones** off. **Seconds before** still applies
to your manual clips and other triggers. Soon after login, only the play
already in memory is available.

In the Wilderness and on PvP worlds, the plugin checks for another
player's death in your loaded scene and an increase in your own server
kill count within a few game ticks. When several players die together,
the recorder prefers your target's death time. A hit, an assist or
dropped loot alone won't trigger a save. A kill can be missed if you
leave the scene before credit arrives or the game doesn't update your
count. Minigame scores such as Last Man Standing aren't used. You can
always press **Save clip**.

The title is **PvP kill**. The trigger uses neither chat nor the opponent's
name. The usual recording settings and upload choices apply, including
**Upload every clip**. Select **PvP kills** separately for each webhook
that should receive these links.

### Clips from Dink

1. Configure the gameplay notifications you want in Dink. In the recorder,
   turn on **Always clip → Clip Dink notifications**. The recorder listens
   for Dink events while you are logged in. No relay or file access is needed.
2. To post a separate replay in Discord, choose **Record → Webhooks… → Add
   webhook…**, enter the destination and select **Dink events**. You can use
   the same channel as Dink. Enable sharing for this RuneLite session.
3. Upload the saved clip, or use **Upload every clip**. **Always ask before
   uploading** still waits for approval. The replay is a separate message
   with the watch link. Dink retains control of its own message.

Loot, levels, deaths, pets, kills, achievements, quests, clues, Slayer,
speedruns, League milestones and other gameplay events are supported.
The recorder ignores Dink's text, chat, login, bank, trade and external
plugin notifications. Other plugins can imitate Dink events. A ten-second
cooldown groups bursts. When an event joins a clip already being saved,
Dink destinations also receive that link, once per matching destination.

### Clips from other plugins

Turn on **Always clip → Allow clips from other plugins** to let any RuneLite
plugin request a clip while you play. This is off by default. It works on
its own, even with all other triggers and full recording off. Your **Seconds
before** and **Seconds after** settings apply.

The requesting plugin can suggest a title and file name. **Upload every clip**
also applies to these clips, including both names. To review each upload,
turn on **Always ask before uploading**.

**Return clip results to plugins** is a separate choice, off by default.
Turn it on if another plugin needs to know which file you saved or to
pass on the link after you upload it. All RuneLite plugins can read these
replies, including the file name with your character name and any share
link. Anyone with the link can watch. Turning on replies leaves your upload
settings alone.

To give another plugin the actual `.e4d` file without an Embertide upload,
also turn on **Let plugins read original clips**. This is off by default.
When a plugin requests a file, **every installed RuneLite plugin can read and copy
the original for 60 seconds**. It may contain microphone audio, chat,
interface data and clicks even when a shared replay excludes them. Only
enable this if you trust all your installed plugins. Turning it off stops
further reads but cannot recall copies. Leave **Upload every clip** off
if you only want to send files through another plugin.

For an alert with a **Plugin Message** action, set the namespace to
`3d-recorder` and the name to `clip`. Leave the data empty or use JSON
such as `{"title":"Inferno PB","fileName":"Wave 69"}`.

### Requesting a clip from your RuneLite plugin

Post a `PluginMessage` on RuneLite's event bus when the event happens.
Your plugin needs no dependency on the recorder.

```java
eventBus.post(new PluginMessage("3d-recorder", "clip"));
```

To name a clip when your plugin detects a new personal best, add these imports
and call `requestPersonalBestClip()` from your event handler.

```java
import java.util.Map;
import javax.inject.Inject;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;
```

```java
// Inside your plugin class
@Inject private EventBus eventBus;

private void requestPersonalBestClip()
{
    eventBus.post(new PluginMessage("3d-recorder", "clip", Map.of(
        "title", "Inferno PB",
        "fileName", "Wave 69"
    )));
}
```

All fields are optional. Use strings except for the boolean `includeFile`.
Each falls back independently if missing or invalid. The recorder ignores
unknown fields.

| Field | What it controls | Default |
| --- | --- | --- |
| `title` | Title in the clip, side panel and Studio. Use one line of plain text with `String.length() <= 80`. Avoid blank text, angle brackets, control and formatting characters. | `Plugin clip` |
| `fileName` | Label in the file name. Use up to 48 ASCII letters, digits, spaces, underscores or hyphens. Omit folders and extensions. | No extra label |
| `requestId` | A unique ID for routing replies to the right event. Use 1–64 ASCII letters, digits or `._:-`. A random UUID works. | No reply |
| `includeFile` | Set to `true` with a valid `requestId` to request read access to the original file. Requires **Let plugins read original clips**. | `false` |

The recorder turns `Wave 69` into `wave-69` and saves a file like
`osrs-20261226-1430-player-clip-plugin-wave-69-<uuid>.e4d` in its usual
folder. Keep player names, chat and private data out of all fields. Other
plugins can see the message, and an upload includes the title and file name.

Send one request per event. The recorder accepts at most one request every
10 seconds across all plugins while the buffer is active. It ignores requests
while disabled, logged out, loading, hopping or waiting for the buffer to start.
Overlapping triggers share a clip. The first sets the names and later
triggers can extend it. A request cannot change recording or upload settings.

#### Getting the file and share link

Include a fresh `requestId` in the request. Keep the association between
that ID and the intended destination in your own plugin. With **Return
clip results to plugins** on, the recorder posts `clipResult` on the client
thread for each accepted ID, including those that share a clip.

```java
// Example for a single outstanding request.
private String pendingId;

private void requestClip()
{
    pendingId = java.util.UUID.randomUUID().toString();
    eventBus.post(new PluginMessage("3d-recorder", "clip",
        Map.of("requestId", pendingId)));
}

@net.runelite.client.eventbus.Subscribe
public void onPluginMessage(PluginMessage message)
{
    if (!"3d-recorder".equals(message.getNamespace()) ||
        !"clipResult".equals(message.getName())) return;
    Map<String, Object> data = message.getData();
    if (pendingId == null || !pendingId.equals(data.get("requestId"))) return;
    if ("uploaded".equals(data.get("status")))
    {
        pendingId = null;
        // Check the viewer URL and your own sharing permissions before forwarding.
    }
}
```

Every reply has `requestId` and `status`. The recorder never includes the
guest owner key. The event bus is open to all plugins, so treat incoming
data as untrusted.

| Status | Other fields |
| --- | --- |
| `saved` | `clipId` (the file header's `session.id`), `fileName` (the finished file in the [recorder folder](#where-the-recordings-are)) and, when requested and permitted, `openFile`. |
| `saveFailed` | None. No file was saved for this request. |
| `uploaded` | `clipId`, the service's `recordingId`, the viewer `url` and `expiresAt` (milliseconds since the Unix epoch). |
| `uploadCancelled` | `clipId`. The player declined and replies stop. |
| `uploadFailed` | `clipId`. A successful retry can still return `uploaded`. |

An upload can happen automatically or later by hand. A local clip may
never be uploaded. The recorder remembers up to 50 files awaiting a link
in memory and forgets a file after its first successful upload. Turning off
plugin requests or replies, or stopping the recorder, clears pending replies.
Ignore stale IDs and expire your own requests because ignored requests
and requests without permission receive no reply.

#### Reading the original file

Use `Map.of("requestId", pendingId, "includeFile", true)` in the request.
The `saved` reply can carry an `openFile` value of type
`java.util.concurrent.Callable<java.io.InputStream>` if all three plugin
permissions were on when requested. Treat this as optional. No hosted link
is needed, and requesting the file never starts an upload.

Call it on a background worker, then read and close the stream there.
Opening and reading on the RuneLite client thread or Swing event thread
fails. Finish within 60 seconds of the reply. Expiry or a permission
change can interrupt a read. Handle exceptions and discard incomplete
copies. The reply gives access only to the finished clip.

```java
// Pass the openFile value from a matching saved reply to a worker.
private void readOriginal(Object openFile) throws Exception
{
    if (!(openFile instanceof java.util.concurrent.Callable<?>)) return;
    Object source = ((java.util.concurrent.Callable<?>) openFile).call();
    if (!(source instanceof java.io.InputStream)) return;
    try (java.io.InputStream clip = (java.io.InputStream) source)
    {
        // Read the .e4d bytes here with a size limit.
    }
}
```

Ask the player for explicit consent before forwarding an original file to
a destination. Access to the file alone gives no permission to send it.

#### Build a converter

The [Embertide E4D format guide](https://github.com/embertide-inc/e4d)
includes an offline JavaScript reader, synthetic recordings and tests.
See [OSRS events and positions](https://github.com/embertide-inc/e4d/blob/main/OSRS.md)
to follow an actor or find a hit. Use a finished clip you have permission to read.

New RuneLite files use [raw E4D v1 frames](docs/recording-format.md#raw-e4d-v1)
inside gzip. Detect the container after decompression. Older saves use
JSON Lines and need no migration. The [Python example](examples/read_clip.py)
reads a local file and writes an `osrs-timeline/1` JSON Lines timeline.
It uses the standard library and leaves out chat, names, interfaces and
microphone audio. Add `--positions` to include movement.

```sh
python3 examples/read_clip.py "clip.e4d" > timeline.jsonl
```

### Send watch links to webhooks

1. On the **Record** tab, choose **Webhooks… → Add webhook…**.
2. Enter a public HTTPS webhook URL, select the triggers it should receive
   and choose **Enable sharing**. For example, send boss kills to one
   destination and clips requested by plugins to another. You can set up
   four destinations. Overlapping triggers use the first one plus any Dink event.
3. Upload a new matching clip. To do this automatically, turn on **Upload
   every clip**. **Always ask before uploading** still waits for your
   approval. By itself, adding a webhook never starts an upload.

For a clan Discord channel, each player who wants to share their own deaths
can enable **Your deaths** in **Always clip** and select only **Deaths** for
that webhook. Keep **Always ask before uploading** on to review each upload.
A webhook routes the links from your uploads. It does not start recordings
for other players or limit which clips **Upload every clip** uploads.

The plugin copies the same `https://embertide.gg/r/<code>` watch link it
sends to Discord. The code grants viewing access. The save key stays on
the original computer. Earlier watch links keep their original expiry.

Each matching webhook receives one JSON POST containing
`{"content":"<watch link>"}` after the first successful upload. For clips
with video previews, the plugin waits until Embertide can serve the video.
If the preview fails or takes longer than a minute, the link stays in the
panel and the plugin skips the webhook. You can still choose **Copy link**
to share it yourself. Copying a link, sharing with your party or opening
an older recording never sends another webhook.

Only use destinations you trust. The destination receives your IP address
and the link. Anyone with the link can watch, hear any microphone audio
you included and pass it on. The webhook receives no file, owner key or
account details. Other plugins cannot supply a webhook URL through a clip
request.

Choose **Remove** to stop sending to a destination, including for clips
waiting to upload. Webhook URLs stay in memory for this RuneLite session.
Disabling the plugin or closing RuneLite clears them.

## Privacy

Recording and local playback work without an Embertide connection. The plugin
writes your recording to a `.partial` file in its folder as you play, and
renames the file when each part is saved. Your recordings stay on your
computer unless you choose to share them.

**Share with party** always asks before uploading a temporary scene to
Embertide. It leaves out all chat, your interface, inventory, clicks and microphone audio.
The scene includes the recorded actors, their appearance and where they
moved. No account is needed. This upload is separate from your saved links
and account, even if **Upload every clip** is on.

RuneLite Party carries the invitation and playback controls. Guests only
contact Embertide when they choose to watch. Embertide receives the scene
and sees the IP addresses of clients uploading or downloading it. The host
encrypts a short-lived download link for each guest who accepts. Guests
watch from memory. Ending a session stops new requests and asks Embertide
to remove the temporary copy. If cleanup fails the upload expires after
seven days. Links already issued can work for up to a minute, and stopping
sharing cannot recall copies already downloaded.

Press **Upload** beside a clip or use **Upload last clip hotkey** to send one
clip to embertide.gg and copy a link. **Copy link** and the hotkey check an
existing link with Embertide before copying it. To replace a link that
you turned off, choose **Upload again** in the panel. To watch the clip
in your browser, open **…** and choose **Open link**. Anyone with the link
can watch the clip from any angle and pass the link on.

**Clip thumbnail** is on by default under **Always clip**. When you upload
while logged into the game, the plugin tries to draw a still from the replay
about 0.3 seconds before the clip event. The image shows the scene and
characters without names, chat, interface or overlays. Embertide can also
make a silent video preview on its servers. Chat apps may keep the image
and video even after you remove the link. Turn the setting off before
uploading to use the standard Embertide image.

For the best chance of a playable preview in Discord, wait for **Link copied**
before pasting. During **Preparing video…** the plugin has saved the link
and is checking whether Embertide can serve the video. If that fails or
takes longer than a minute, the plugin leaves your clipboard alone. You
can still use **Copy link**, but Discord may keep a still from that paste.

Use **Copy link** in the plugin when sharing a guest clip. The browser hides
part of the link once you open it. Existing links keep their original preview.
If the plugin cannot draw a still and previews are on, it still requests a
silent video. You can share the clip even if rendering fails.

Before the first upload, the side panel asks you to confirm unless you
already agreed when connecting your account or enabling **Upload every clip**.
Embertide receives your IP address, the clip, its title and its file name.
RuneLite does not run embertide.gg.
[See what gets shared](https://embertide.gg/what-the-plugin-records#sharing-clips).

Under **Always clip** in the plugin settings, you can choose how uploads work.

- **Always ask before uploading** waits for your approval in the side panel
  every time, including when you use the hotkey or turn on **Upload every clip**.
  Both settings are off by default.
- **Ask about my interface** lets you choose what to include when a clip
  contains interface data or clicks. **Upload the scene only** (called
  **Upload without interface** on clips with a microphone track) removes the
  recorded inventory, equipment panel, spellbook, open windows (including
  your bank), chatbox and clicks from the upload. Both choices keep your
  character name, recorded active prayers and any public chat you recorded.
- **Remember choice** saves your answer under **Include my interface** and
  turns off the interface question. It leaves **Always ask before uploading**
  alone. Automatic uploads use **Include my interface** when you skip
  confirmation.

You can upload without an account. Guest links expire 7 days after the
upload starts unless you save the clip to your account. Opening the link
again leaves the deadline unchanged.
Open **…** on a guest clip and choose **Save to account** for the option
to keep it. If you save it, the original link can keep working for the
same shared clip. You can turn sharing off in your account.
To take a guest upload down early, choose **Delete link…** and
confirm with **Delete link**. **Keep** cancels the deletion. Either way, the
local clip stays on your computer. The plugin keeps the key for these actions
on your computer, separate from the link you copy.

**Connect**, near the bottom of the **Record** tab, opens
embertide.gg, where you sign in and confirm. The connection lasts 90 days.
If you have yet to agree to an upload, the plugin first explains what it
sends. While connected, clips you upload by link are kept in your account
(1 GB in all, shown in the panel). Their links stay on until you turn them
off in your account. **Disconnect** switches back to guest uploads.
The game's key for this is kept in `embertide-device.key` in the plugin's
folder. After you upload or connect, the plugin uses that key to check
your connection status when it starts and before each clip upload.
If Embertide cannot confirm the connection status, the upload stops.
Choose **Retry** to try again.

The panel shows **Link stays on** for a link with no deadline. Hover over
the time left on a temporary link for its exact deadline. If that date has
passed, choose **Check link** to copy it if it still works. A short message
on the game screen tells you when a link is ready. The plugin keeps the
links in `clip-links.json` in its folder so you can copy them after
restarting RuneLite. That file stays on your computer.

Studio runs in your browser and keeps the recording on your computer unless
you make a share link. You don't need an account.

Recording and sharing [microphone audio](#game-sounds-and-microphone)
are separate choices. Both default to off.

## Where the recordings are

The default folder is `.runelite/plugin-data/3d-recorder/`. Each session
part has its own `.e4d` file, named with the date, time, character and
the boss's name for a fight recorded on its own.

Use **Folder path → Choose folder…** on either tab to change where new
clips and recording parts are saved. Existing files and a part already
being written stay where they are. **Use default** returns to the
plugin folder. Subfolders there are remembered across restarts.
For a folder outside the plugin directory, select it again each time
you start RuneLite. Pins for those files last for the current session.
Device settings and link credentials stay in the plugin folder.

Desktop Studio checks the default folder and remembers up to eight recent
subfolders it has seen you select. For external folders, open **Settings →
Recording → RuneLite recording folders → Add folder** in desktop Studio.
It remembers up to eight folders on this computer. **Forget** stops
watching that folder and leaves the files and imported recordings intact.
Automatic imports and account backups omit the recorder’s microphone track.
The original file keeps it. In browser Studio, drag in the `.e4d` file or
choose **Open a file**.

**Watch → Open recording…** shows each finished file's size and how
much space the recordings in the selected folder use. Select a file to
copy its path. To permanently remove that local copy, choose **Delete
local…** and then **Delete file**. **Keep file** cancels. Finish or
cancel pending uploads first. A link stays active after local deletion
and remains available in **Shared links** on the **Record** tab.
Removing a hosted link is a separate action.

On the **Watch** tab, choose **Open recording…** to replay an `.e4d` file or
an older `.embertide` file in RuneLite. While a part is still recording, its
file name ends in `.e4d.partial`. If saving a part fails, the side panel
offers to retry.

## Edit in your browser (optional)

Use **Folder path** at the bottom of either tab to find a saved clip or
recording. Press **Open Studio**, then drag the file into the browser tab
that opens. Studio shows the parts of a long session as one recording.
Tick **Open Studio when you log out** if you want the page to open
automatically.

In Studio you can cut clips, change the lighting and renderer, and view
the same moment from different angles.

<img width="1134" height="657" alt="A recorded session shown as a 3D scene in Embertide Studio" src="https://github.com/user-attachments/assets/5ab217b1-012d-44ad-8e63-86f171ed3f25" />

<img width="1128" height="570" alt="The same scene under a different sky" src="https://github.com/user-attachments/assets/c9a123aa-4b4a-4531-b6f3-8b5fc7671214" />

<img width="1128" height="646" alt="The same scene drawn with the game's own models" src="https://github.com/user-attachments/assets/0d2663d5-b48f-4237-8e62-e01580531c6c" />

<img width="1128" height="650" alt="The same moment from a different camera angle" src="https://github.com/user-attachments/assets/9345dea7-343d-4069-8482-b7407606533c" />

## Working on the plugin

See the [recorder maintenance notes](docs/recorder-internals.md) for clip
timing, microphone privacy, crash recovery, tests and the source budget.

## Questions and help

Ask questions, report bugs or show what you made in the
[Embertide Discord](https://discord.gg/XbGqAEubSR). **Discord** at the
bottom of either tab opens the same invite. It only opens your browser when
you click it.

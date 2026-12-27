# 3D Replay Recorder for Old School RuneScape

Record your gameplay as a 3D replay and [watch it in RuneLite](#watch-in-runelite).
Move the camera freely, [save clips](#how-to-make-a-clip) and
[watch together with your RuneLite party](#watch-with-your-runelite-party).

You can record and watch replays in RuneLite without an Embertide account
or any additional software.

If you'd like to edit a recording, you can open it in
[Embertide Studio](https://embertide.gg/studio/) in your browser.

## How to make a clip

1. Install the plugin and log in. [Always clip](#always-clip) saves your
   deaths by default. With any trigger on, you can also save a clip by hand
   without recording the whole session.
2. When something happens, press **Save clip** on the **Record** tab or use
   **Clip that hotkey** if you've set one. The times below the button show
   how much play the clip covers before and after you press it. Change
   **Seconds before** and **Seconds after** under **Always clip** in the
   plugin settings.
3. Find the clip under **Recent clips**. Press **Watch** to replay it in
   RuneLite or **Upload** to [share a link](#privacy). The list shows the
   three newest clips and keeps pending decisions visible. Use **Show 4
   earlier** to reveal older clips (the number varies) and **Show fewer**
   to return to the short list.

## Record a whole session

Press **Start recording** on the **Record** tab. The panel asks once whether
to record every time you log in. This stays off until you choose it. The tab
shows how long you've been recording. With **Show a recording light** on, a
small red light and REC appear on the game screen. Hold Alt to drag the light.

During a recording, **Clip that hotkey** marks the last 30 seconds. The
light says CLIPPED and Studio puts that clip first. Change **Clip reaches
back** to adjust how much play it marks. With **Always clip** on, the hotkey
and **Save clip** also save a separate clip using the before and after times
above.

Press **Stop** or log out to finish. Pressing **Start recording** again
while still logged in continues the same recording. Set **Start or stop
hotkey** to do this without opening the panel. **This session** lists the
parts by the time they began. Choose **Watch** on a finished part to replay it.

The plugin splits long sessions into several files. If you hop worlds or
reconnect within five minutes of losing your connection, the plugin starts
a new file in the same recording. Logging out ends it.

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

Pin one file to the top of **Recent clips** on both tabs. Pinning a different
file replaces the shortcut. Unpinning keeps the original file. The pin stays
on this computer and never uploads a recording.

Playback controls appear once a recording loads. Hover over its title for the
file name. When you're logged in, the replay starts in a floating window
wherever you are. Its camera follows the recorded player and moves independently
of your game camera. Click **Camera controls** to show or hide the gestures.

- Drag the scene to look around, Shift-drag to pan and scroll to zoom.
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
effects such as level-up fireworks, scenery and ground. It leaves out prayers,
hits, health bars, interfaces, chat and clicks. The plugin adds no information
about live players or NPCs. For older recordings that missed scenery under
bridges, the viewer can fill gaps from the local map when the game revision
matches the recording. This applies only outside instances.

## What is recorded

- Where you and the NPCs and players around you move, what they look like
  and what they do: animations, projectiles, hits and deaths.
- The prayer and skull icons over heads, and the health bar the game shows
  at the top of the screen.
- The sound effects the game plays, and your game volume settings.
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
plugin also records what your own interface shows, so Studio can draw it:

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
tick, so Studio can show your clicks.
It never records what you type, never names another player (a click on one
points at their unnamed figure), leaves out what you click in the chatbox,
private chat and social screens, and records nothing while the bank PIN is
open.

## Always clip

**Always clip** saves a short clip each time something you ticked happens,
whether or not you are recording: your deaths, drops worth at least an amount
you choose, level-ups, pets and collection log slots, and boss kills. Deaths are on
unless you turn them off; the others are off until you turn them on.

With any of them on, the plugin keeps the last few seconds of play in memory,
recorded the same way as a recording with your settings. When one of them
happens, it saves a clip of the seconds before and after (20 and 5 unless you
change them) to its folder, named after what happened. Studio opens it like any
recording. The game's chat says when a clip is saved and what its file is called;
turn off **Tell me in chat** to keep it quiet. Nothing is written while nothing happens, and what is kept in memory
is let go every minute or so. With Always clip on, the Clip that hotkey saves a
clip too.

After a world hop on the same account, you can save a clip that includes play
from both worlds. The **Seconds before** and **Seconds after** timers pause
during the hop. The whole clip, including loading time, can last up to two
minutes. Logging out or losing connection clears the buffer and finishes any
clip already being saved.

Drops, pets, collection log slots and boss kills come from the drops and
milestones the plugin records, so they need **Record drops and milestones** on.

### Clips from other plugins

Turn on **Always clip → Allow clips from other plugins** to let any RuneLite
plugin request a clip while you play. This is off by default. It works on
its own, even with all other triggers and full recording off. Your **Seconds
before** and **Seconds after** settings apply.

The requesting plugin can suggest a title and file name. **Upload every clip**
also applies to these clips, including both names. To review each upload,
turn on **Always ask before uploading**.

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

Both fields are optional strings. Each falls back independently if missing
or invalid. The recorder ignores unknown fields.

| Field | What it controls | Default |
| --- | --- | --- |
| `title` | Title in the clip, side panel and Studio. Use one line of plain text with `String.length() <= 80`. Avoid blank text, angle brackets, control and formatting characters. | `Plugin clip` |
| `fileName` | Label in the file name. Use up to 48 ASCII letters, digits, spaces, underscores or hyphens. Omit folders and extensions. | No extra label |

The recorder turns `Wave 69` into `wave-69` and saves a file like
`osrs-20261226-1430-player-clip-plugin-wave-69-<uuid>.e4d` in its usual
folder. Keep player names, chat and private data out of both fields. Other
plugins can see the message, and an upload includes the title and file name.

Send one request per event. The recorder accepts at most one request every
10 seconds across all plugins while the buffer is active. It ignores requests
while disabled, logged out, loading, hopping or waiting for the buffer to start.
Overlapping triggers share a clip. The first sets the names and later
triggers can extend it. A request cannot change recording or upload settings.
The recorder sends no reply, file path or share link.

## Privacy

Recording and local playback work without an Embertide connection. The plugin
writes your recording to a `.partial` file in its folder as you play, and
renames the file when each part is saved. Your recordings stay on your
computer unless you choose to share them.

**Share with party** always asks before uploading a temporary scene to
Embertide. It leaves out all chat, your interface, inventory and clicks.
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
  contains interface data or clicks. **Upload the scene only** removes the
  recorded inventory, equipment panel, spellbook, open windows (including
  your bank), chatbox and clicks from the upload. Both choices keep your
  character name and any public chat you recorded.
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

The plugin records no audio and never uses your microphone. It notes which of
the game's sound effects played, so a replay can play them again.

## Where the recordings are

`.runelite/plugin-data/3d-recorder/`, one `.e4d` file per part of a
session, named with the date, time and your character's name, and the boss's
name for a fight recorded on its own. **Folder path** at the bottom of either
tab shows the full path.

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

## Questions and help

Ask questions, report bugs or show what you made in the
[Embertide Discord](https://discord.gg/XbGqAEubSR). **Discord** at the
bottom of either tab opens the same invite. It only opens your browser when
you click it.

package gg.embertide.runelite;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Keybind;
import net.runelite.client.config.Range;

@ConfigGroup(EmbertideConfig.GROUP)
public interface EmbertideConfig extends Config
{
	String GROUP = "embertide";

	// RuneLite wraps each title and description in HTML. Use <br> in tooltips and plain newlines in warnings.
	@ConfigSection(name = "Always clip",
		description = "Keep recent play in memory, even when<br>"
			+ "you aren't recording. Save a clip for<br>"
			+ "each event you select.", position = 8)
	String CLIPS = "clips";

	@ConfigSection(name = "Boss fights",
		description = "Mark boss fights in a longer recording<br>"
			+ "or record just the fights.", position = 9)
	String FIGHTS = "fights";

	@ConfigItem(
		keyName = "captureRadius",
		name = "Ground radius",
		description = "Set how many tiles of ground to save<br>"
			+ "around you for the block view.<br>"
			+ "A wider area makes larger files.",
		position = 1
	)
	@Range(min = 4, max = 26)
	default int captureRadius()
	{
		return 12;
	}

	@ConfigItem(
		keyName = "trackNpcs",
		name = "Record NPCs",
		description = "Save how NPCs look, move and fight.",
		position = 2
	)
	default boolean trackNpcs()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackPlayers",
		name = "Record other players",
		description = "Save other players' moves, gear and fights.<br>"
			+ "Names help tell players apart and are<br>"
			+ "never saved.",
		position = 3
	)
	default boolean trackPlayers()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordOverheadText",
		name = "Record NPC overhead text",
		description = "Record what NPCs say above their heads.",
		position = 4
	)
	default boolean recordOverheadText()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordOwnChat",
		name = "Record your public chat",
		description = "The recorder checks who sent each public<br>"
			+ "message and saves only yours. It never<br>"
			+ "reads private, clan or friends chat.",
		position = 5
	)
	default boolean recordOwnChat()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordMoments",
		name = "Record drops and milestones",
		description = "Mark drops, kills, pets, collection log<br>"
			+ "slots and quests so Studio can find them.",
		position = 6
	)
	default boolean recordMoments()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordInterface",
		name = "Record the game interface",
		description = "Save inventory, gear, prayers, spellbook,<br>"
			+ "layout and open windows, including your<br>"
			+ "bank. Save game messages, NPC dialogue<br>"
			+ "and your public chat if enabled.<br>"
			+ "Exclude other players' names and chat,<br>"
			+ "private, clan and friends chat, typing,<br>"
			+ "bank PIN and login screens.",
		position = 7
	)
	default boolean recordInterface()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordClicks",
		name = "Record your clicks",
		description = "Save menu choices, targets, click positions<br>"
			+ "and game ticks for Studio. Skip typing,<br>"
			+ "other players' names and all clicks while<br>"
			+ "the bank PIN screen is open.",
		position = 7
	)
	default boolean recordClicks()
	{
		return false;
	}

	@ConfigItem(keyName = "recordGameSounds", name = "Record game effects", position = 7,
		description = "Save sound effect IDs and timing for<br>"
			+ "playback from RuneLite's cache.<br>"
			+ "Music and desktop audio are excluded.")
	default boolean recordGameSounds()
	{
		return true;
	}

	@ConfigItem(keyName = "recordGameSounds", name = "", description = "")
	void setRecordGameSounds(boolean enabled);

	String MIC_WARNING = "Your voice is saved locally. This plugin only uploads it if you tick\n"
		+ "Include microphone audio when sharing a clip.\n"
		+ "Anyone with the original file can hear it. Ask before recording others.\n\n"
		+ "The clip buffer keeps listening between clips, even after you stop\n"
		+ "a full recording. Turn off Record microphone to stop listening.";

	@ConfigItem(keyName = "recordMicrophone", name = "Record microphone", position = 7,
		description = "Record your chosen mic in sessions and<br>"
			+ "clips. With Always clip on, it listens<br>"
			+ "between clips. Watch for the MIC light.<br>"
			+ "Select or test a mic on the Record tab.<br>"
			+ "Uploads exclude your mic by default.",
		warning = MIC_WARNING)
	default boolean recordMicrophone()
	{
		return false;
	}

	@ConfigItem(keyName = "recordMicrophone", name = "", description = "")
	void setRecordMicrophone(boolean enabled);

	@ConfigItem(keyName = "micTiming", name = "Microphone timing (ms)", position = 7,
		description = "Shift voice in new recordings and clip<br>"
			+ "buffers. Negative moves it earlier,<br>"
			+ "positive later. Use 0 for no shift.")
	@Range(min = -1000, max = 1000)
	default int micTiming() { return 0; }

	@ConfigItem(keyName = "micTiming", name = "", description = "")
	void setMicTiming(int milliseconds);

	@ConfigItem(
		keyName = "recordOnLogin",
		name = "Record when you log in",
		description = "Start recording at each login. When off,<br>"
			+ "use Start recording in the side panel.",
		position = 8
	)
	default boolean recordOnLogin()
	{
		return false;
	}

	@ConfigItem(keyName = "recordOnLogin", name = "", description = "")
	void setRecordOnLogin(boolean onLogin);

	@ConfigItem(keyName = AccountKey.SALT_KEY, name = "Account salt", description = "", hidden = true)
	String accountSalt();

	@ConfigItem(keyName = AccountKey.SALT_KEY, name = "", description = "")
	void setAccountSalt(String salt);

	String RECORDING_GUIDE = ClipShare.SITE + "/what-the-plugin-records";
	String SHARING_GUIDE = RECORDING_GUIDE + "#sharing-clips";
	String PARTY_GUIDE = RECORDING_GUIDE + "#sharing-with-party";
	String UPLOAD_WARNING = "Uploading sends your clip, its title, filename and your IP address to embertide.gg. "
		+ "RuneLite does not run this site. Anyone with the link can watch your gameplay and see your character name "
		+ "and any public chat you recorded. Chat apps can cache the clip thumbnail.";

	/** Said before connecting, unless the player has already agreed to an upload. */
	String CONNECT_WARNING = "Connecting sends your IP address to embertide.gg and links this game to your account. "
		+ "RuneLite does not run this site. Clips you upload are saved to your account. Anyone with a clip link "
		+ "can watch your gameplay and see your character name and any public chat you recorded. "
		+ "Chat apps can cache the clip thumbnail.";

	/** Set once the player has agreed to an upload or to connecting, after reading UPLOAD_WARNING or CONNECT_WARNING. */
	@ConfigItem(keyName = "clipShareAgreed", name = "Upload agreed", description = "", hidden = true)
	default boolean clipShareAgreed()
	{
		return false;
	}

	@ConfigItem(keyName = "clipShareAgreed", name = "", description = "")
	void setClipShareAgreed(boolean agreed);

	/** Set once the player has answered the side panel's question about recording on login. */
	@ConfigItem(keyName = "loginChoiceMade", name = "Login choice made", description = "", hidden = true)
	default boolean loginChoiceMade()
	{
		return false;
	}

	@ConfigItem(keyName = "loginChoiceMade", name = "", description = "")
	void setLoginChoiceMade(boolean made);

	@ConfigItem(
		keyName = "recordHotkey",
		name = "Start or stop hotkey",
		description = "Start or stop a session recording.",
		position = 8
	)
	default Keybind recordHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipHotkey",
		name = "Clip that hotkey",
		description = "Mark recent play in a recording for Studio.<br>"
			+ "With Always clip on, save a clip file too.",
		position = 8
	)
	default Keybind clipHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipShareHotkey",
		name = "Upload last clip hotkey",
		description = "Upload the latest clip to embertide.gg<br>"
			+ "and copy its link. Reuse an existing link<br>"
			+ "if it still works.",
		position = 8
	)
	default Keybind clipShareHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipSeconds",
		name = "Clip reaches back",
		description = "Set how many seconds the hotkey marks<br>"
			+ "in a session recording.",
		position = 8
	)
	@Range(min = 5, max = 300)
	default int clipSeconds()
	{
		return 30;
	}

	@ConfigItem(
		keyName = "chunkMinutes",
		name = "Minutes per file",
		description = "Split longer recordings into files of up<br>"
			+ "to this many minutes. Studio shows the<br>"
			+ "parts as one recording.",
		position = 9
	)
	@Range(min = 1, max = 20)
	default int chunkMinutes()
	{
		return 20;
	}

	@ConfigItem(
		keyName = "openStudioOnLogout",
		name = "Open Studio when you log out",
		description = "Open Studio in your browser at logout.<br>"
			+ "Drag in your recording to edit it.",
		position = 10
	)
	default boolean openStudioOnLogout()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordingLight",
		name = "Show a recording light",
		description = "Show a red REC light during recordings.<br>"
			+ "Hold Alt to drag it. The MIC light stays<br>"
			+ "visible while the microphone is active.",
		position = 10
	)
	default boolean recordingLight()
	{
		return true;
	}

	@ConfigItem(keyName = "fightNames", name = "Boss names",
		description = "Separate boss names with commas,<br>"
			+ "for example Zulrah, Vorkath. Studio can<br>"
			+ "jump to each marked fight.", position = 1, section = FIGHTS)
	default String fightNames()
	{
		return "";
	}

	@ConfigItem(keyName = "fightsOnly", name = "Record only these fights",
		description = "Start when a listed boss is nearby.<br>"
			+ "Stop 30 seconds after it leaves or after<br>"
			+ "30 minutes. Save each attempt as a<br>"
			+ "separate recording named for the boss.",
		position = 2, section = FIGHTS)
	default boolean fightsOnly()
	{
		return false;
	}

	@ConfigItem(keyName = "clipDeaths", name = "Your deaths", description = "Save each death and the hits before it.", position = 1, section = CLIPS)
	default boolean clipDeaths()
	{
		return true;
	}

	@ConfigItem(keyName = "clipManual", name = "Manual clip buffer", position = 0, section = CLIPS,
		description = "Keep Save clip and its hotkey ready<br>"
			+ "when all automatic triggers are off.<br>"
			+ "On by default. Includes your mic if<br>"
			+ "Record microphone is on.")
	default boolean clipManual()
	{
		return true;
	}

	@ConfigItem(keyName = "clipManual", name = "", description = "")
	void setClipManual(boolean enabled);

	@ConfigItem(keyName = "clipDrops", name = "Big drops",
		description = "Save drops worth at least the amount below.<br>"
			+ "Requires Record drops and milestones.", position = 2, section = CLIPS)
	default boolean clipDrops()
	{
		return false;
	}

	@ConfigItem(keyName = "clipDropValue", name = "Drop worth at least",
		description = "Set the minimum Grand Exchange value<br>"
			+ "in coins for a drop to trigger a clip.", position = 3, section = CLIPS)
	@Range(min = 1)
	default int clipDropValue()
	{
		return 1_000_000;
	}

	@ConfigItem(keyName = "clipLevels", name = "Level-ups", description = "Save a clip of each level you gain.", position = 4, section = CLIPS)
	default boolean clipLevels()
	{
		return false;
	}

	@ConfigItem(keyName = "clipPets", name = "Pets and collection log",
		description = "Save each pet and new collection log slot.<br>"
			+ "Requires Record drops and milestones.", position = 5, section = CLIPS)
	default boolean clipPets()
	{
		return false;
	}

	@ConfigItem(keyName = "clipKills", name = "Boss kills",
		description = "Save each boss kill the game counts.<br>"
			+ "Requires Record drops and milestones.", position = 6, section = CLIPS)
	default boolean clipKills()
	{
		return false;
	}

	@ConfigItem(keyName = "clipPvpKills", name = "PvP kills",
		description = "Save up to five minutes before a kill<br>"
			+ "credited to you in the Wilderness or<br>"
			+ "on a PvP world. Requires a nearby death<br>"
			+ "and an increase in your kill count.", position = 6, section = CLIPS)
	default boolean clipPvpKills()
	{
		return false;
	}

	@ConfigItem(keyName = "clipPlugins", name = "Allow clips from other plugins", position = 7, section = CLIPS,
		description = "Let any RuneLite plugin request a clip.<br>"
			+ "Your before and after times still apply.",
		warning = "Any RuneLite plugin can request a clip and suggest a title and file name.\n"
			+ "With Upload every clip on, these clips also go to embertide.gg, including the title and file name.\n"
			+ "Turn on Always ask before uploading to review each upload first.")
	default boolean clipPlugins()
	{
		return false;
	}

	@ConfigItem(keyName = "clipPluginResults", name = "Return clip results to plugins", position = 7, section = CLIPS,
		description = "All plugins can see the requested clip's<br>"
			+ "file name and ID, plus its watch link<br>"
			+ "if you upload it.",
		warning = "All RuneLite plugins can see the file name, including your character name, and any resulting share link.\n"
			+ "Other plugins may pass them on. Anyone with the link can watch the clip.\n"
			+ "Replies do not start uploads or change your upload settings.")
	default boolean clipPluginResults()
	{
		return false;
	}

	@ConfigItem(keyName = "clipPluginFiles", name = "Let plugins read original clips", position = 7, section = CLIPS,
		description = "With requests and replies on, all plugins<br>"
			+ "can copy the original clip for 60 seconds,<br>"
			+ "including any recorded mic audio.",
		warning = "Every RuneLite plugin can read and copy the entire original file when any plugin requests it.\n"
			+ "This includes any recorded microphone audio, interface, clicks and chat, even if excluded from uploads.\n"
			+ "Plugins can pass copies on. Only enable this if you trust all your installed plugins.")
	default boolean clipPluginFiles()
	{
		return false;
	}

	@ConfigItem(keyName = "clipChatMessage", name = "Tell me in chat",
		description = "Click Watch replay in chat to play any<br>"
			+ "saved clip locally. Also show copied<br>"
			+ "links and party invitations.", position = 10, section = CLIPS)
	default boolean clipChatMessage()
	{
		return true;
	}

	@ConfigItem(keyName = "clipThumbnail", name = "Clip thumbnail", position = 15, section = CLIPS,
		description = "Add a scene image to new upload links.<br>"
			+ "No interface or chat is shown. Chat apps<br>"
			+ "may keep the image after a link expires.")
	default boolean clipThumbnail() { return true; }

	@ConfigItem(keyName = "clipShareEvery", name = "Upload every clip", position = 11, section = CLIPS,
		description = "Upload saved clips to embertide.gg and<br>"
			+ "copy their links. Party invites still need<br>"
			+ "your confirmation.",
		warning = "When enabled, each saved clip goes to embertide.gg, a site run independently of RuneLite.\n"
			+ "The site receives your IP address, the clip, its title and filename. Anyone with the link can\n"
			+ "see your character name, recorded public chat and any interface or clicks you include.\n"
			+ "Chat apps can keep the clip thumbnail even after the link expires.\n"
			+ "Learn more at " + SHARING_GUIDE)
	default boolean clipShareEvery()
	{
		return false;
	}

	@ConfigItem(keyName = "clipShareAlwaysAsk", name = "Always ask before uploading", position = 12, section = CLIPS,
		description = "Confirm each upload in the side panel,<br>"
			+ "even with Upload every clip on. Choose<br>"
			+ "whether to include your mic each time.")
	default boolean clipShareAlwaysAsk()
	{
		return false;
	}

	@ConfigItem(keyName = "clipShareAsk", name = "Ask about my interface", position = 13, section = CLIPS,
		description = "Ask whether to upload recorded windows<br>"
			+ "and clicks. When you skip this question,<br>"
			+ "Include my interface sets the default.")
	default boolean clipShareAsk()
	{
		return true;
	}

	@ConfigItem(keyName = "clipShareAsk", name = "", description = "")
	void setClipShareAsk(boolean ask);

	@ConfigItem(keyName = "clipShareScreen", name = "Include my interface", position = 14, section = CLIPS,
		description = "When you skip the interface question,<br>"
			+ "share inventory, gear, windows (including<br>"
			+ "your bank), chatbox and clicks. This also<br>"
			+ "applies to automatic uploads.")
	default boolean clipShareScreen()
	{
		return true;
	}

	@ConfigItem(keyName = "clipShareScreen", name = "", description = "")
	void setClipShareScreen(boolean include);

	@ConfigItem(keyName = "clipBefore", name = "Seconds before", position = 8, section = CLIPS,
		description = "Keep up to 600 seconds (10 minutes) in memory.<br>Busy scenes may shorten the available time.")
	@Range(min = 5, max = 600)
	default int clipBefore()
	{
		return 20;
	}

	@ConfigItem(keyName = "clipAfter", name = "Seconds after", description = "Seconds of play to keep after the event.", position = 9, section = CLIPS)
	@Range(min = 2, max = 30)
	default int clipAfter()
	{
		return 5;
	}
}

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

	@ConfigSection(name = "Always clip", description = "Save a short clip of each of these, whether or not you are recording. Recent play is kept in memory and only saved when one happens.", position = 8)
	String CLIPS = "clips";

	@ConfigSection(name = "Boss fights", description = "Mark your boss fights in the recording, or record only them.", position = 9)
	String FIGHTS = "fights";

	@ConfigSection(name = "Watching in your house", description = "How a recording looks when you watch it in your house.", position = 10)
	String WATCH = "watch";

	@ConfigItem(
		keyName = "captureRadius",
		name = "Ground radius",
		description = "How many tiles around you the ground is recorded for the block view. Bigger means bigger files.",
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
		description = "Record NPCs: where they go, what they look like and their fights.",
		position = 2
	)
	default boolean trackNpcs()
	{
		return true;
	}

	@ConfigItem(
		keyName = "trackPlayers",
		name = "Record other players",
		description = "Record other players as unnamed figures: where they go, what they wear and their fights. Their names are read only to tell them apart and are never saved.",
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
		description = "Record your own public chat. The sender of each public message is checked to find yours; other players' chat is never saved, and private, clan and friends chat are never read.",
		position = 5
	)
	default boolean recordOwnChat()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordMoments",
		name = "Record drops and milestones",
		description = "Record your loot and milestones like kill counts, pets, collection log slots and quests, so Studio can find your best moments.",
		position = 6
	)
	default boolean recordMoments()
	{
		return true;
	}

	@ConfigItem(
		keyName = "recordInterface",
		name = "Record the game interface",
		description = "Also record what your interface shows, so Studio can draw it: your inventory and worn items, active prayers and spellbook, "
			+ "the interface layout, every interface you open (the bank, shops, dialogues and the rest), and the chatbox's game messages, NPC dialogue "
			+ "and your own public chat. Other players' names and chat, private, clan and friends chat, what you type, and the bank PIN and login screens "
			+ "are never recorded. Off until you turn it on.",
		position = 7
	)
	default boolean recordInterface()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordClicks",
		name = "Record your clicks",
		description = "Also record each menu option you choose: what it was, on what, where you clicked on the game screen, and the game tick, "
			+ "so Studio can show your clicks. Never what you type, other players' names, or anything while the bank PIN is open. Off until you turn it on.",
		position = 7
	)
	default boolean recordClicks()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordOnLogin",
		name = "Record when you log in",
		description = "Start recording every time you log in. When off, press Start recording in the side panel.",
		position = 8
	)
	default boolean recordOnLogin()
	{
		return false;
	}

	/** What a link sends, and to whom: said before the first upload and when Make a link for every clip is turned on. */
	String UPLOAD_WARNING = "A link uploads the clip to embertide.gg, a website not run by RuneLite. "
		+ "It receives your IP address and everything in the clip.";

	/** Said before connecting, unless the player has already agreed to an upload. */
	String CONNECT_WARNING = "Connecting signs this game in at embertide.gg, a website not run by RuneLite. "
		+ "It receives your IP address and everything in the clips you upload.";

	/** Set once the player has agreed to an upload or to connecting, after reading UPLOAD_WARNING or CONNECT_WARNING. */
	@ConfigItem(keyName = "clipShareAgreed", name = "Upload agreed", description = "", hidden = true)
	default boolean clipShareAgreed()
	{
		return false;
	}

	/** Set once the player has answered the side panel's question about recording on login. */
	@ConfigItem(keyName = "loginChoiceMade", name = "Login choice made", description = "", hidden = true)
	default boolean loginChoiceMade()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordHotkey",
		name = "Start or stop hotkey",
		description = "A key that starts or stops recording, like the side panel's button.",
		position = 8
	)
	default Keybind recordHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipHotkey",
		name = "Clip that hotkey",
		description = "A key that marks the last moments as a clip while you record, so Studio finds it first.",
		position = 8
	)
	default Keybind clipHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipShareHotkey",
		name = "Link to last clip hotkey",
		description = "A key that uploads your newest clip to embertide.gg and copies its link, as Get link in the side panel does.",
		position = 8
	)
	default Keybind clipShareHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "clipSeconds",
		name = "Clip reaches back",
		description = "How many seconds before you press Clip that hotkey the clip starts.",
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
		description = "Long sessions are saved as one file per this many minutes. Studio shows them as one recording.",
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
		description = "Open Studio in your browser when you log out, ready for you to drag your recording in.",
		position = 10
	)
	default boolean openStudioOnLogout()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recordingLight",
		name = "Show a recording light",
		description = "Show a small red light and REC on the game screen while recording. Hold Alt to drag it somewhere else.",
		position = 10
	)
	default boolean recordingLight()
	{
		return true;
	}

	@ConfigItem(keyName = "fightNames", name = "Boss names", description = "NPC names, separated by commas, for example Zulrah, Vorkath. "
		+ "Each fight with one of them is marked in the recording, so Studio can jump to it.", position = 1, section = FIGHTS)
	default String fightNames()
	{
		return "";
	}

	@ConfigItem(keyName = "fightsOnly", name = "Record only these fights", description = "Record only while one of the bosses above is near, "
		+ "and for 30 seconds after it is gone. Each attempt is its own recording, named after the boss, and stops after 30 minutes at most.",
		position = 2, section = FIGHTS)
	default boolean fightsOnly()
	{
		return false;
	}

	@ConfigItem(keyName = "viewerWidth", name = "Miniature width", description = "How many tiles wide a miniature is.", position = 11, section = WATCH)
	@Range(min = 2, max = 12)
	default int viewerWidth()
	{
		return 4;
	}

	@ConfigItem(keyName = "viewerRadius", name = "Scene radius", description = "How many tiles around the recorded player are shown.", position = 12, section = WATCH)
	@Range(min = 4, max = 24)
	default int viewerRadius()
	{
		return 12;
	}

	@ConfigItem(keyName = "viewerWiderArea", name = "Wider area", description = "Show more of the recorded area around the scene, as many tiles as Extra tiles says.", position = 13, section = WATCH)
	default boolean viewerWiderArea()
	{
		return false;
	}

	@ConfigItem(keyName = "viewerExtraArea", name = "Extra tiles", description = "How many extra tiles Wider area adds. A miniature keeps its width and shows them smaller.", position = 14, section = WATCH)
	@Range(max = 24)
	default int viewerExtraArea()
	{
		return 12;
	}

	@ConfigItem(keyName = "viewerAllFloors", name = "All floors", description = "Show the floors above and below the recorded player. Turn off to see inside buildings.", position = 15, section = WATCH)
	default boolean viewerAllFloors()
	{
		return true;
	}

	@ConfigItem(keyName = "viewerObjectLimit", name = "Object limit", description = "The most recorded objects shown at once. Raise it if objects are missing; lower it if playback is slow.", position = 16, section = WATCH)
	@Range(min = 128, max = 8192)
	default int viewerObjectLimit()
	{
		return 4096;
	}

	@ConfigItem(keyName = "viewerLift", name = "Height above the floor", description = "How high a miniature sits above the floor. 128 is one tile. Life size stands on the floor.", position = 17, section = WATCH)
	@Range(max = 512)
	default int viewerLift()
	{
		return 96;
	}

	@ConfigItem(keyName = "viewerGround", name = "Show ground", description = "Draw the recorded ground.", position = 18, section = WATCH)
	default boolean viewerGround()
	{
		return true;
	}

	@ConfigItem(keyName = "viewerScenery", name = "Show scenery", description = "Draw the recorded scenery.", position = 19, section = WATCH)
	default boolean viewerScenery()
	{
		return true;
	}

	enum PlaceOption
	{
		SHIFT("Only with Shift or Ctrl"),
		BOTTOM("At the bottom"),
		NEVER("Never");

		private final String label;

		PlaceOption(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(keyName = "viewerPlaceOption", name = "Place replay option", description = "When right-clicking in your house offers Place Embertide replay. "
		+ "Only with Shift or Ctrl shows it while either key is held, at the bottom of the menu. Never leaves it out; the panel's place button still works.",
		position = 20, section = WATCH)
	default PlaceOption viewerPlaceOption()
	{
		return PlaceOption.SHIFT;
	}

	@ConfigItem(keyName = "clipDeaths", name = "Your deaths", description = "Save a clip each time you die, with the hits that led to it.", position = 1, section = CLIPS)
	default boolean clipDeaths()
	{
		return true;
	}

	@ConfigItem(keyName = "clipDrops", name = "Big drops", description = "Save a clip of each drop worth at least the amount below. Needs Record drops and milestones.", position = 2, section = CLIPS)
	default boolean clipDrops()
	{
		return false;
	}

	@ConfigItem(keyName = "clipDropValue", name = "Drop worth at least", description = "The Grand Exchange value, in coins, a drop needs to be clipped.", position = 3, section = CLIPS)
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

	@ConfigItem(keyName = "clipPets", name = "Pets and collection log", description = "Save a clip of each pet and new collection log slot. Needs Record drops and milestones.", position = 5, section = CLIPS)
	default boolean clipPets()
	{
		return false;
	}

	@ConfigItem(keyName = "clipKills", name = "Boss kills", description = "Save a clip of each boss kill the game counts. Needs Record drops and milestones.", position = 6, section = CLIPS)
	default boolean clipKills()
	{
		return false;
	}

	@ConfigItem(keyName = "clipChatMessage", name = "Tell me in chat", description = "Show a local chat message when you save a clip, copy a link or receive a party replay invitation.", position = 9, section = CLIPS)
	default boolean clipChatMessage()
	{
		return true;
	}

	@ConfigItem(keyName = "clipShareEvery", name = "Make a link for every clip", description = "Upload each clip to embertide.gg as it is saved and copy a link that opens it. Party invitations are separate and always need your confirmation.", position = 10, section = CLIPS,
		warning = EmbertideConfig.UPLOAD_WARNING + " Upload every clip you save?")
	default boolean clipShareEvery()
	{
		return false;
	}

	@ConfigItem(keyName = "clipShareAsk", name = "Ask what each link shows", description = "Before a link is made from a clip that holds your game interface, ask whether the link shows it. When off, links follow Links show my game interface.", position = 11, section = CLIPS)
	default boolean clipShareAsk()
	{
		return true;
	}

	@ConfigItem(keyName = "clipShareScreen", name = "Links show my game interface", description = "A link also shows your inventory and worn items, the interfaces you had open, the chatbox and your clicks, if the clip recorded them. Used by Make a link for every clip, and when Ask what each link shows is off.", position = 11, section = CLIPS)
	default boolean clipShareScreen()
	{
		return true;
	}

	@ConfigItem(keyName = "clipBefore", name = "Seconds before", description = "How much of what led up to it a clip shows.", position = 7, section = CLIPS)
	@Range(min = 5, max = 60)
	default int clipBefore()
	{
		return 20;
	}

	@ConfigItem(keyName = "clipAfter", name = "Seconds after", description = "How much of what came after it a clip shows.", position = 8, section = CLIPS)
	@Range(min = 2, max = 30)
	default int clipAfter()
	{
		return 5;
	}
}

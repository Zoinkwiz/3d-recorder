package gg.embertide.runelite;

import java.util.Set;

public final class RowTypes {
	public static final String HEADER = "mccr.header", SCENE = "mccr.scene", LIFECYCLE = "mccr.actor_lifecycle";
	public static final String SNAPSHOT = "mccr.spatial_snapshot", PRESENCE = "presence", POSITION = "player.position";
	public static final String POSES = "osrs.poses", MOTION = "osrs.motion", APPEARANCE = "osrs.appearance";
	public static final String OBJECT = "osrs.object", REGION = "osrs.region", INSTANCE_HEIGHTS = "osrs.instance_heights";
	public static final String GROUND = "osrs.ground";
	public static final String MICROPHONE = "osrs.microphone";
	public static final String BOAT = "osrs.boat";
	public static final String HEAD_ICONS = "osrs.head_icons", PRAYERS = "osrs.prayers";
	public static final String HIT = "osrs.hit";

	public static final Set<String> NOT_SHOWN_IN_GAME = Set.of(HEAD_ICONS, PRAYERS, "osrs.boss_hp", "osrs.vitals",
		"osrs.inventory", "osrs.equipment", "osrs.spellbook", "osrs.interface", "osrs.widgets", "osrs.chatbox", "osrs.click");

	private RowTypes() {
	}
}

package gg.embertide.runelite;

import net.runelite.client.party.messages.PartyMemberMessage;

/** RuneLite supplies the sender id. The party transport broadcasts every packet. */
public final class EmbertideReplayMessage extends PartyMemberMessage
{
	// Both sides must understand explicit following. Older guests expect an unconditional clock.
	static final int VERSION = 2;
	static final int INVITE = 1, REQUEST = 2, GRANT = 3, SYNC = 4, END = 5, REFUSED = 6, FOLLOW = 7, UNFOLLOW = 8;
	int version = VERSION;
	int op;
	String session;
	long to;
	String key, data;
	long sequence, sent;
	double seconds, rate;
	boolean playing, loop;

	public EmbertideReplayMessage() {}

	EmbertideReplayMessage(int op, String session)
	{
		this.op = op;
		this.session = session;
	}

	boolean validClock()
	{
		return sequence > 0 && sent > 0 && seconds >= 0 && seconds <= 10800
			&& (rate == .25 || rate == .5 || rate == 1 || rate == 2 || rate == 4);
	}

	@Override public String toString() { return "Embertide party replay"; }
}

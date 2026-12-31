package gg.embertide.runelite.viewer;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import net.runelite.api.Client;
import net.runelite.api.Preferences;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.util.Filepath;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class ReplaySoundsTest
{
	private final Client client = mock(Client.class);
	private final Preferences preferences = mock(Preferences.class);
	private final PlaybackClock clock = new PlaybackClock();

	private Recording read(String events) throws Exception
	{
		String rows = "{'type':'mccr.header','format':'mccr/0.1','game':'osrs'}\n"
			+ "{'type':'player.position','payload':{'osrs':{'world_x':10,'world_y':10}}}\n"
			+ events + "{'type':'mccr.capture_end','elapsed_s':1}\n";
		byte[] bytes = rows.replace('\'', '"').getBytes(StandardCharsets.UTF_8);
		assertTrue(new PartyClip(TestJson.GSON, bytes).recording.sounds.empty());
		Filepath file = mock(Filepath.class);
		when(file.isFile()).thenReturn(true);
		when(file.openInputStream()).thenReturn(new ByteArrayInputStream(bytes));
		when(client.getPreferences()).thenReturn(preferences);
		when(client.getVarpValue(VarPlayerID.OPTION_MASTER_VOLUME)).thenReturn(80);
		when(preferences.getSoundEffectVolume()).thenReturn(60);
		when(preferences.getAreaSoundEffectVolume()).thenReturn(50);
		clock.load(1, 0);
		clock.play(true, 0);
		return new RecordingReader(TestJson.GSON).read(file);
	}

	private void tick(Recording recording, long millis)
	{
		clock.tick(millis * 1_000_000L);
		recording.sounds.sync(client, recording, clock, 100);
	}

	@Test
	public void aSecondAtTenthSpeedTakesTenSecondsAndKeepsSoundInTime() throws Exception
	{
		Recording r = read("{'type':'osrs.sound','elapsed_s':0.1,'payload':{'sound':7}}\n");
		clock.loop(false);
		clock.speed(.1, 0);
		tick(r, 0);
		tick(r, 950);
		verify(client, never()).playSoundEffect(7, 0);
		tick(r, 1050);
		verify(client).playSoundEffect(7, 0);
		tick(r, 9999);
		assertTrue(clock.playing());
		tick(r, 10000);
		assertFalse(clock.playing());
		assertEquals(1, clock.time(), 1e-9);
	}

	@Test
	public void effectDelaysFollowTheClockAndNeverCatchUpOnSeekOrResume() throws Exception
	{
		Recording r = read("{'type':'osrs.sound','elapsed_s':0,'payload':{'sound':1,'delay':5}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.04,'payload':{'sound':2}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.2,'payload':{'sound':3}}\n");
		tick(r, 0);
		tick(r, 50);
		tick(r, 50);
		verify(client).playSoundEffect(2, 0);
		verify(client, never()).playSoundEffect(1, 0);
		clock.play(false, 50_000_000);
		tick(r, 550);
		clock.play(true, 550_000_000);
		clock.speed(2, 550_000_000);
		tick(r, 576);
		verify(client).playSoundEffect(1, 0);
		clock.seek(.95, 576_000_000);
		tick(r, 576);
		tick(r, 626);
		verify(client, times(2)).playSoundEffect(2, 0);
		verify(client, never()).playSoundEffect(3, 0);
		assertFalse(r.sounds.playing());
	}

	@Test
	public void localAreaEffectsUseRecordedDistanceAndLiveMuteSettings() throws Exception
	{
		Recording r = read("{'type':'osrs.sound','payload':{'sound':1,'at':[11,10,0],'range':3}}\n"
			+ "{'type':'osrs.sound','payload':{'sound':2,'at':[50,50,0],'range':3}}\n"
			+ "{'type':'osrs.sound','payload':{'sound':3,'at':[10,10,1],'range':3}}\n"
			+ "{'type':'osrs.sound','payload':{'sound':-1}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.1,'payload':{'sound':4,'at':[10,10,0],'range':3}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.2,'payload':{'sound':5}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.3,'payload':{'sound':6}}\n");
		doAnswer(call -> { assertTrue(r.sounds.playing()); return null; }).when(client).playSoundEffect(1, 0);
		tick(r, 0);
		verify(client).playSoundEffect(1, 0);
		when(preferences.getAreaSoundEffectVolume()).thenReturn(0);
		tick(r, 101);
		when(client.getVarpValue(VarPlayerID.OPTION_MASTER_VOLUME)).thenReturn(0);
		tick(r, 201);
		when(client.getVarpValue(VarPlayerID.OPTION_MASTER_VOLUME)).thenReturn(70);
		when(preferences.getSoundEffectVolume()).thenReturn(0);
		tick(r, 301);
		verify(client, times(1)).playSoundEffect(anyInt(), anyInt());
	}

	@Test
	public void attenuationOnlyLastsForTheDirectEffectCallEvenOnFailure() throws Exception
	{
		Recording r = read("{'type':'osrs.sound','payload':{'sound':1}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.1,'payload':{'sound':2,'at':[10,10,0],'range':3}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.2,'payload':{'sound':3}}\n");
		int[] live = {60};
		when(preferences.getSoundEffectVolume()).thenAnswer(call -> live[0]);
		doAnswer(call -> { live[0] = call.getArgument(0); return null; }).when(preferences).setSoundEffectVolume(anyInt());
		doAnswer(call -> {
			assertEquals(30, live[0]);
			throw new IllegalStateException("effect unavailable");
		}).when(client).playSoundEffect(1, 0);
		doAnswer(call -> { assertEquals(25, live[0]); return null; }).when(client).playSoundEffect(2, 0);
		r.sounds.sync(client, r, clock, 50);
		verify(client).playSoundEffect(1, 0);
		assertFalse(r.sounds.playing());
		assertEquals(60, live[0]);
		clock.tick(100_000_000);
		r.sounds.sync(client, r, clock, 50);
		verify(client).playSoundEffect(2, 0);
		assertEquals(60, live[0]);
		clock.tick(200_000_000);
		r.sounds.sync(client, r, clock, 0);
		tick(r, 210);
		verify(client, never()).playSoundEffect(3, 0);
		verify(preferences, times(4)).setSoundEffectVolume(anyInt());
		verify(preferences, never()).setAreaSoundEffectVolume(anyInt());
	}

	@Test
	public void disabledOrStalledPlaybackDropsMissedEffectsAndCapsBursts() throws Exception
	{
		Recording r = read("{'type':'osrs.sound','payload':{'sound':1}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.1,'payload':{'sound':2}}\n"
			+ "{'type':'osrs.sound','elapsed_s':0.8,'payload':{'sound':3}}\n".repeat(100));
		r.sounds.sync(client, r, clock, 0);
		tick(r, 500);
		verify(client, never()).playSoundEffect(anyInt(), anyInt());
		tick(r, 801);
		verify(client, times(8)).playSoundEffect(3, 0);
	}
}

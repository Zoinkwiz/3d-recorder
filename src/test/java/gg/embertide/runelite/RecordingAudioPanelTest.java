package gg.embertide.runelite;

import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.sound.sampled.TargetDataLine;
import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JProgressBar;
import javax.swing.JSpinner;
import javax.swing.SwingUtilities;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class RecordingAudioPanelTest
{
	private static Stream<Component> controls(Container parent)
	{
		return Stream.of(parent.getComponents()).flatMap(child -> child instanceof Container
			? Stream.concat(Stream.of(child), controls((Container) child)) : Stream.of(child));
	}

	private static <T extends Component> T first(Container panel, Class<T> type)
	{
		return controls(panel).filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
	}

	private static AbstractButton button(Container panel, String label)
	{
		return controls(panel).filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast)
			.filter(b -> label.equals(b.getText())).findFirst().orElseThrow();
	}

	private static void layout(Container parent)
	{
		parent.doLayout();
		for (Component c : parent.getComponents())
		{
			if (c instanceof Container && c.isVisible()) { layout((Container) c); }
		}
	}

	@Test
	public void aNarrowPanelShowsLevelsAndKeepsTheMissingInputSelected() throws Exception
	{
		EmbertidePlugin plugin = mock(EmbertidePlugin.class);
		TargetDataLine line = mock(TargetDataLine.class);
		when(line.isOpen()).thenReturn(true);
		when(line.available()).thenReturn(Microphone.BYTES, 0);
		when(line.read(any(), anyInt(), anyInt())).thenAnswer(call -> {
			byte[] data = call.getArgument(0);
			for (int i = 1; i < data.length; i += 2) { data[i] = 64; }
			return data.length;
		});
		Microphone mic = new Microphone(System::nanoTime, new Microphone.Input()
		{
			public TargetDataLine line() { return line; }
			public Map<String, Microphone.Input> devices() { return Map.of("USB microphone|id", this); }
		});
		when(plugin.microphone()).thenReturn(mic);
		when(plugin.microphoneCheck()).thenReturn(new MicrophoneCheck());
		when(plugin.microphoneChoice()).thenReturn(new MicrophoneChoice());
		EmbertidePlugin.PanelState state = new EmbertidePlugin.PanelState("", "", "", List.of(), false, false, false);
		state.gameEffectsEnabled = state.microphoneEnabled = state.audioReady = true;
		state.micTiming = 250;
		mic.enable(true);
		try
		{
			verify(line, timeout(2000).atLeast(2)).available();
			SwingUtilities.invokeAndWait(() -> {
				RecordingAudioPanel panel = new RecordingAudioPanel(plugin);
				panel.update(state);
				assertEquals("Mic connected", first(panel, JLabel.class).getText());
				assertEquals(-6, first(panel, JProgressBar.class).getValue());
				panel.setSize(190, panel.getPreferredSize().height);
				layout(panel);
				JLabel micState = first(panel, JLabel.class);
				assertTrue(micState.getWidth() >= micState.getFontMetrics(micState.getFont()).stringWidth(micState.getText()));
				button(panel, "Audio settings").doClick(0);
				panel.setSize(190, panel.getPreferredSize().height);
				layout(panel);
				for (String text : List.of("Test mic (3 s)", "Refresh", "Hide audio settings", "Record game effects", "Record microphone"))
				{
					AbstractButton button = button(panel, text);
					assertTrue(text + " is clipped at " + button.getWidth(), button.getWidth() - button.getInsets().left
						- button.getInsets().right >= button.getFontMetrics(button.getFont()).stringWidth(text));
				}
				JSpinner shift = first(panel, JSpinner.class);
				assertEquals(250, shift.getValue());
				verify(plugin, never()).setMicTiming(anyInt());
				shift.setValue(-100);
				verify(plugin).setMicTiming(-100);
				button(panel, "Record game effects").doClick(0);
				button(panel, "Record microphone").doClick(0);
				verify(plugin).setRecordGameSounds(false);
				verify(plugin).setRecordMicrophone(false);
				mic.enable(false);
				mic.select("Personal interface|absent");
				panel.update(state);
				JComboBox<?> devices = first(panel, JComboBox.class);
				assertEquals("Personal interface (disconnected)", devices.getSelectedItem().toString());
				verify(plugin, never()).selectMicrophone(any());
				devices.setSelectedIndex(0);
				verify(plugin).selectMicrophone("");
				panel.deactivate();
				verify(plugin).cancelMicTest();
			});
		}
		finally { mic.enable(false); }
	}
}

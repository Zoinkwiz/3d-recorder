package gg.embertide.runelite;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.HierarchyEvent;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;
import net.runelite.client.ui.ColorScheme;

/** Live input feedback stays visible with the setup controls folded away. */
final class RecordingAudioPanel extends JPanel
{
	private final EmbertidePlugin plugin;
	private final Microphone mic;
	private final MicrophoneCheck check;
	private final MicrophoneChoice choice;
	private final JLabel state = new JLabel();
	private final JProgressBar meter = new JProgressBar(-60, 0);
	private final JLabel level = new JLabel();
	private final JPanel signal = row(meter, level);
	private final JPanel setup = new JPanel();
	private final JButton expand = new JButton("Audio settings");
	private final JCheckBox effects = new JCheckBox("Record game effects");
	private final JCheckBox record = new JCheckBox("Record microphone");
	private final JComboBox<Microphone.Device> devices = new JComboBox<>();
	private final JButton refresh = new JButton("Refresh");
	private final JButton test = new JButton("Test mic (3 s)");
	private final JLabel result = new JLabel();
	private final JSpinner shift = new JSpinner(new SpinnerNumberModel(0, -1000, 1000, 10));
	private final Timer sample = new Timer(80, e -> showSignal());
	private boolean updating;
	private List<Microphone.Device> shown;
	private String selected;

	RecordingAudioPanel(EmbertidePlugin plugin)
	{
		this.plugin = plugin;
		mic = plugin.microphone();
		check = plugin.microphoneCheck();
		choice = plugin.microphoneChoice();
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);
		setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
		for (JButton button : List.of(expand, refresh, test))
		{
			button.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR),
				BorderFactory.createEmptyBorder(4, 6, 4, 6)));
		}
		state.setAlignmentX(LEFT_ALIGNMENT);
		add(state);
		expand.setToolTipText("<html>Choose and test a microphone,<br>adjust sync or record game effects.</html>");
		expand.addActionListener(e -> {
			boolean open = !setup.isVisible();
			setup.setVisible(open);
			expand.setText(open ? "Hide audio settings" : "Audio settings");
			if (open) { mic.refreshDevices(); }
			else { plugin.cancelMicTest(); }
			showSignal();
			revalidate();
		});
		meter.setPreferredSize(new Dimension(60, 8));
		meter.setToolTipText("Average input level over the last 100 ms.");
		meter.getAccessibleContext().setAccessibleName("Microphone level in dBFS");
		level.setPreferredSize(new Dimension(58, level.getFontMetrics(level.getFont()).getHeight()));
		level.setHorizontalAlignment(JLabel.RIGHT);
		add(signal);
		expand.setAlignmentX(LEFT_ALIGNMENT);
		expand.setMaximumSize(new Dimension(Integer.MAX_VALUE, expand.getPreferredSize().height));
		add(expand);
		setup.setLayout(new BoxLayout(setup, BoxLayout.Y_AXIS));
		setup.setOpaque(false);
		setup.setAlignmentX(LEFT_ALIGNMENT);
		setup.setVisible(false);
		for (JCheckBox option : List.of(effects, record))
		{
			option.setAlignmentX(LEFT_ALIGNMENT);
			option.setOpaque(false);
			setup.add(option);
		}
		effects.setToolTipText("<html>Save game sound events.<br>Music and desktop audio are excluded.</html>");
		effects.addActionListener(e -> plugin.setRecordGameSounds(effects.isSelected()));
		record.addActionListener(e -> {
			boolean on = record.isSelected();
			if (on && JOptionPane.showConfirmDialog(this, EmbertideConfig.MIC_WARNING,
				"Record microphone?", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION)
			{
				record.setSelected(false);
				return;
			}
			plugin.setRecordMicrophone(on);
		});

		DefaultListCellRenderer renderer = new DefaultListCellRenderer();
		renderer.putClientProperty("html.disable", true);
		devices.setRenderer(renderer);
		devices.setPrototypeDisplayValue(new Microphone.Device("", "System default"));
		devices.getAccessibleContext().setAccessibleName("Microphone input");
		devices.addActionListener(e -> {
			Microphone.Device device = (Microphone.Device) devices.getSelectedItem();
			if (!updating && device != null && (choice.blocked() || !device.id.equals(mic.selected())))
			{
				plugin.selectMicrophone(device.id);
			}
		});
		JPanel picker = row(devices, null);
		picker.setMaximumSize(new Dimension(Integer.MAX_VALUE, devices.getPreferredSize().height));
		setup.add(picker);
		refresh.addActionListener(e -> mic.refreshDevices());
		test.setToolTipText("<html>Hear the same 16 kHz mono audio<br>used in clips. The test stays local.</html>");
		test.addActionListener(e -> {
			if (check.active()) { plugin.cancelMicTest(); }
			else if (JOptionPane.showConfirmDialog(this,
				"Speak for three seconds, then listen back.\nThe test audio stays local.\n"
					+ "Mic audio in recordings and clips pauses during the test.",
				"Test microphone?", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
			{
				if (isShowing()) { plugin.testMicrophone(); }
			}
		});
		setup.add(row(test, refresh));
		result.setAlignmentX(LEFT_ALIGNMENT);
		result.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		setup.add(result);
		JLabel timing = new JLabel("Mic shift (ms)");
		timing.setLabelFor(shift);
		String tip = "<html>For new recordings and clip buffers.<br>Negative moves voice earlier, positive later.<br>Use 0 to reset.</html>";
		timing.setToolTipText(tip);
		shift.setToolTipText(tip);
		shift.addChangeListener(e -> { if (!updating) { plugin.setMicTiming((int) shift.getValue()); } });
		setup.add(row(timing, shift));
		add(setup);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) { return; }
			if (isShowing()) { activate(); }
			else { deactivate(); }
		});
	}

	private static JPanel row(JComponent left, JComponent right)
	{
		JPanel row = new JPanel(new BorderLayout(4, 0));
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setOpaque(false);
		row.add(left, BorderLayout.CENTER);
		if (right != null) { row.add(right, BorderLayout.EAST); }
		return row;
	}

	void activate()
	{
		if (mic == null || !isShowing()) { return; }
		if (setup.isVisible()) { mic.refreshDevices(); }
		sample.start();
	}

	void deactivate()
	{
		sample.stop();
		plugin.cancelMicTest();
	}

	void update(EmbertidePlugin.PanelState snapshot)
	{
		if (mic == null) { return; }
		updating = true;
		try
		{
			effects.setSelected(snapshot.gameEffectsEnabled);
			record.setSelected(snapshot.microphoneEnabled);
			shift.setValue(Math.min(1000, Math.max(-1000, snapshot.micTiming)));
			devices.setEnabled(snapshot.audioReady);
			test.setEnabled(snapshot.audioReady && !choice.blocked());
			refresh.setEnabled(snapshot.audioReady);
			List<Microphone.Device> inventory = mic.devices();
			String id = mic.selected();
			if (!devices.isPopupVisible() && (inventory != shown || !id.equals(selected)))
			{
				shown = inventory;
				selected = id;
				devices.removeAllItems();
				Microphone.Device current = null;
				for (Microphone.Device device : inventory)
				{
					devices.addItem(device);
					if (device.id.equals(id)) { current = device; }
				}
				if (current == null)
				{
					current = new Microphone.Device(id, mic.selectedName() + " (disconnected)");
					devices.addItem(current);
				}
				devices.setSelectedItem(choice.blocked() ? null : current);
				devices.setToolTipText("Input · " + current.name);
			}
		}
		finally { updating = false; }
		showSignal();
	}

	private void showSignal()
	{
		if (mic == null) { return; }
		int db = (int) Math.round(mic.levelDbfs());
		boolean listening = mic.listening();
		String label;
		switch (mic.status())
		{
			case CONNECTING: label = "Connecting…"; break;
			case OPENING: label = "Opening mic…"; break;
			case LISTENING: label = db > -3 ? "Mic · too loud" : "Mic connected"; break;
			case QUIET: label = "Mic · quiet"; break;
			case RETRYING: label = "Reconnecting…"; break;
			case UNAVAILABLE: label = "Mic unavailable"; break;
			case DENIED: label = "Mic denied"; break;
			default: label = choice.blocked() ? "Choose input" : record.isSelected() ? "Mic on standby" : "Mic off";
		}
		state.setText(label);
		state.setToolTipText(listening ? "Listening · " + mic.selectedName() : label);
		state.setForeground(mic.failed() || choice.blocked() ? ColorScheme.BRAND_ORANGE : ColorScheme.LIGHT_GRAY_COLOR);
		signal.setVisible(listening);
		meter.setValue(db);
		meter.setForeground(db > -3 ? RecordingLight.RED : db < -45 ? ColorScheme.BRAND_ORANGE : new Color(0x67CC99));
		level.setText(db <= -96 ? "Silent" : db + " dB");
		test.setText(check.active() ? "Stop test" : "Test mic (3 s)");
		String message = check.active() || choice.error().isEmpty() ? check.message() : choice.error();
		result.setText(message);
		result.setToolTipText(message.equals(check.message()) ? check.advice() : null);
		result.setVisible(!message.isEmpty());
	}
}

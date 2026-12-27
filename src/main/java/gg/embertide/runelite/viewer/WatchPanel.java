package gg.embertide.runelite.viewer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.GridLayout;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTextArea;
import javax.swing.text.DefaultCaret;
import net.runelite.client.ui.ColorScheme;

/** The sidebar's Watch tab. */
final class WatchPanel extends JPanel
{
	enum View { CLOSED, WAITING, WINDOW }

	private final JPanel player = new JPanel();
	private final java.awt.Component playerGap = Box.createVerticalStrut(6);
	private final JLabel file = new JLabel();
	private final JTextArea status = text("");
	private final JButton window = new JButton();
	private View view;
	private final JButton restart = new JButton("Restart");
	private final JButton back = new JButton("-1 tick");
	private final JButton next = new JButton("+1 tick");
	private final JButton death = new JButton("Review death");
	private final JCheckBox hits = new JCheckBox("Show hitsplats");
	private final JLabel damage = new JLabel();
	private final JCheckBox creator = new JCheckBox("Hide replay controls");
	private final JLabel restore = new JLabel("<html>Double-click the replay<br>to show controls again.</html>");
	private final JButton play = new JButton("Play");
	private final JSlider seek = new JSlider(0, 10000, 0);
	private static final double[] RATES = {.25, .5, 1, 2, 4};
	private final JComboBox<String> speed = new JComboBox<>(new String[]{"0.25×", "0.5×", "1×", "2×", "4×"});
	private final JCheckBox loop = new JCheckBox("Loop", true);
	private final JCheckBox mute = new JCheckBox("Mute recorded voice");
	private final JCheckBox effects = new JCheckBox("Play game effects");
	private final JSlider game = new JSlider(0, 100);
	private final JSlider voice = new JSlider(0, 100);
	private final JSlider delay = new JSlider(-PlaybackMix.MAX_DELAY_MS, PlaybackMix.MAX_DELAY_MS);
	private final JPanel gameRow = level("Game", game, "Game effect volume",
		"<html>Turn down replay effects without<br>changing your in-game volume.</html>");
	private final JPanel voiceRow = level("Voice", voice, "Recorded voice volume",
		"<html>Adjust the recorded microphone<br>for this review session.</html>");
	private final JPanel delayRow = level("Sync", delay, "Voice sync in milliseconds",
		"<html>Move the voice earlier (-) or later (+).<br>Use the arrow keys for 1 ms steps.<br>This leaves the recording unchanged.</html>");
	private final JButton reset = new JButton("Reset audio");
	private final JLabel time = new JLabel("0:00 / 0:00");
	private boolean updating;
	private double duration;

	WatchPanel(Viewer viewer, PlaybackMix mix)
	{
		setOpaque(false);
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setAlignmentX(LEFT_ALIGNMENT);
		player.setLayout(new BoxLayout(player, BoxLayout.Y_AXIS));
		player.setAlignmentX(LEFT_ALIGNMENT);
		player.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		player.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		file.putClientProperty("html.disable", true);
		file.setForeground(Color.WHITE);
		file.setMinimumSize(new Dimension(0, file.getFontMetrics(file.getFont()).getHeight()));
		speed.setSelectedIndex(2);
		seek.setOpaque(false);
		loop.setOpaque(false);
		hits.setOpaque(false);
		hits.setToolTipText("<html>Show recorded hit amounts<br>and your HP at each hit.</html>");
		damage.setForeground(ColorScheme.BRAND_ORANGE);
		creator.setOpaque(false);
		restore.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		restore.setVisible(false);
		creator.setToolTipText("<html>Hide the replay frame, controls<br>and hitsplats. Double-click the<br>scene to bring them back.</html>");
		death.setToolTipText("<html>Replay the last three ticks<br>before the fatal hit or death.</html>");
		death.setMaximumSize(new Dimension(Integer.MAX_VALUE, death.getPreferredSize().height));
		back.setToolTipText("Pause and go to the previous game tick.");
		next.setToolTipText("Pause and go to the next game tick.");
		mute.setOpaque(false);
		mute.setVisible(false);
		effects.setOpaque(false);
		effects.setVisible(false);
		effects.setToolTipText("<html>Play recorded effects using<br>RuneLite’s sound settings.</html>");
		reset.setToolTipText("<html>Restore both levels to 100% and<br>voice sync to 0 ms. Keep your<br>mute and game effects choices.</html>");
		setLevels(mix);
		JTextArea hint = text("Drag the scene to orbit, Shift-drag to pan and scroll to zoom. Drag the title to move the window or its corner to resize. With controls hidden, Alt-drag to move the window.");
		hint.setVisible(false);
		JButton camera = new JButton("Camera controls");
		camera.setHorizontalAlignment(JButton.LEFT);
		window.setHorizontalAlignment(JButton.RIGHT);
		camera.setForeground(ColorScheme.BRAND_ORANGE);
		camera.addActionListener(e -> hint.setVisible(!hint.isVisible()));
		window.addActionListener(e -> {
			if (view == View.CLOSED) viewer.showWindow();
			else viewer.clear();
		});
		for (JButton button : new JButton[]{camera, window})
		{
			button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			button.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
			button.setContentAreaFilled(false);
		}
		JPanel tools = new JPanel(new BorderLayout(4, 0));
		tools.setOpaque(false);
		tools.add(camera, BorderLayout.WEST);
		tools.add(window, BorderLayout.CENTER);
		for (JComponent c : new JComponent[]{file, seek, time, pair(play, restart), pair(back, next), pair(speed, loop),
			death, hits, damage, creator, restore,
			effects, gameRow, mute, voiceRow, delayRow, reset, tools, hint})
		{
			c.setAlignmentX(LEFT_ALIGNMENT);
			if (c instanceof JPanel) player.add(Box.createVerticalStrut(5));
			player.add(c);
		}
		player.setVisible(false);
		add(player);
		playerGap.setVisible(false);
		add(playerGap);
		status.setVisible(false);
		status.setBorder(BorderFactory.createEmptyBorder(5, 0, 6, 0));
		add(status);
		JButton load = new JButton("Open recording…");
		load.setMaximumSize(new Dimension(Integer.MAX_VALUE, load.getPreferredSize().height));
		load.setAlignmentX(LEFT_ALIGNMENT);
		add(load);
		load.addActionListener(e -> viewer.choose(this));
		play.addActionListener(e -> viewer.toggle());
		restart.addActionListener(e -> viewer.seek(0));
		back.addActionListener(e -> viewer.step(false));
		next.addActionListener(e -> viewer.step(true));
		death.addActionListener(e -> viewer.reviewDeath());
		hits.addActionListener(e -> viewer.hitsplats(hits.isSelected()));
		creator.addActionListener(e -> viewer.creator(creator.isSelected()));
		seek.addChangeListener(e ->
		{
			if (!updating && !seek.getValueIsAdjusting())
			{
				viewer.seek(duration * seek.getValue() / 10000.0);
			}
		});
		speed.addActionListener(e -> { if (!updating) viewer.speed(RATES[speed.getSelectedIndex()]); });
		loop.addActionListener(e -> viewer.loop(loop.isSelected()));
		mute.addActionListener(e -> viewer.mute(mute.isSelected()));
		effects.addActionListener(e -> viewer.playEffects(effects.isSelected()));
		for (JSlider slider : new JSlider[]{game, voice, delay})
		{
			slider.addChangeListener(e -> {
				if (!updating) viewer.mix(new PlaybackMix(game.getValue(), voice.getValue(), delay.getValue()));
			});
		}
		reset.addActionListener(e -> {
			setLevels(PlaybackMix.DEFAULT);
			viewer.mix(PlaybackMix.DEFAULT);
		});
	}

	private void setLevels(PlaybackMix mix)
	{
		updating = true;
		game.setValue(mix.effects);
		voice.setValue(mix.voice);
		delay.setValue(mix.delayMs);
		updating = false;
	}

	void playback(double rate, boolean looping, boolean hasVoice, boolean muted, boolean hasEffects, boolean playEffects)
	{
		updating = true;
		for (int i = 0; i < RATES.length; i++)
		{
			if (rate == RATES[i] && speed.getSelectedIndex() != i) speed.setSelectedIndex(i);
		}
		loop.setSelected(looping);
		mute.setVisible(hasVoice);
		mute.setSelected(muted);
		voiceRow.setVisible(hasVoice);
		delayRow.setVisible(hasVoice);
		effects.setVisible(hasEffects);
		effects.setSelected(playEffects);
		gameRow.setVisible(hasEffects);
		reset.setVisible(hasVoice || hasEffects);
		updating = false;
	}

	void review(boolean hasDeath, boolean hasHits, boolean showHits, boolean clean, String hit)
	{
		death.setVisible(hasDeath);
		hits.setVisible(hasHits);
		hits.setSelected(showHits);
		hits.setEnabled(!clean);
		creator.setSelected(clean);
		restore.setVisible(clean && creator.isVisible());
		// Reserve the same line between hits so the controls below never jump while playing.
		String readout = hit.isEmpty() ? "No recent hit on you" : hit;
		if (!readout.equals(damage.getText())) damage.setText(readout);
		damage.setVisible(hasHits && showHits && !clean);
	}

	void update(String filename, String title, String message, String detail, double elapsed, double total,
		boolean playing, boolean ready, boolean loading, View state)
	{
		player.setVisible(ready);
		playerGap.setVisible(ready);
		if (!title.equals(file.getText())) file.setText(title);
		if (!filename.equals(file.getToolTipText())) file.setToolTipText(filename);
		String notice = message.isEmpty() || detail.isEmpty() ? message + detail : message + "\n" + detail;
		if (!notice.equals(status.getText()))
		{
			status.setText(notice);
			status.setVisible(!notice.isEmpty());
		}
		if (!ready) return;
		duration = total;
		String playText = playing ? "Pause" : "Play";
		if (!playText.equals(play.getText()))
		{
			play.setText(playText);
		}
		if (view != state)
		{
			view = state;
			window.setText(state == View.CLOSED ? "Show window" : "Close");
		}
		window.setEnabled(!loading);
		play.setEnabled(state == View.WINDOW && !loading);
		back.setEnabled(play.isEnabled() && elapsed > 0);
		next.setEnabled(play.isEnabled() && elapsed < total);
		death.setEnabled(play.isEnabled());
		creator.setVisible(state == View.WINDOW);
		restore.setVisible(state == View.WINDOW && creator.isSelected());
		restart.setEnabled(!loading);
		seek.setEnabled(!loading);
		speed.setEnabled(!loading);
		loop.setEnabled(!loading);
		String fraction = playing ? "" : String.format(".%03d", (int) Math.floor(elapsed * 1000 + 1e-6) % 1000);
		String timeText = format(elapsed) + fraction + " / " + format(total);
		if (!timeText.equals(time.getText()))
		{
			time.setText(timeText);
		}
		if (!seek.getValueIsAdjusting())
		{
			updating = true;
			seek.setValue(total <= 0 ? 0 : (int) Math.round(10000 * elapsed / total));
			updating = false;
		}
	}

	static String format(double seconds)
	{
		int s = (int) Math.max(0, seconds);
		return String.format("%d:%02d", s / 60, s % 60);
	}

	private static JPanel level(String name, JSlider slider, String accessibleName, String tip)
	{
		JPanel row = new JPanel(new BorderLayout(4, 0));
		row.setOpaque(false);
		JLabel label = new JLabel(name);
		label.setLabelFor(slider);
		boolean timing = slider.getMinimum() < 0;
		JLabel value = new JLabel(timing ? "+1000 ms" : "100%", JLabel.RIGHT);
		value.setPreferredSize(value.getPreferredSize());
		slider.setOpaque(false);
		slider.setPreferredSize(new Dimension(76, slider.getPreferredSize().height));
		slider.getAccessibleContext().setAccessibleName(accessibleName);
		for (JComponent c : new JComponent[]{label, slider, value}) c.setToolTipText(tip);
		Runnable showValue = () -> {
			int n = slider.getValue();
			value.setText(timing ? (n > 0 ? "+" : "") + n + " ms" : n + "%");
		};
		slider.addChangeListener(e -> showValue.run());
		showValue.run();
		row.add(label, BorderLayout.WEST);
		row.add(slider, BorderLayout.CENTER);
		row.add(value, BorderLayout.EAST);
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
		return row;
	}

	private static JPanel pair(JComponent left, JComponent right)
	{
		JPanel row = new JPanel(new GridLayout(1, 2, 6, 0));
		row.setOpaque(false);
		row.add(left);
		row.add(right);
		return row;
	}

	private static JTextArea text(String content)
	{
		// Height follows the content, never a fixed row count.
		JTextArea area = new JTextArea(content)
		{
			@Override
			public Dimension getMaximumSize()
			{
				return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
			}
		};
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setEditable(false);
		// A read-only JTextArea still has a caret, and its default policy scrolls the sidebar on setText().
		((DefaultCaret) area.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
		area.setFocusable(false);
		area.setOpaque(false);
		area.setFont(new JLabel().getFont());
		area.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		area.setAlignmentX(LEFT_ALIGNMENT);
		area.setColumns(20);
		area.setBorder(BorderFactory.createEmptyBorder());
		return area;
	}
}

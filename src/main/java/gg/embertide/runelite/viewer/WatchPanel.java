package gg.embertide.runelite.viewer;

import java.awt.*;
import java.awt.event.ActionListener;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.text.DefaultCaret;
import static net.runelite.client.ui.ColorScheme.*;
import static java.awt.BorderLayout.*;
import static javax.swing.BorderFactory.createEmptyBorder;

final class WatchPanel extends JPanel {
	enum View { CLOSED, WAITING, WINDOW }

	private final JPanel player = new JPanel();
	private final Component playerGap = Box.createVerticalStrut(6);
	private final JLabel file = new JLabel();
	private final JTextArea status = text("");
	private View view;
	private final JButton window, restart, play, back, next, death, reset;
	private final JCheckBox hits, creator, loop, mute, effects;
	private final JComponent[] controls;
	private final JLabel damage = new JLabel();
	private final JLabel restore = new JLabel("<html>Double-click the replay<br>to show controls again.</html>");
	private final JSlider seek = new JSlider(0, 10000, 0);
	private static final double[] RATES = {.25, .5, 1, 2, 4};
	private final JComboBox<String> speed = new JComboBox<>(new String[]{"0.25×", "0.5×", "1×", "2×", "4×"});
	private final JSlider game = new JSlider(0, 100), voice = new JSlider(0, 100);
	private final JSlider delay = new JSlider(-PlaybackMix.MAX_DELAY_MS, PlaybackMix.MAX_DELAY_MS);
	private final JPanel gameRow = level("Game", game, "Game effect volume",
		"<html>Turn down replay effects without<br>changing your in-game volume.</html>");
	private final JPanel voiceRow = level("Voice", voice, "Recorded voice volume",
		"<html>Adjust the recorded microphone<br>for this review session.</html>");
	private final JPanel delayRow = level("Sync", delay, "Voice sync in milliseconds",
		"<html>Move the voice earlier (-) or later (+).<br>Use the arrow keys for 1 ms steps.<br>This leaves the recording unchanged.</html>");
	private final JLabel time = new JLabel("0:00 / 0:00");
	private boolean updating;
	private double duration;

	WatchPanel(Viewer viewer, PlaybackMix mix) {
		play = button("Play", e -> viewer.toggle());
		restart = button("Restart", e -> viewer.seek(0));
		back = button("-1 tick", e -> viewer.step(false));
		next = button("+1 tick", e -> viewer.step(true));
		death = button("Review death", e -> viewer.reviewDeath());
		reset = button("Reset audio", e -> {
			setLevels(PlaybackMix.DEFAULT);
			viewer.mix(PlaybackMix.DEFAULT);
		});
		window = button("", e -> {
			if (view == View.CLOSED) viewer.showWindow();
			else viewer.clear();
		});
		hits = option("Hits and prayers", viewer::hitsplats);
		creator = option("Hide replay controls", viewer::creator);
		loop = option("Loop", viewer::loop);
		loop.setSelected(true);
		controls = new JComponent[]{window, restart, seek, speed, loop};
		mute = option("Mute recorded voice", viewer::mute);
		effects = option("Play game effects", viewer::playEffects);

		setOpaque(false);
		setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
		setAlignmentX(LEFT_ALIGNMENT);
		player.setLayout(new BoxLayout(player, BoxLayout.Y_AXIS));
		player.setAlignmentX(LEFT_ALIGNMENT);
		player.setBackground(DARKER_GRAY_COLOR);
		player.setBorder(createEmptyBorder(8, 8, 8, 8));
		file.putClientProperty("html.disable", true);
		file.setForeground(Color.WHITE);
		file.setMinimumSize(new Dimension(0, file.getFontMetrics(file.getFont()).getHeight()));
		speed.setSelectedIndex(2);
		seek.setOpaque(false);
		hits.setToolTipText("<html>Show recorded hits, your HP and<br>overhead prayers in local replays.<br>Unavailable for party replays.</html>");
		damage.setForeground(BRAND_ORANGE);
		restore.setForeground(LIGHT_GRAY_COLOR);
		restore.setVisible(false);
		creator.setToolTipText("<html>Hide the replay frame, controls<br>and combat labels. Double-click the<br>scene to bring them back.</html>");
		death.setToolTipText("<html>Replay the last three ticks<br>before the fatal hit or death.</html>");
		fullWidth(death);
		back.setToolTipText("Pause and go to the previous game tick.");
		next.setToolTipText("Pause and go to the next game tick.");
		mute.setVisible(false);
		effects.setVisible(false);
		effects.setToolTipText("<html>Play recorded effects using<br>RuneLite’s sound settings.</html>");
		reset.setToolTipText("<html>Restore both levels to 100% and<br>voice sync to 0 ms. Keep your<br>mute and game effects choices.</html>");
		setLevels(mix);
		JTextArea hint = text("Shift-drag to centre what you want to watch. Release Shift, then drag to orbit that point. Scroll to zoom. Reset view follows your player again. Drag the title to move the window or its corner to resize. With controls hidden, Alt-drag to move the window.");
		hint.setVisible(false);
		var camera = button("Camera controls", e -> hint.setVisible(!hint.isVisible()));
		camera.setHorizontalAlignment(JButton.LEFT);
		window.setHorizontalAlignment(JButton.RIGHT);
		camera.setForeground(BRAND_ORANGE);
		for (var button : new JButton[]{camera, window}) {
			button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			button.setBorder(createEmptyBorder(4, 0, 4, 0));
			button.setContentAreaFilled(false);
		}
		var tools = row();
		tools.add(camera, WEST);
		tools.add(window, CENTER);
		for (var c : new JComponent[]{file, seek, time, pair(play, restart), pair(back, next), pair(speed, loop),
			death, hits, damage, creator, restore,
			effects, gameRow, mute, voiceRow, delayRow, reset, tools, hint}) {
			c.setAlignmentX(LEFT_ALIGNMENT);
			if (c instanceof JPanel) player.add(Box.createVerticalStrut(5));
			player.add(c);
		}
		player.setVisible(false);
		add(player);
		playerGap.setVisible(false);
		add(playerGap);
		status.setVisible(false);
		status.setBorder(createEmptyBorder(5, 0, 6, 0));
		add(status);
		var load = button("Open recording…", e -> viewer.choose(this));
		fullWidth(load);
		load.setAlignmentX(LEFT_ALIGNMENT);
		add(load);
		seek.addChangeListener(e -> {
			if (!updating && !seek.getValueIsAdjusting()) viewer.seek(duration*seek.getValue()/10000.0);
		});
		speed.addActionListener(e -> { if (!updating) viewer.speed(RATES[speed.getSelectedIndex()]); });
		for (var slider : new JSlider[]{game, voice, delay}) {
			slider.addChangeListener(e -> {
				if (!updating) viewer.mix(new PlaybackMix(game.getValue(), voice.getValue(), delay.getValue()));
			});
		}
	}

	private static void fullWidth(JComponent c) {
		c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c.getPreferredSize().height));
	}

	private static JButton button(String text, ActionListener action) {
		var button = new JButton(text);
		button.addActionListener(action);
		return button;
	}

	private static JCheckBox option(String text, Consumer<Boolean> action) {
		var option = new JCheckBox(text);
		option.setOpaque(false);
		option.addActionListener(e -> action.accept(option.isSelected()));
		return option;
	}

	private void setLevels(PlaybackMix mix) {
		updating = true;
		game.setValue(mix.effects);
		voice.setValue(mix.voice);
		delay.setValue(mix.delayMs);
		updating = false;
	}

	void playback(double rate, boolean looping, boolean hasVoice, boolean muted, boolean hasEffects, boolean playEffects) {
		updating = true;
		for (int i = 0; i < RATES.length; i++) {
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

	void review(boolean hasDeath, boolean hasHits, boolean showHits, boolean clean, String hit) {
		death.setVisible(hasDeath);
		hits.setVisible(hasHits);
		hits.setSelected(showHits);
		hits.setEnabled(!clean);
		creator.setSelected(clean);
		restore.setVisible(clean && creator.isVisible());

		label(damage, hit.isEmpty() ? "No recent hit on you" : hit);
		damage.setVisible(hasHits && showHits && !clean);
	}

	void update(String filename, String title, String message, String detail, double elapsed, double total,
		boolean playing, boolean ready, boolean loading, View state) {
		player.setVisible(ready);
		playerGap.setVisible(ready);
		label(file, title);
		if (!filename.equals(file.getToolTipText())) file.setToolTipText(filename);
		String notice = message.isEmpty() || detail.isEmpty() ? message + detail : message + "\n" + detail;
		if (!notice.equals(status.getText())) {
			status.setText(notice);
			status.setVisible(!notice.isEmpty());
		}
		if (!ready) return;
		duration = total;
		String playText = playing ? "Pause" : "Play";
		if (!playText.equals(play.getText())) play.setText(playText);
		if (view != state) {
			view = state;
			window.setText(state == View.CLOSED ? "Show window" : "Close");
		}
		play.setEnabled(state == View.WINDOW && !loading);
		back.setEnabled(play.isEnabled() && elapsed > 0);
		next.setEnabled(play.isEnabled() && elapsed < total);
		death.setEnabled(play.isEnabled());
		creator.setVisible(state == View.WINDOW);
		restore.setVisible(state == View.WINDOW && creator.isSelected());
		for (var control : controls) control.setEnabled(!loading);
		String fraction = playing ? "" : String.format(".%03d", (int) Math.floor(elapsed*1000 + 1e-6) % 1000);
		label(time, format(elapsed) + fraction + " / " + format(total));
		if (!seek.getValueIsAdjusting()) {
			updating = true;
			seek.setValue(total <= 0 ? 0 : (int) Math.round(10000*elapsed/total));
			updating = false;
		}
	}

	static String format(double seconds) {
		int s = (int) Math.max(0, seconds);
		return String.format("%d:%02d", s/60, s % 60);
	}

	private static void label(JLabel label, String text) {
		if (!text.equals(label.getText())) label.setText(text);
	}

	private static JPanel row() {
		var row = new JPanel(new BorderLayout(4, 0));
		row.setOpaque(false);
		return row;
	}

	private static JPanel level(String name, JSlider slider, String accessibleName, String tip) {
		var row = row();
		var label = new JLabel(name);
		label.setLabelFor(slider);
		boolean timing = slider.getMinimum() < 0;
		var value = new JLabel(timing ? "+1000 ms" : "100%", JLabel.RIGHT);
		value.setPreferredSize(value.getPreferredSize());
		slider.setOpaque(false);
		slider.setPreferredSize(new Dimension(76, slider.getPreferredSize().height));
		slider.getAccessibleContext().setAccessibleName(accessibleName);
		for (var c : new JComponent[]{label, slider, value}) c.setToolTipText(tip);
		Runnable showValue = () -> {
			int n = slider.getValue();
			value.setText(timing ? (n > 0 ? "+" : "") + n + " ms" : n + "%");
		};
		slider.addChangeListener(e -> showValue.run());
		showValue.run();
		row.add(label, WEST);
		row.add(slider, CENTER);
		row.add(value, EAST);
		fullWidth(row);
		return row;
	}

	private static JPanel pair(JComponent left, JComponent right) {
		var row = new JPanel(new GridLayout(1, 2, 6, 0));
		row.setOpaque(false);
		row.add(left);
		row.add(right);
		return row;
	}

	private static JTextArea text(String content) {
		JTextArea area = new JTextArea(content) {
			@Override
			public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
		};
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setEditable(false);

		((DefaultCaret) area.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
		area.setFocusable(false);
		area.setOpaque(false);
		area.setFont(new JLabel().getFont());
		area.setForeground(LIGHT_GRAY_COLOR);
		area.setAlignmentX(LEFT_ALIGNMENT);
		area.setColumns(20);
		area.setBorder(createEmptyBorder());
		return area;
	}
}

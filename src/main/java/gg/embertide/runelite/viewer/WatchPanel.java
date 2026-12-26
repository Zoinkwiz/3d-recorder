package gg.embertide.runelite.viewer;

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
	private final JButton play = new JButton("Play");
	private final JSlider seek = new JSlider(0, 10000, 0);
	private static final double[] RATES = {.25, .5, 1, 2, 4};
	private final JComboBox<String> speed = new JComboBox<>(new String[]{"0.25×", "0.5×", "1×", "2×", "4×"});
	private final JCheckBox loop = new JCheckBox("Loop", true);
	private final JLabel time = new JLabel("0:00 / 0:00");
	private boolean updating;
	private double duration;

	WatchPanel(Viewer viewer)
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
		JTextArea hint = text("Drag the scene to orbit, Shift-drag to pan and scroll to zoom. Drag the title to move the window or its corner to resize.");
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
		for (JComponent c : new JComponent[]{file, seek, time, pair(play, restart), pair(speed, loop), pair(camera, window), hint})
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
		seek.addChangeListener(e ->
		{
			if (!updating && !seek.getValueIsAdjusting())
			{
				viewer.seek(duration * seek.getValue() / 10000.0);
			}
		});
		speed.addActionListener(e -> { if (!updating) viewer.speed(RATES[speed.getSelectedIndex()]); });
		loop.addActionListener(e -> viewer.loop(loop.isSelected()));
	}

	void playback(double rate, boolean looping)
	{
		updating = true;
		for (int i = 0; i < RATES.length; i++)
		{
			if (rate == RATES[i] && speed.getSelectedIndex() != i) speed.setSelectedIndex(i);
		}
		loop.setSelected(looping);
		updating = false;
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
		restart.setEnabled(!loading);
		seek.setEnabled(!loading);
		speed.setEnabled(!loading);
		loop.setEnabled(!loading);
		String timeText = format(elapsed) + " / " + format(total);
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

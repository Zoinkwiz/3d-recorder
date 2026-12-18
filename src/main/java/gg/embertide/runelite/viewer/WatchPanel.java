package gg.embertide.runelite.viewer;

import gg.embertide.runelite.MccrFileRecorder;
import java.awt.Color;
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
import net.runelite.client.util.LinkBrowser;

/** The sidebar's Watch tab. Tuning lives in the plugin's settings. */
final class WatchPanel extends JPanel
{
	enum View { CLOSED, WAITING, WINDOW, HOUSE, PLACED }

	private final JTextArea file = text("Pick a recording to watch in RuneLite.");
	private final JTextArea status = text("");
	private final JComboBox<String> view = new JComboBox<>(new String[]{"Floating window", "In my house"});
	private final JButton show = new JButton("Show window");
	private final JButton close = new JButton("Close window");
	private final JButton restart = new JButton("Restart");
	private final JPanel houseOptions = new JPanel();
	private final JTextArea hint = text("");
	private final JButton play = new JButton("Play");
	private final JButton place = new JButton("Place here");
	private final JButton clear = new JButton("Clear");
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
		JButton load = new JButton("Open recording…"), rotate = new JButton("Rotate 90°");
		JComboBox<String> mode = new JComboBox<>(new String[]{"Miniature", "Life size"});
		speed.setSelectedIndex(2);
		JCheckBox isolate = new JCheckBox("Hide surroundings", true);
		isolate.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
		isolate.setToolTipText("Hides your house's floor and objects while the replay is placed, so the replay is clear. House walls still block you. Clear puts them back.");
		houseOptions.setOpaque(false);
		houseOptions.setLayout(new BoxLayout(houseOptions, BoxLayout.Y_AXIS));
		for (JComponent component : new JComponent[]{mode, pair(place, clear), rotate, isolate})
		{
			component.setAlignmentX(LEFT_ALIGNMENT);
			component.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
			houseOptions.add(component);
			houseOptions.add(Box.createVerticalStrut(6));
		}
		houseOptions.setVisible(false);
		view.setEnabled(false);
		show.setVisible(false);
		close.setVisible(false);
		restart.setEnabled(false);
		view.addActionListener(e ->
		{
			if (!updating)
			{
				viewer.houseMode(view.getSelectedIndex() == 1);
			}
		});
		show.addActionListener(e -> viewer.showWindow());
		close.addActionListener(e -> viewer.clear());
		hint.setForeground(new Color(170, 170, 170));
		JTextArea more = text("Studio, in your browser, cuts clips, changes the look and makes share links.");
		JButton studio = new JButton("Open Studio");
		studio.setToolTipText("Opens Studio in your browser. Drag a recording from your recordings folder into it.");
		for (JComponent c : new JComponent[]{load, file, view, houseOptions, show, close, seek, time, pair(play, restart), pair(speed, loop), hint, status, more, studio})
		{
			c.setAlignmentX(LEFT_ALIGNMENT);
			if (!(c instanceof JTextArea) && c != houseOptions)
			{
				c.setMaximumSize(new Dimension(Integer.MAX_VALUE, Math.max(26, c.getPreferredSize().height)));
			}
			add(c);
			if (c != houseOptions && c != show)
			{
				add(Box.createVerticalStrut(8));
			}
		}
		load.addActionListener(e -> viewer.choose(this));
		studio.addActionListener(e -> LinkBrowser.browse(MccrFileRecorder.STUDIO_URL));
		play.addActionListener(e -> viewer.toggle());
		place.addActionListener(e -> viewer.placeHere());
		clear.addActionListener(e -> viewer.clear());
		rotate.addActionListener(e -> viewer.rotate());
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
		mode.addActionListener(e -> viewer.miniature(mode.getSelectedIndex() == 0));
		isolate.addActionListener(e -> viewer.hideSurroundings(isolate.isSelected()));
		place.setEnabled(false);
		play.setEnabled(false);
		clear.setEnabled(false);
		seek.setEnabled(false);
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

	void update(String filename, String message, String detail, double elapsed, double total,
		boolean playing, boolean ready, boolean house, boolean loading, View state)
	{
		boolean placed = state == View.PLACED, inHouseMode = placed || state == View.HOUSE;
		if (!filename.isEmpty())
		{
			int extension = filename.lastIndexOf('.');
			setText(file, filename.length() > 64 ? filename.substring(0, 42) + "..." + (extension > 42 ? filename.substring(extension) : "") : filename);
			if (!filename.equals(file.getToolTipText()))
			{
				file.setToolTipText(filename);
			}
		}
		setText(status, message.isEmpty() || detail.isEmpty() ? message + detail : message + "\n" + detail);
		duration = total;
		String playText = playing ? "Pause" : "Play";
		if (!playText.equals(play.getText()))
		{
			play.setText(playText);
		}
		int selected = inHouseMode ? 1 : 0;
		if (view.getSelectedIndex() != selected)
		{
			updating = true;
			view.setSelectedIndex(selected);
			updating = false;
		}
		view.setEnabled(ready && !loading);
		houseOptions.setVisible(inHouseMode);
		show.setVisible(ready && state == View.CLOSED);
		show.setEnabled(!loading);
		close.setVisible(state == View.WINDOW || state == View.WAITING);
		close.setEnabled(!loading);
		setText(hint, placed ? "Rotate the replay or use Clear to remove it." : inHouseMode
			? (house ? "Place the replay on a clear tile, then press Play." : "Enter your player-owned house to place the replay.")
			: "Drag the title to move, or the corner to resize. Drag the scene to orbit, Shift-drag to pan and scroll to zoom.");
		play.setEnabled(ready && (placed || state == View.WINDOW) && !loading);
		restart.setEnabled(ready && !loading);
		place.setEnabled(ready && house && !loading);
		clear.setEnabled(placed);
		seek.setEnabled(ready && !loading);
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

	private static void setText(JTextArea area, String content)
	{
		if (!content.equals(area.getText()))
		{
			area.setText(content);
		}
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
		area.setColumns(20);
		area.setBorder(BorderFactory.createEmptyBorder());
		return area;
	}
}

package gg.embertide.runelite;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.text.DateFormat;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.text.DefaultCaret;
import net.runelite.client.config.Keybind;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.LinkBrowser;

public final class EmbertidePanel extends PluginPanel
{
	static final String DISCORD_URL = "https://discord.gg/XbGqAEubSR";
	private final JLabel headline = new JLabel("Not recording");
	private final JTextArea status = text("");
	private final JPanel files = column();
	private final JPanel recent = column();
	private final JLabel timing = new JLabel(" ", JLabel.CENTER);
	private final JLabel history = new JLabel(" ", JLabel.CENTER);
	private final JPanel partyCard = new JPanel();
	private PartyReplay.View partyView;
	private String confirming;
	private PartyReplay.Audience confirmed;
	/** The Embertide account clips upload to: connected or not, and the one thing to do about it. */
	private final JLabel accountText = new JLabel();
	private final JLabel webhookStatus = new JLabel();
	private final JButton accountAction;
	private String accountShown = "";
	/** The clip whose Delete was pressed: its row asks to be sure, in the panel, so play goes on. */
	private String deleting;
	private String expanded;
	private final JPanel choice = column();
	private final JButton toggle = new JButton("Start");
	private final JButton clip = new JButton("Save clip", PanelIcon.CUT);
	private final JCheckBox manualBuffer = new JCheckBox("Manual clip buffer");
	private final RecordingAudioPanel audio;
	private final JTextArea microphoneReminder = text("Record microphone is on. Buffering keeps it listening while you play.");
	private static final int PREVIEW_COUNT = 3;
	private boolean allParts, allClips, allRecent;
	private List<EmbertidePlugin.SavedFile> recentClips = List.of();
	private Set<EmbertidePlugin.SavedFile> clearable = Set.of();
	private boolean hasClearedClips;
	private EmbertidePlugin.SavedFile pin;
	private final JButton retry = new JButton("Retry saving");
	private final JButton discard = new JButton("Discard unsaved recording");
	private final Timer refresh;
	private final MaterialTabGroup tabs;
	private final MaterialTab recordTab;
	private final MaterialTab watchTab;
	// GridLayout keeps room for hidden buttons, so Retry and Discard are added only while they apply.
	private final JPanel actions = new JPanel(new GridLayout(0, 1, 0, 6));
	private Boolean recoverShown;
	private String drawn = "";
	private final EmbertidePlugin plugin;

	EmbertidePanel(EmbertidePlugin plugin)
	{
		this.plugin = plugin;
		setLayout(new BorderLayout(0, 8));
		setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel top = column();
		headline.setFont(headline.getFont().deriveFont(Font.BOLD));
		toggle.addActionListener(e -> plugin.toggleRecording());
		top.add(ends(headline, toggle));
		status.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
		top.add(status);
		top.add(Box.createVerticalStrut(8));
		manualBuffer.setAlignmentX(LEFT_ALIGNMENT);
		manualBuffer.setOpaque(false);
		manualBuffer.setToolTipText("<html>Keep recent play ready for Save clip<br>and its hotkey. Includes your mic if on.</html>");
		manualBuffer.addActionListener(e -> plugin.setManualBuffer(manualBuffer.isSelected()));
		top.add(manualBuffer);
		microphoneReminder.setForeground(new Color(0xFFC366));
		microphoneReminder.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
		top.add(microphoneReminder);
		clip.setHorizontalAlignment(JButton.CENTER);
		clip.setAlignmentX(LEFT_ALIGNMENT);
		clip.setBackground(new Color(0x403423));
		clip.setForeground(new Color(0xFFC366));
		clip.setPreferredSize(new Dimension(0, 30));
		clip.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		clip.addActionListener(e -> plugin.clipThat());
		top.add(clip);
		for (JLabel label : List.of(timing, history))
		{
			label.setAlignmentX(LEFT_ALIGNMENT);
			label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			label.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
			label.setMaximumSize(new Dimension(Integer.MAX_VALUE, label.getPreferredSize().height));
			top.add(label);
		}
		audio = new RecordingAudioPanel(plugin);
		top.add(audio);
		JPanel record = new JPanel(new BorderLayout(0, 8));
		record.setOpaque(false);
		record.add(top, BorderLayout.NORTH);

		JPanel middle = column();
		choice.setBorder(BorderFactory.createEmptyBorder(4, 0, 8, 0));
		JLabel ask = new JLabel("Record every time you log in?");
		ask.setFont(ask.getFont().deriveFont(Font.BOLD));
		ask.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		ask.setAlignmentX(LEFT_ALIGNMENT);
		choice.add(ask);
		JPanel answers = new JPanel(new GridLayout(0, 1, 0, 4));
		answers.setOpaque(false);
		answers.setAlignmentX(LEFT_ALIGNMENT);
		answers.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
		JButton always = new JButton("Every time I log in");
		always.addActionListener(e -> plugin.chooseRecordOnLogin(true));
		JButton byHand = new JButton("Only when I press Start");
		byHand.addActionListener(e -> plugin.chooseRecordOnLogin(false));
		answers.add(always);
		answers.add(byHand);
		choice.add(answers);
		choice.add(text("You can change this later in the plugin's settings, under Record when you log in."));
		choice.setVisible(false);
		middle.add(choice);
		middle.add(Box.createVerticalStrut(10));
		middle.add(files);
		middle.add(Box.createVerticalGlue());
		record.add(middle, BorderLayout.CENTER);

		actions.setOpaque(false);
		JButton folder = link("Folder path", this::folderDialog);
		folder.setToolTipText("View or change where new recordings and clips are saved.");
		retry.addActionListener(e -> plugin.retrySave());
		discard.addActionListener(e -> {
			if (JOptionPane.showConfirmDialog(this,
				"Throw away the recording that failed to save? You can't get it back.", "Discard recording",
				JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
			{
				plugin.discardSave();
			}
		});
		showRecover(false);
		JPanel foot = column();
		foot.add(actions);
		accountText.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		accountAction = link("Connect", () -> {
			if (accountShown.startsWith("connected")) { plugin.disconnectAccount(); }
			else if (accountShown.startsWith("guest") && agreesToConnect()) { plugin.connectAccount(); }
		});
		foot.add(ends(accountText, accountAction));
		foot.add(ends(webhookStatus, link("Webhooks…", () -> {
			WebhookPanel.show(this, plugin.webhooks());
			drawn = "";
			render();
		})));
		record.add(foot, BorderLayout.SOUTH);

		JPanel display = new JPanel(new BorderLayout());
		display.setOpaque(false);
		tabs = new MaterialTabGroup(display);
		tabs.setLayout(new GridLayout(1, 2));
		recordTab = new MaterialTab("Record", tabs, record);
		JPanel watch = new JPanel(new BorderLayout(0, 10));
		watch.setOpaque(false);
		watch.add(plugin.viewer().panel(), BorderLayout.NORTH);
		watch.add(recent, BorderLayout.CENTER);
		watchTab = new MaterialTab("Watch", tabs, watch);
		tabs.addTab(recordTab);
		tabs.addTab(watchTab);
		tabs.select(recordTab);
		JPanel header = new JPanel(new BorderLayout(0, 6));
		header.setOpaque(false);
		header.add(tabs, BorderLayout.NORTH);
		partyCard.setLayout(new BoxLayout(partyCard, BoxLayout.Y_AXIS));
		partyCard.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		partyCard.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		partyCard.setVisible(false);
		header.add(partyCard, BorderLayout.CENTER);
		add(header, BorderLayout.NORTH);
		add(display, BorderLayout.CENTER);
		JButton studio = link("Open Studio", () -> LinkBrowser.browse(MccrFileRecorder.STUDIO_URL));
		studio.setToolTipText("Opens Studio in your browser. Drag a recording into it.");
		JButton discord = link("Discord", () -> LinkBrowser.browse(DISCORD_URL));
		discord.setToolTipText("Join the Embertide Discord for questions, bugs and sharing clips.");
		JPanel footer = new JPanel(new BorderLayout(4, 0));
		footer.setOpaque(false);
		footer.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ColorScheme.MEDIUM_GRAY_COLOR));
		footer.add(folder, BorderLayout.WEST);
		footer.add(studio, BorderLayout.CENTER);
		footer.add(discord, BorderLayout.EAST);
		for (JButton action : List.of(folder, studio, discord)) { action.setForeground(ColorScheme.LIGHT_GRAY_COLOR); }
		add(footer, BorderLayout.SOUTH);

		refresh = new Timer(500, e -> render());
		refresh.setInitialDelay(0);
		render();
	}

	private void folderDialog()
	{
		Filepath current = plugin.recordingFolder();
		if (current == null)
		{
			JOptionPane.showMessageDialog(this, "The recording folder is not ready yet.");
			return;
		}
		JTextArea path = new JTextArea(current.toString());
		path.setEditable(false);
		path.setLineWrap(true);
		path.setColumns(42);
		path.setRows(3);
		path.selectAll();
		Object[] details = {path,
			"New clips and recording parts go here. Existing files stay in place.",
			"Choose an external folder again each time you start RuneLite.",
			" ",
			"Desktop Studio finds the default folder and your selected subfolder.",
			"For external folders, use Add folder in Studio under Settings > Recording.",
			"In a browser, drag the .e4d file into Studio or choose Open a file."};
		String[] options = {"Choose folder…", "Use default", "Close"};
		int choice = JOptionPane.showOptionDialog(this, details, "Recording folder", JOptionPane.DEFAULT_OPTION,
			JOptionPane.PLAIN_MESSAGE, null, options, options[2]);
		if (choice == 1) plugin.chooseFolder(plugin.defaultFolder());
		if (choice != 0) return;
		List<Filepath> selected = new Filepath.Chooser().setIsOpen().setAcceptsDirectories()
			.setDialogTitle("Save new clips and recordings here").setCurrentDirectory(current).showDialog(this);
		if (selected != null && selected.size() == 1) plugin.chooseFolder(selected.get(0));
	}

	void showUploads()
	{
		tabs.select(recordTab);
		render();
	}

	private void render()
	{
		drawParty();
		EmbertidePlugin.PanelState state = plugin.panelState();
		boolean live = state.headline.startsWith("Recording");
		String heading = "Not recording".equals(state.headline) ? (state.canClip ? "Buffering" : "Idle") : state.headline;
		if (!heading.equals(headline.getText()))
		{
			headline.setText(heading);
			headline.setIcon(live ? PanelIcon.RECORD : null);
			headline.setForeground(live ? Color.WHITE : ColorScheme.LIGHT_GRAY_COLOR);
		}
		headline.setToolTipText(live ? partName(state.current, state.headline) :
			state.canClip ? "Keeping recent play in memory for clips." : state.headline);
		if (!state.text.equals(status.getText()))
		{
			status.setText(state.text);
		}
		if (choice.isVisible() != state.askLoginChoice)
		{
			choice.setVisible(state.askLoginChoice);
		}
		toggle.setText(state.recording ? "Stop" : "Start recording");
		toggle.setEnabled(state.canToggle);
		manualBuffer.setVisible(state.showManualBuffer);
		manualBuffer.setSelected(state.manualBuffer);
		audio.update(state);
		microphoneReminder.setVisible(state.showManualBuffer && state.microphoneEnabled && !state.manualBuffer);
		clip.setEnabled(state.canClip);
		boolean off = state.showManualBuffer && !state.manualBuffer;
		int before = state.canClip ? state.clipHistory : state.clipBefore;
		String length = before >= 60 ? clock(before) : before + "s";
		timing.setText(off ? "Clip buffer off" : length + " before · " + state.clipAfter + "s after");
		timing.setToolTipText(off ? null : "<html>You asked for " + state.clipBefore + "s before the event.<br>"
			+ (state.canClip ? "You can save " + state.clipHistory + "s of recent play." : "Buffering starts when you play.") + "</html>");
		boolean filling = state.canClip && state.clipAvailable >= 0 && state.clipAvailable < state.clipTarget;
		history.setVisible(filling);
		if (filling)
		{
			history.setText("Buffer " + clock(state.clipAvailable) + " / " + clock(state.clipTarget));
			history.setToolTipText("Available play for the longest enabled clip. Busy scenes can shorten the history.");
		}
		String action = state.canClip ? "Save recent play from the clip buffer."
			: off ? "Turn on Manual clip buffer first." : "Waiting for login and buffered play.";
		String shortcut = state.clipHotkey == null || Keybind.NOT_SET.equals(state.clipHotkey)
			? "Set Clip that hotkey in plugin settings." : "Press " + state.clipHotkey + " to save a clip.";
		clip.setToolTipText("<html>" + action + "<br>" + shortcut + "</html>");
		status.setVisible(!state.text.isEmpty());
		showRecover(plugin.canRecover());
		drawAccount(state);
		ClipWebhooks routes = plugin.webhooks();
		int count = routes == null ? 0 : routes.routes().size();
		webhookStatus.setText(count == 0 ? "Off" : count + (count == 1 ? " destination" : " destinations"));
		webhookStatus.setForeground(count == 0 ? ColorScheme.LIGHT_GRAY_COLOR : ColorScheme.BRAND_ORANGE);
		drawFiles(state);
	}

	private void drawParty()
	{
		PartyReplay replay = plugin.partyReplay();
		PartyReplay.View state = replay == null ? null : replay.view();
		if (state == partyView) return;
		partyView = state;
		confirming = null;
		partyCard.removeAll();
		boolean visible = state != null && state.stage != PartyReplay.Stage.IDLE;
		partyCard.setVisible(visible);
		if (visible)
		{
			partyCard.add(heading("Party replay"));
			partyCard.add(words(state.text, ColorScheme.LIGHT_GRAY_COLOR));
			partyCard.add(Box.createVerticalStrut(6));
			String stop = "Dismiss";
			switch (state.stage)
			{
				case INVITED:
					partyButton("Watch replay", () -> plugin.partyAction(state, false));
					partyButton("Watch together", () -> plugin.partyAction(state, true));
					break;
				case UPLOADING:
				case WAITING:
					stop = "Cancel";
					break;
				case HOST:
					stop = "Stop sharing";
					tabs.select(watchTab);
					break;
				case FOLLOWING:
				case SOLO:
					boolean following = state.stage == PartyReplay.Stage.FOLLOWING;
					partyButton(following ? "Watch independently" : "Follow host", () -> plugin.partyAction(state, !following));
					stop = "Leave session";
					tabs.select(watchTab);
					break;
				default:
					break;
			}
			partyCard.add(link(stop, () -> plugin.partyAction(state, null)));
		}
		partyCard.revalidate();
		partyCard.repaint();
	}

	private void partyButton(String label, Runnable action)
	{
		JButton button = new JButton(label);
		button.setAlignmentX(LEFT_ALIGNMENT);
		button.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, 26));
		button.addActionListener(e -> action.run());
		partyCard.add(button);
		partyCard.add(Box.createVerticalStrut(4));
	}

	private void drawFiles(EmbertidePlugin.PanelState panel)
	{
		PartyReplay party = plugin.partyReplay();
		if (confirming != null && (party == null || party.audience() != confirmed)) { confirming = null; }
		long now = System.currentTimeMillis();
		StringBuilder key = new StringBuilder().append(allParts).append(allClips);
		for (EmbertidePlugin.SavedFile file : panel.saved) { key.append('|').append(file.name); }
		Set<EmbertidePlugin.SavedFile> removable = new LinkedHashSet<>();
		for (EmbertidePlugin.SavedFile file : panel.clips)
		{
			if (file == panel.pin) { continue; }
			ClipLinks.State state = plugin.linkState(file.name);
			if (file.name.equals(deleting) && state.kind != ClipLinks.Kind.READY) { deleting = null; }
			if (!RecordingPin.matches(panel.pin, file) && !state.pending()
				&& !file.name.equals(deleting) && !file.name.equals(confirming)) removable.add(file);
			key.append("|c").append(file.name).append(':').append(linkWords(state, now)).append(state.screen)
				.append(state.hasMicrophone).append(state.voiceIncluded);
		}
		if (pin != panel.pin || !panel.clips.equals(recentClips)
			|| !clearable.equals(removable) || hasClearedClips != panel.hasClearedClips)
		{
			pin = panel.pin;
			recentClips = panel.clips;
			clearable = removable;
			hasClearedClips = panel.hasClearedClips;
			drawRecent();
			drawn = "";
		}
		key.append("|d").append(deleting).append("|m").append(expanded);
		for (ClipLinks.Kept link : panel.linksOnly)
		{
			ClipLinks.State state = plugin.linkState(link.name);
			if (link.name.equals(deleting) && (state.kind != ClipLinks.Kind.READY || link.ownerKey == null)) deleting = null;
			key.append("|link").append(link.name).append(':').append(linkWords(state, now))
				.append(link.ownerKey != null).append(link.voiceIncluded);
		}
		key.append("|party").append(partyView == null ? "" : partyView.stage).append(confirming);
		String next = key.toString();
		if (next.equals(drawn)) { return; }
		drawn = next;
		files.removeAll();
		if (!recentClips.isEmpty() || hasClearedClips) files.add(recentHeading());
		addFiles(recentClips, allClips, () -> allClips = !allClips, now);
		if (!panel.saved.isEmpty()) files.add(heading("This session"));
		addFiles(panel.saved, allParts, () -> allParts = !allParts, now);
		if (!panel.linksOnly.isEmpty()) files.add(heading("Shared links"));
		for (int i = panel.linksOnly.size() - 1; i >= 0; i--)
		{
			ClipLinks.Kept link = panel.linksOnly.get(i);
			EmbertidePlugin.SavedFile entry = new EmbertidePlugin.SavedFile(link.name, link.seconds, link.title);
			JPanel card = column();
			card.add(titleLine(entry));
			ClipLinks.State state = plugin.linkState(link.name);
			if (state.kind == ClipLinks.Kind.READY)
			{
				card.add(links(link("Copy link", () -> plugin.copyExistingLink(link.name, link.title)),
					link("Open link", () -> plugin.openLink(link.name))));
				if (link.voiceIncluded) card.add(words("Link includes voice", ColorScheme.BRAND_ORANGE));
				if (link.ownerKey != null) guestActions(card, entry);
			}
			else if (state.kind == ClipLinks.Kind.EXPIRED)
			{
				card.add(link("Check link", () -> plugin.copyExistingLink(link.name, link.title)));
			}
			card.add(new JLabel(linkWords(state, now)));
			files.add(fitHeight(card));
			files.add(Box.createVerticalStrut(5));
		}
		files.revalidate();
		files.repaint();
	}

	private JPanel recentHeading()
	{
		JButton clear = null, restore = null;
		Set<EmbertidePlugin.SavedFile> targets = clearable;
		if (!targets.isEmpty())
		{
			clear = headingAction("Clear", () -> {
				plugin.clearRecentClips(targets);
				allClips = allRecent = false;
				if (expanded != null && targets.stream().anyMatch(file -> file.name.equals(expanded))) expanded = null;
				render();
			});
			clear.setToolTipText("<html>Hide unpinned clips, including earlier ones.<br>Keep files, links and pending actions.</html>");
		}
		if (hasClearedClips)
		{
			restore = headingAction("Restore", () -> { plugin.restoreRecentClips(); render(); });
			restore.setToolTipText("Show cleared clips on both tabs again.");
		}
		return ends(heading("Recent clips"), links(restore, clear));
	}

	/** Leave room for both actions beside the title at RuneLite's standard panel width. */
	private static JButton headingAction(String label, Runnable action)
	{
		JButton button = link(label, action);
		button.setFont(button.getFont().deriveFont(13f));
		button.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
		return button;
	}

	private void removeRecent(EmbertidePlugin.SavedFile file)
	{
		plugin.clearRecentClips(List.of(file));
		if (file.name.equals(expanded)) expanded = null;
		render();
	}

	private void addFiles(List<EmbertidePlugin.SavedFile> group, boolean all, Runnable toggle, long now)
	{
		if (group.isEmpty()) { return; }
		int hidden = 0;
		for (int i = group.size() - 1; i >= 0; i--)
		{
			EmbertidePlugin.SavedFile file = group.get(i);
			ClipLinks.State state = file.title == null || file == pin ? null : plugin.linkState(file.name);
			// A new clip must never hide a decision in progress.
			if (!all && i < group.size() - PREVIEW_COUNT && !file.name.equals(confirming)
				&& !file.name.equals(deleting) && !file.name.equals(expanded)
				&& (state == null || state.kind == ClipLinks.Kind.NONE || state.kind == ClipLinks.Kind.READY || state.kind == ClipLinks.Kind.EXPIRED))
			{
				hidden++;
				continue;
			}
			files.add(clipCard(file, state, now));
			files.add(Box.createVerticalStrut(5));
		}
		moreFiles(files, all, group.size(), hidden, () -> { toggle.run(); render(); });
	}

	private static void moreFiles(JPanel panel, boolean all, int size, int hidden, Runnable action)
	{
		if (hidden > 0 || (all && size > PREVIEW_COUNT))
		{
			panel.add(link(all ? "Show fewer" : "Show " + hidden + " earlier", action));
		}
	}

	private void drawRecent()
	{
		recent.removeAll();
		int count = recentClips.size();
		if (count > 0 || hasClearedClips) { recent.add(recentHeading()); }
		int hidden = allRecent ? 0 : Math.max(0, count - PREVIEW_COUNT);
		for (int i = count - 1; i >= hidden; i--)
		{
			EmbertidePlugin.SavedFile file = recentClips.get(i);
			JButton row = new JButton();
			row.setLayout(new BorderLayout(6, 0));
			row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			row.setBorder(BorderFactory.createEmptyBorder(12, 9, 12, 9));
			row.setAlignmentX(LEFT_ALIGNMENT);
			row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
			row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			row.getAccessibleContext().setAccessibleName("Watch " + file.title);
			row.setToolTipText(file.title);
			row.add(new JLabel(PanelIcon.PLAY), BorderLayout.WEST);
			row.add(titleLine(file), BorderLayout.CENTER);
			row.addActionListener(e -> watch(file));
			if (clearable.contains(file))
			{
				JButton remove = link("", () -> removeRecent(file));
				remove.setIcon(PanelIcon.DISMISS);
				remove.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
				remove.setToolTipText("Remove from Recent clips. Keep the file and any link.");
				remove.getAccessibleContext().setAccessibleName("Remove " + file.title + " from Recent clips");
				recent.add(ends(row, remove));
			}
			else recent.add(row);
			recent.add(Box.createVerticalStrut(5));
		}
		moreFiles(recent, allRecent, count, hidden, () -> { allRecent = !allRecent; drawRecent(); });
		recent.revalidate();
		recent.repaint();
	}

	/** A part by the time it began, from its file name ("osrs-20261031-2131-…" reads "From 21:31"). */
	static String partName(String file, String otherwise)
	{
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(?:mic-)?osrs-\\d{8}-(\\d{2})(\\d{2})").matcher(file);
		return m.find() ? "From " + m.group(1) + ":" + m.group(2) : otherwise;
	}

	static String clock(double seconds)
	{
		int s = (int) Math.max(0, seconds);
		return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	private static JPanel heading(String words)
	{
		JLabel heading = new JLabel(words);
		heading.setFont(heading.getFont().deriveFont(Font.BOLD));
		heading.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		heading.setAlignmentX(LEFT_ALIGNMENT);
		heading.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
		JPanel row = new JPanel(new BorderLayout(8, 0));
		row.setOpaque(false);
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.add(heading, BorderLayout.WEST);
		JSeparator rule = new JSeparator();
		rule.setForeground(ColorScheme.MEDIUM_GRAY_COLOR);
		Box middle = Box.createVerticalBox();
		middle.add(Box.createVerticalStrut(heading.getFontMetrics(heading.getFont()).getHeight() / 2));
		middle.add(rule);
		row.add(middle, BorderLayout.CENTER);
		return fitHeight(row);
	}

	private void watch(EmbertidePlugin.SavedFile file)
	{
		if (file.path == null) plugin.viewer().load(file.name, file.title);
		else plugin.viewer().load(file.path, file.title);
		// The group swaps the content; MaterialTab.select() alone only restyles the tab.
		tabs.select(watchTab);
	}

	private void drawAccount(EmbertidePlugin.PanelState state)
	{
		String key = state.connected ? "connected " + state.usedBytes / 10_000_000 + "/" + state.quotaBytes : state.connecting ? "connecting" : "guest";
		if (key.equals(accountShown)) { return; }
		accountShown = key;
		accountAction.setVisible(state.connected || !state.connecting);
		if (state.connected)
		{
			accountText.setText(gigabytes(state.usedBytes) + " of " + gigabytes(state.quotaBytes) + " GB used");
			accountText.setToolTipText("Clips you upload are kept in your Embertide account. You can turn their links off there.");
			accountAction.setText("Disconnect");
			accountAction.setToolTipText("Switch to guest uploads. Also remove the game from Connected games on embertide.gg.");
		}
		else if (state.connecting)
		{
			accountText.setText("Confirm in your browser");
			accountText.setToolTipText(null);
			accountAction.setText("");
		}
		else
		{
			accountText.setText("Guest · 7-day links");
			accountText.setToolTipText("Guest clips expire 7 days after the upload starts. Connect to keep clips in your Embertide account.");
			accountAction.setText("Connect");
			accountAction.setToolTipText("Opens embertide.gg, where you sign in and confirm. Your clips are then kept in your account (1 GB).");
		}
	}

	static String gigabytes(long bytes)
	{
		return String.format(Locale.ROOT, "%.1f", bytes / 1_073_741_824.0);
	}

	/** What a clip row says about its link: short, so it fits beside the clip's actions. */
	static String linkWords(ClipLinks.State state, long now)
	{
		switch (state.kind)
		{
			case CHECKING: return "Checking clip…";
			case ASKING: return "Confirm upload";
			case UPLOADING: return "Uploading " + state.percent + "%";
			case READY: return state.permanent() ? "Link stays on" :
				"Link expires in " + state.left(now).replace("less than an hour", "<1 hour").replace(" left", "");
			case EXPIRED: return "Link may have expired";
			case VERIFYING: return "Checking link…";
			case UNAVAILABLE: return "Link unavailable";
			case FAILED: return "Didn't upload";
			default: return "";
		}
	}

	private boolean canShareWithParty()
	{
		return partyView != null && partyView.stage == PartyReplay.Stage.IDLE;
	}

	/** What sharing with the party sends, asked in the clip's card once its Share with party is pressed. */
	private void partyQuestion(JPanel card, EmbertidePlugin.SavedFile file)
	{
		if (!canShareWithParty() || !file.name.equals(confirming)) { return; }
		card.add(Box.createVerticalStrut(8));
		PartyReplay.Audience audience = confirmed;
		if (audience == null || audience.peers.isEmpty())
		{
			card.add(words("Join a RuneLite party with another player first. Both of you need this plugin.", ColorScheme.LIGHT_GRAY_COLOR));
			card.add(Box.createVerticalStrut(4));
		}
		else
		{
			int count = audience.peers.size();
			card.add(words("Invite " + count + (count == 1 ? " other member?" : " other members?")
				+ " Upload a copy to embertide.gg without your interface, clicks or any chat. This service is separate from RuneLite and receives your IP address."
				+ " When you stop, we ask Embertide to delete the copy. It expires in 7 days. Viewers can keep copies.", ColorScheme.BRAND_ORANGE));
			card.add(link("What does my party see?", () -> LinkBrowser.browse(EmbertideConfig.PARTY_GUIDE)));
			card.add(Box.createVerticalStrut(6));
			JButton send = new JButton("Send invitation");
			send.setAlignmentX(LEFT_ALIGNMENT);
			send.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, send.getPreferredSize().height));
			send.addActionListener(e -> {
				confirming = null;
				plugin.shareParty(audience, file.name);
				render();
			});
			card.add(send);
			card.add(Box.createVerticalStrut(6));
		}
		card.add(link("Cancel", () -> { confirming = null; render(); }));
	}

	private JPanel titleLine(EmbertidePlugin.SavedFile file)
	{
		JLabel title = new JLabel();
		title.putClientProperty("html.disable", true);
		title.setText(file.title != null ? file.title : partName(file.name, "Part"));
		title.setForeground(Color.WHITE);
		if (RecordingPin.matches(pin, file))
		{
			title.setIcon(PanelIcon.PIN);
			title.setToolTipText("Pinned to Recent clips");
		}
		JLabel length = new JLabel(file.seconds > 0 ? clock(file.seconds) : "");
		length.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		if (!file.hasMicrophone) { return ends(title, length); }
		JLabel mic = new JLabel("MIC");
		mic.setForeground(ColorScheme.BRAND_ORANGE);
		mic.setFont(mic.getFont().deriveFont(Font.BOLD, 11f));
		mic.getAccessibleContext().setAccessibleName("Microphone audio in local file");
		mic.setToolTipText("<html>The local file contains microphone<br>audio. Sharing it is a separate choice.</html>");
		return ends(title, ends(mic, length));
	}

	/** Finished recording parts have the same playback and party actions as clips, but no public link. */
	private JPanel clipCard(EmbertidePlugin.SavedFile file, ClipLinks.State state, long now)
	{
		JPanel card = column();
		card.setOpaque(true);
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setBorder(BorderFactory.createEmptyBorder(7, 9, 7, 9));
		JPanel title = titleLine(file);
		title.setToolTipText(file.title == null ? file.name : file.title);
		card.add(title);
		JButton open = link("Watch", () -> watch(file));
		open.setToolTipText("Watch in a floating window.");
		// A shortcut added from disk has no upload or party history.
		if (file == pin)
		{
			JButton unpin = link("Unpin", () -> plugin.togglePin(file.name, file.title));
			unpin.setToolTipText("Remove the shortcut and keep the recording.");
			card.add(ends(open, unpin));
			return fitHeight(card);
		}
		boolean ready = state != null && state.kind == ClipLinks.Kind.READY;
		boolean failed = state != null && state.kind == ClipLinks.Kind.FAILED;
		JButton primary = null;
		if (ready)
		{
			primary = link("Copy link", () -> plugin.copyExistingLink(file.name, file.title));
		}
		else if (state != null && state.kind == ClipLinks.Kind.EXPIRED)
		{
			primary = link("Check link", () -> plugin.copyExistingLink(file.name, file.title));
			primary.setToolTipText("Check if the link still works and copy it if it does.");
		}
		else if (state != null && state.kind == ClipLinks.Kind.UNAVAILABLE)
		{
			primary = link("Upload again", () -> plugin.shareClip(file.name, file.title));
			primary.setToolTipText("Upload a new copy and create a new link anyone can open.");
		}
		else if (state != null && (failed || state.kind == ClipLinks.Kind.NONE))
		{
			primary = link(failed ? "Retry" : "Upload", () -> plugin.shareClip(file.name, file.title));
			primary.setToolTipText(failed ? state.reason : "Upload this clip to embertide.gg and copy a link anyone can open.");
		}
		JButton more = null;
		boolean canDelete = file.path != null && (state == null || !state.pending());
		if ((ready || canShareWithParty() || clearable.contains(file) || canDelete)
			&& !file.name.equals(confirming) && !file.name.equals(deleting))
		{
			more = link("", () -> { expanded = file.name.equals(expanded) ? null : file.name; render(); });
			more.setIcon(PanelIcon.MORE);
			more.setContentAreaFilled(file.name.equals(expanded));
			more.setToolTipText(file.name.equals(expanded) ? "Hide actions" : "More actions");
			more.getAccessibleContext().setAccessibleName(more.getToolTipText());
		}
		card.add(ends(links(open, primary), more));
		ClipWebhooks routes = plugin.webhooks();
		int destinations = routes == null ? 0 : routes.destinations(file.delivery);
		if (destinations > 0 && !ready)
		{
			card.add(words("Uploading sends this link to " + destinations + (destinations == 1 ? " webhook." : " webhooks."),
				ColorScheme.BRAND_ORANGE));
		}
		if (state != null && state.kind != ClipLinks.Kind.NONE)
		{
			JLabel meta = new JLabel(linkWords(state, now));
			meta.setAlignmentX(LEFT_ALIGNMENT);
			meta.setForeground(failed ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
			if (ready) { meta.setIcon(PanelIcon.LINK); }
			if (failed) { meta.setToolTipText(state.reason); }
			if (ready)
			{
				meta.setToolTipText(state.permanent() ? "Anyone with the link can watch until you turn it off in your account."
					: "Anyone with the link can watch until "
					+ DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(state.expiresAt)) + ".");
			}
			card.add(meta);
			if (ready && state.hasMicrophone)
			{
				card.add(words(state.voiceIncluded ? "Link includes voice" : "Link excludes voice",
					state.voiceIncluded ? ColorScheme.BRAND_ORANGE : ColorScheme.LIGHT_GRAY_COLOR));
			}
			if (state.kind == ClipLinks.Kind.ASKING) { card.add(question(file, state)); }
		}
		if ((more != null && file.name.equals(expanded)) || file.name.equals(deleting))
		{
			secondaryActions(card, file, ready, canDelete);
		}
		partyQuestion(card, file);
		return fitHeight(card);
	}

	private void secondaryActions(JPanel card, EmbertidePlugin.SavedFile file, boolean ready, boolean canDelete)
	{
		ClipLinks.Kept kept = ready ? plugin.keptLink(file.name) : null;
		boolean own = kept != null && kept.ownerKey != null;
		card.add(Box.createVerticalStrut(4));
		JPanel rule = new JPanel(null);
		rule.setBackground(ColorScheme.MEDIUM_GRAY_COLOR);
		rule.setPreferredSize(new Dimension(0, 1));
		rule.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
		rule.setAlignmentX(LEFT_ALIGNMENT);
		card.add(rule);
		card.add(Box.createVerticalStrut(4));
		if (own && file.name.equals(deleting))
		{
			guestActions(card, file);
			return;
		}
		if (canShareWithParty())
		{
			card.add(link("Share with party", () -> {
				PartyReplay replay = plugin.partyReplay();
				if (replay == null) { return; }
				expanded = null;
				confirming = file.name;
				confirmed = replay.audience();
				render();
			}));
		}
		if (ready)
		{
			card.add(link("Open link", () -> { expanded = null; plugin.openLink(file.name); render(); }));
		}
		if (clearable.contains(file))
		{
			JButton remove = link("Remove from list", () -> removeRecent(file));
			remove.setToolTipText("Hide this clip on both tabs. Keep the file and any link.");
			card.add(remove);
		}
		if (canDelete)
		{
			JButton delete = link("Delete local…", () -> {
				expanded = null;
				render();
				plugin.viewer().choose(this, file.path);
			});
			delete.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			delete.setToolTipText("<html>Review the file before deleting it.<br>Shared links stay active.</html>");
			card.add(delete);
		}
		if (own) guestActions(card, file);
	}

	private void guestActions(JPanel card, EmbertidePlugin.SavedFile file)
	{
		if (file.name.equals(deleting))
		{
			card.add(words("Delete this link for everyone? Local files stay on your computer.", Color.WHITE));
			JButton remove = link("Delete link", () -> { deleting = null; plugin.deleteLink(file.name, file.title); render(); });
			remove.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			card.add(links(remove, link("Keep", () -> { deleting = null; render(); })));
		}
		else
		{
			card.add(link("Save to account", () -> { expanded = null; plugin.saveToAccount(file.name); render(); }));
			JButton remove = link("Delete link…", () -> { expanded = null; deleting = file.name; render(); });
			remove.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			card.add(remove);
		}
	}

	/** The warning and interface choice share a single confirmation. */
	private JPanel question(EmbertidePlugin.SavedFile file, ClipLinks.State state)
	{
		JPanel box = column();
		box.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
		if (!plugin.uploadAgreed())
		{
			box.add(words(EmbertideConfig.UPLOAD_WARNING, ColorScheme.BRAND_ORANGE));
		}
		box.add(sharingGuide());
		box.add(Box.createVerticalStrut(6));
		JCheckBox microphone = new JCheckBox("Include microphone audio");
		if (state.hasMicrophone)
		{
			microphone.setOpaque(false);
			microphone.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			microphone.setAlignmentX(LEFT_ALIGNMENT);
			box.add(microphone);
			box.add(words("For this upload only. Anyone with the link can hear your microphone if you include it.",
				ColorScheme.BRAND_ORANGE));
			box.add(Box.createVerticalStrut(6));
		}
		JCheckBox remember = new JCheckBox("Remember choice");
		// Full-width buttons, one under the other: side by side, their words do not fit the panel.
		JPanel buttons = new JPanel(new java.awt.GridLayout(0, 1, 0, 4));
		buttons.setOpaque(false);
		buttons.setAlignmentX(LEFT_ALIGNMENT);
		if (state.screen == ClipLinks.Screen.ASK)
		{
			box.add(words("Include your game interface and clicks? This can show your inventory, worn items, "
				+ "bank and chatbox. Recorded public chat stays in the scene either way.", ColorScheme.LIGHT_GRAY_COLOR));
			box.add(Box.createVerticalStrut(6));
			JButton scene = new JButton(state.hasMicrophone ? "Upload without interface" : "Upload the scene only");
			scene.addActionListener(e -> plugin.answerLink(file.name, file.title, false, remember.isSelected(), microphone.isSelected()));
			JButton both = new JButton("Upload with my interface");
			both.addActionListener(e -> plugin.answerLink(file.name, file.title, true, remember.isSelected(), microphone.isSelected()));
			buttons.add(scene);
			buttons.add(both);
		}
		else
		{
			boolean include = state.screen == ClipLinks.Screen.INCLUDE;
			box.add(words(include ? "This upload includes any recorded interface and clicks. Viewers may see your bank."
				: "This upload excludes your interface and clicks. Recorded public chat stays in the scene.", ColorScheme.LIGHT_GRAY_COLOR));
			box.add(Box.createVerticalStrut(6));
			JButton upload = new JButton("Upload and copy link");
			upload.addActionListener(e -> plugin.answerLink(file.name, file.title, include, false, microphone.isSelected()));
			buttons.add(upload);
		}
		fitHeight(buttons);
		box.add(buttons);
		box.add(Box.createVerticalStrut(4));
		JPanel bottom = new JPanel(new BorderLayout());
		bottom.setOpaque(false);
		bottom.setAlignmentX(LEFT_ALIGNMENT);
		if (state.screen == ClipLinks.Screen.ASK)
		{
			remember.setOpaque(false);
			remember.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			remember.setToolTipText("<html>Remember only the interface choice.<br>Change it under Always clip in the<br>plugin settings.</html>");
			bottom.add(remember, BorderLayout.WEST);
		}
		bottom.add(link("Cancel", () -> plugin.answerLink(file.name, file.title, null, false, false)), BorderLayout.EAST);
		fitHeight(bottom);
		box.add(bottom);
		box.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
		return box;
	}

	/** Wrapped words; a width in the HTML gives the label its wrapped height up front, which the row's fixed height needs. */
	private static JLabel words(String text, java.awt.Color colour)
	{
		JLabel words = new JLabel("<html><body style='width:155px'>" + text + "</body></html>");
		if (colour != null) { words.setForeground(colour); }
		words.setAlignmentX(LEFT_ALIGNMENT);
		return words;
	}

	/** Connecting talks to embertide.gg too: the same warning as an upload, once, before anything is sent. */
	private boolean agreesToConnect()
	{
		if (plugin.uploadAgreed()) { return true; }
		Object[] message = {words(EmbertideConfig.CONNECT_WARNING, null), sharingGuide()};
		boolean yes = JOptionPane.showConfirmDialog(this, message, "Connect to Embertide",
			JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE) == JOptionPane.OK_OPTION;
		if (yes) { plugin.agreeToUploads(); }
		return yes;
	}

	private static JButton sharingGuide()
	{
		return link("What gets shared?", () -> LinkBrowser.browse(EmbertideConfig.SHARING_GUIDE));
	}

	/** BoxLayout stretches a row or card to the height it is given; its own height is all it needs. */
	private static JPanel fitHeight(JPanel panel)
	{
		panel.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
		return panel;
	}

	/** One line with a label at its left edge and, when there is one, another at its right. */
	private static JPanel ends(JComponent left, JComponent right)
	{
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		line.add(left, BorderLayout.CENTER);
		if (right != null) { line.add(right, BorderLayout.EAST); }
		return fitHeight(line);
	}

	/** One line of links from the left edge, leaving out any that are null. */
	private static JPanel links(JButton... links)
	{
		JPanel line = new JPanel();
		line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		for (JButton link : links)
		{
			if (link == null) { continue; }
			if (line.getComponentCount() > 0) { line.add(Box.createHorizontalStrut(15)); }
			line.add(link);
		}
		return fitHeight(line);
	}

	private static JPanel column()
	{
		JPanel panel = new JPanel();
		panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
		panel.setOpaque(false);
		panel.setAlignmentX(LEFT_ALIGNMENT);
		return panel;
	}

	private static JButton link(String label, Runnable action)
	{
		JButton link = new JButton(label);
		link.setForeground(ColorScheme.BRAND_ORANGE);
		link.setContentAreaFilled(false);
		link.setOpaque(false);
		link.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
		link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		link.setAlignmentX(LEFT_ALIGNMENT);
		link.addActionListener(e -> action.run());
		return link;
	}

	private void showRecover(boolean recover)
	{
		if (Boolean.valueOf(recover).equals(recoverShown))
		{
			return;
		}
		recoverShown = recover;
		actions.removeAll();
		if (recover)
		{
			actions.add(retry);
			actions.add(discard);
		}
		actions.setVisible(recover);
		actions.revalidate();
	}

	/** Read-only text whose caret never scrolls the sidebar when the text changes. */
	private static JTextArea text(String content)
	{
		JTextArea area = new JTextArea(content);
		area.setEditable(false);
		area.setFocusable(false);
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setOpaque(false);
		// The look and feel's text margin would indent text past the buttons and links.
		area.setBorder(BorderFactory.createEmptyBorder());
		area.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		area.setAlignmentX(LEFT_ALIGNMENT);
		((DefaultCaret) area.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
		return area;
	}

	@Override
	public void onActivate()
	{
		audio.activate();
		refresh.start();
	}

	@Override
	public void onDeactivate()
	{
		audio.deactivate();
		refresh.stop();
	}

	void dispose()
	{
		onDeactivate();
	}
}

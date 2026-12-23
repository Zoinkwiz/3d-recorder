package gg.embertide.runelite;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.swing.BorderFactory;
import java.awt.Color;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.text.DefaultCaret;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.ui.components.materialtabs.MaterialTab;
import net.runelite.client.ui.components.materialtabs.MaterialTabGroup;
import net.runelite.client.util.LinkBrowser;

public final class EmbertidePanel extends PluginPanel
{
	static final String DISCORD_URL = "https://discord.gg/XbGqAEubSR";
	private final JLabel headline = new JLabel("Not recording");
	private final JTextArea status = text("");
	private final JPanel files = new JPanel();
	private final JPanel partyCard = new JPanel();
	private PartyReplay.View partyView;
	private String confirming;
	private PartyReplay.Audience confirmed;
	/** The Embertide account clips upload to: connected or not, and the one thing to do about it. */
	private final JLabel accountText = new JLabel();
	private final JLabel accountAction = link("", () -> { });
	private String accountShown = "";
	/** The clip whose Delete was pressed: its row asks to be sure, in the panel, so play goes on. */
	private String deleting;
	private final JPanel choice = new JPanel();
	private final JButton toggle = new JButton("Stop recording");
	private final JButton clip = new JButton("Save last 20s");
	/** Parts shown before "Show N earlier"; every part once that is pressed. */
	static final int PARTS_SHOWN = 3;
	private boolean allParts;
	private final JButton retry = new JButton("Retry saving");
	private final JButton discard = new JButton("Discard unsaved recording");
	private final Timer refresh;
	private final MaterialTabGroup tabs;
	private final MaterialTab recordTab;
	private final MaterialTab watchTab;
	// GridLayout keeps room for hidden buttons, so Retry and Discard are added only while they apply.
	private final JPanel actions = new JPanel(new GridLayout(0, 1, 0, 6));
	// One above the other: side by side, neither label fits the panel.
	private final JPanel buttons = new JPanel(new GridLayout(0, 1, 0, 6));
	private Boolean recoverShown;
	private String drawn = "";
	private final EmbertidePlugin plugin;

	EmbertidePanel(EmbertidePlugin plugin)
	{
		this.plugin = plugin;
		setLayout(new BorderLayout(0, 8));
		setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel top = new JPanel();
		top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
		top.setOpaque(false);
		headline.setFont(headline.getFont().deriveFont(Font.BOLD, headline.getFont().getSize2D() + 2f));
		headline.setAlignmentX(LEFT_ALIGNMENT);
		headline.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
		headline.setToolTipText("Other players are recorded as unnamed figures.");
		top.add(headline);
		status.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
		top.add(status);
		buttons.setOpaque(false);
		buttons.setAlignmentX(LEFT_ALIGNMENT);
		toggle.addActionListener(e -> plugin.toggleRecording());
		clip.addActionListener(e -> plugin.clipThat());
		buttons.add(toggle);
		buttons.add(clip);
		top.add(buttons);
		JPanel record = new JPanel(new BorderLayout(0, 8));
		record.setOpaque(false);
		record.add(top, BorderLayout.NORTH);

		JPanel middle = new JPanel();
		middle.setLayout(new BoxLayout(middle, BoxLayout.Y_AXIS));
		middle.setOpaque(false);
		choice.setLayout(new BoxLayout(choice, BoxLayout.Y_AXIS));
		choice.setOpaque(false);
		choice.setAlignmentX(LEFT_ALIGNMENT);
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
		files.setLayout(new BoxLayout(files, BoxLayout.Y_AXIS));
		files.setOpaque(false);
		files.setAlignmentX(LEFT_ALIGNMENT);
		middle.add(files);
		middle.add(Box.createVerticalGlue());
		record.add(middle, BorderLayout.CENTER);

		actions.setOpaque(false);
		JLabel folder = link("Show my recordings", () -> {
			JTextArea path = new JTextArea(plugin.folderPath());
			path.setEditable(false);
			path.setLineWrap(true);
			path.setColumns(40);
			path.setRows(3);
			path.selectAll();
			JOptionPane.showMessageDialog(this, path, "Your recordings are here", JOptionPane.INFORMATION_MESSAGE);
		});
		folder.setToolTipText("Shows where your recordings are saved, so you can find them or drag one into Studio.");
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
		JPanel foot = new JPanel();
		foot.setLayout(new BoxLayout(foot, BoxLayout.Y_AXIS));
		foot.setOpaque(false);
		foot.add(actions);
		foot.add(Box.createVerticalStrut(8));
		accountText.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		accountText.setAlignmentX(LEFT_ALIGNMENT);
		foot.add(accountText);
		accountAction.setAlignmentX(LEFT_ALIGNMENT);
		accountAction.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				if (accountShown.startsWith("connected")) { plugin.disconnectAccount(); }
				else if (accountShown.startsWith("guest") && agreesToConnect()) { plugin.connectAccount(); }
			}
		});
		foot.add(accountAction);
		foot.add(Box.createVerticalStrut(8));
		folder.setAlignmentX(LEFT_ALIGNMENT);
		foot.add(folder);
		foot.add(studioLink("Open Studio"));
		record.add(foot, BorderLayout.SOUTH);

		JPanel display = new JPanel(new BorderLayout());
		display.setOpaque(false);
		tabs = new MaterialTabGroup(display);
		tabs.setLayout(new GridLayout(1, 2));
		recordTab = new MaterialTab("Record", tabs, record);
		watchTab = new MaterialTab("Watch", tabs, plugin.viewer().panel());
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
		JLabel discord = link("Join the Embertide Discord", () -> LinkBrowser.browse(DISCORD_URL));
		discord.setToolTipText("Opens our Discord invite in your browser: questions, bugs and what you made.");
		add(discord, BorderLayout.SOUTH);

		refresh = new Timer(500, e -> render());
		refresh.setInitialDelay(0);
		render();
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
		String shown = (live ? "● " : "") + state.headline;
		if (!shown.equals(headline.getText()))
		{
			headline.setText(shown);
			headline.setForeground(live ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
		}
		if (!state.text.equals(status.getText()))
		{
			status.setText(state.text);
		}
		if (choice.isVisible() != state.askLoginChoice)
		{
			choice.setVisible(state.askLoginChoice);
		}
		toggle.setText(state.recording ? "Stop recording" : "Start recording");
		toggle.setEnabled(state.canToggle);
		clip.setEnabled(state.canClip);
		String label = "Save last " + state.clipBefore + "s";
		if (!label.equals(clip.getText()))
		{
			clip.setText(label);
			clip.setToolTipText("Saves a recording of the last " + state.clipBefore + " seconds and the " + state.clipAfter
				+ " after you press it, whether you are recording or not. Your Clip that hotkey does the same.");
		}
		status.setVisible(!state.text.isEmpty());
		showRecover(plugin.canRecover());
		drawAccount(state);
		drawFiles(state.current, state.saved, state.clips);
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

	private void drawFiles(String current, List<EmbertidePlugin.SavedFile> saved, List<EmbertidePlugin.SavedFile> clips)
	{
		StringBuilder key = new StringBuilder(current).append('|').append(allParts);
		for (EmbertidePlugin.SavedFile file : saved) { key.append('|').append(file.name); }
		long now = System.currentTimeMillis();
		for (EmbertidePlugin.SavedFile file : clips) { key.append("|c").append(file.name).append(':').append(linkWords(plugin.linkState(file.name), now)); }
		key.append("|d").append(deleting);
		key.append("|party").append(partyView == null ? "" : partyView.stage).append(confirming);
		PartyReplay party = plugin.partyReplay();
		if (party != null && confirming != null && party.audience() != confirmed)
		{
			confirming = null;
			key.append("|changed");
		}
		if (key.toString().equals(drawn))
		{
			return;
		}
		drawn = key.toString();
		files.removeAll();
		if (!clips.isEmpty())
		{
			files.add(heading("Clips"));
			for (int i = clips.size() - 1; i >= 0; i--)
			{
				EmbertidePlugin.SavedFile file = clips.get(i);
				files.add(clipCard(file, plugin.linkState(file.name), now));
				files.add(Box.createVerticalStrut(6));
			}
			files.add(Box.createVerticalStrut(6));
		}
		if (!current.isEmpty() || !saved.isEmpty())
		{
			files.add(heading("This session"));
			if (!current.isEmpty())
			{
				files.add(fitHeight(card(partName(current, "Now"), "recording")));
				files.add(Box.createVerticalStrut(6));
			}
			int shown = 0;
			for (int i = saved.size() - 1; i >= 0 && (allParts || shown < PARTS_SHOWN); i--, shown++)
			{
				EmbertidePlugin.SavedFile file = saved.get(i);
				JPanel card = card(partName(file.name, "Part"), clock(file.seconds));
				card.add(clipLinks(file, null));
				partyQuestion(card, file);
				files.add(fitHeight(card));
				files.add(Box.createVerticalStrut(6));
			}
			int hidden = saved.size() - shown;
			if (hidden > 0)
			{
				files.add(link("Show " + hidden + " earlier", () -> { allParts = true; render(); }));
			}
		}
		files.revalidate();
		files.repaint();
	}

	/** A part by the time it began, from its file name ("osrs-20261031-2131-…" reads "From 21:31"). */
	static String partName(String file, String otherwise)
	{
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("^osrs-\\d{8}-(\\d{2})(\\d{2})").matcher(file);
		return m.find() ? "From " + m.group(1) + ":" + m.group(2) : otherwise;
	}

	static String clock(double seconds)
	{
		int s = (int) Math.max(0, seconds);
		return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
	}

	private static JLabel heading(String words)
	{
		JLabel heading = new JLabel(words);
		heading.setFont(heading.getFont().deriveFont(Font.BOLD));
		heading.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		heading.setAlignmentX(LEFT_ALIGNMENT);
		heading.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
		return heading;
	}

	private void watch(String name)
	{
		plugin.viewer().load(name);
		// The group swaps the content; MaterialTab.select() alone only restyles the tab.
		tabs.select(watchTab);
	}

	private void drawAccount(EmbertidePlugin.PanelState state)
	{
		String key = state.connected ? "connected " + state.usedBytes / 10_000_000 : state.connecting ? "connecting" : "guest";
		if (key.equals(accountShown)) { return; }
		accountShown = key;
		if (state.connected)
		{
			accountText.setText("Connected to Embertide · " + gigabytes(state.usedBytes) + " of " + gigabytes(state.quotaBytes) + " GB");
			accountText.setToolTipText("Clips shared by link are kept in your Embertide account. Their links last 30 days and can be turned off there.");
			accountAction.setText("<html><u>Disconnect</u></html>");
			accountAction.setToolTipText("Switch to guest uploads. Also remove the game from Connected games on embertide.gg.");
		}
		else if (state.connecting)
		{
			accountText.setText("Confirm in your browser to connect");
			accountText.setToolTipText(null);
			accountAction.setText("");
		}
		else
		{
			accountText.setText("Guest links last 7 days");
			accountText.setToolTipText("Guest clips expire 7 days after the upload starts. Connect to keep clips in your Embertide account.");
			accountAction.setText("<html><u>Connect to Embertide</u></html>");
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
			case READY: return state.left(now).replace("less than an hour left", "<1 hour left");
			case EXPIRED: return "Link expired";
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

	/** One clip or part: its name and length on a shade of its own, so everything under them reads as belonging to it. */
	private static JPanel card(String name, String note)
	{
		JPanel card = new JPanel();
		card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		card.setAlignmentX(LEFT_ALIGNMENT);
		card.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
		JLabel title = new JLabel(name);
		title.setForeground(Color.WHITE);
		title.setToolTipText(name);
		JLabel detail = new JLabel(note);
		detail.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		card.add(ends(title, detail));
		return card;
	}

	/** What can be done with the recording itself; upload is null where a link does not apply or has a line of its own. */
	private JPanel clipLinks(EmbertidePlugin.SavedFile file, JLabel upload)
	{
		JLabel open = link("Watch", () -> watch(file.name));
		open.setToolTipText("Watch in a floating window.");
		JLabel party = !canShareWithParty() || file.name.equals(confirming) ? null : link("Share with party", () -> {
			PartyReplay replay = plugin.partyReplay();
			if (replay == null) return;
			confirming = file.name;
			confirmed = replay.audience();
			render();
		});
		return links(open, upload, party);
	}

	/**
	 * A clip's card: the clip and what to do with it, then its link and what to do with that. Confirmation stays in
	 * the card so it never interrupts play.
	 */
	private JPanel clipCard(EmbertidePlugin.SavedFile file, ClipLinks.State state, long now)
	{
		JPanel card = card(file.title, clock(file.seconds));
		JLabel upload = link("Upload", () -> plugin.shareClip(file.name, file.title));
		upload.setToolTipText("Uploads this clip to embertide.gg and copies a link anyone can open.");
		boolean noLink = state.kind == ClipLinks.Kind.NONE;
		card.add(clipLinks(file, noLink ? upload : null));
		partyQuestion(card, file);
		if (noLink) { return fitHeight(card); }

		card.add(Box.createVerticalStrut(6));
		boolean ready = state.kind == ClipLinks.Kind.READY, failed = state.kind == ClipLinks.Kind.FAILED;
		JLabel meta = new JLabel((ready ? "Link · " : "") + linkWords(state, now));
		meta.setForeground(failed ? ColorScheme.PROGRESS_ERROR_COLOR
			: ready ? ColorScheme.PROGRESS_COMPLETE_COLOR : ColorScheme.LIGHT_GRAY_COLOR);
		meta.setToolTipText(failed ? state.reason : ready ? "Anyone with the link can watch until "
			+ DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(state.expiresAt)) + "." : null);
		JLabel action = null;
		// A link made without an account: only its uploader can save it to an account or take it down.
		ClipLinks.Kept kept = ready ? plugin.keptLink(file.name) : null;
		boolean own = kept != null && kept.ownerKey != null, sure = own && file.name.equals(deleting);
		if (state.kind == ClipLinks.Kind.EXPIRED) { action = upload; }
		else if (failed)
		{
			action = link("Retry", () -> plugin.shareClip(file.name, file.title));
			action.setToolTipText(state.reason == null ? "Try the upload again." : state.reason);
		}
		else if (own && !sure)
		{
			action = link("Delete", () -> { deleting = file.name; render(); });
			action.setToolTipText("Takes the upload down now, so the link stops working. The clip stays on this computer.");
		}
		card.add(ends(meta, action));
		if (sure)
		{
			JLabel ask = new JLabel("Delete the link for everyone?");
			ask.setForeground(Color.WHITE);
			ask.setAlignmentX(LEFT_ALIGNMENT);
			card.add(ask);
			card.add(links(link("Delete", () -> { deleting = null; plugin.deleteLink(file.name, file.title); render(); }),
				link("Keep", () -> { deleting = null; render(); })));
		}
		else if (ready)
		{
			JLabel copy = link("Copy", () -> plugin.copyExistingLink(file.name, file.title));
			copy.setToolTipText("Copies its link again.");
			JLabel browse = link("View link", () -> plugin.openLink(file.name));
			browse.setToolTipText("Opens the link in your browser, the way others see it.");
			JLabel save = own ? link("Save to account", () -> plugin.saveToAccount(file.name)) : null;
			if (save != null) { save.setToolTipText("Opens the link with the option to keep the clip in your Embertide account."); }
			card.add(links(copy, browse, save));
		}
		if (state.kind == ClipLinks.Kind.ASKING) { card.add(question(file, state)); }
		return fitHeight(card);
	}

	/** The warning and interface choice share a single confirmation. */
	private JPanel question(EmbertidePlugin.SavedFile file, ClipLinks.State state)
	{
		JPanel box = new JPanel();
		box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
		box.setAlignmentX(LEFT_ALIGNMENT);
		box.setOpaque(false);
		box.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
		if (!plugin.uploadAgreed())
		{
			box.add(words(EmbertideConfig.UPLOAD_WARNING, ColorScheme.BRAND_ORANGE));
		}
		box.add(sharingGuide());
		box.add(Box.createVerticalStrut(6));
		javax.swing.JCheckBox remember = new javax.swing.JCheckBox("Remember choice");
		// Full-width buttons, one under the other: side by side, their words do not fit the panel.
		JPanel buttons = new JPanel(new java.awt.GridLayout(0, 1, 0, 4));
		buttons.setOpaque(false);
		buttons.setAlignmentX(LEFT_ALIGNMENT);
		if (state.screen == ClipLinks.Screen.ASK)
		{
			box.add(words("Include your game interface and clicks? This can show your inventory, worn items, "
				+ "bank and chatbox. Recorded public chat stays in the scene either way.", ColorScheme.LIGHT_GRAY_COLOR));
			box.add(Box.createVerticalStrut(6));
			JButton scene = new JButton("Upload the scene only");
			scene.addActionListener(e -> plugin.answerLink(file.name, file.title, false, remember.isSelected()));
			JButton both = new JButton("Upload with my interface");
			both.addActionListener(e -> plugin.answerLink(file.name, file.title, true, remember.isSelected()));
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
			upload.addActionListener(e -> plugin.answerLink(file.name, file.title, include, false));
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
			remember.setToolTipText("Remember only the interface choice. Change it under Always clip in the plugin settings.");
			bottom.add(remember, BorderLayout.WEST);
		}
		bottom.add(link("Cancel", () -> plugin.answerLink(file.name, file.title, null, false)), BorderLayout.EAST);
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

	private static JLabel sharingGuide()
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
	private static JPanel ends(JLabel left, JLabel right)
	{
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		line.add(left, BorderLayout.CENTER);
		if (right != null) { line.add(right, BorderLayout.EAST); }
		return fitHeight(line);
	}

	/** One line of links from the left edge, leaving out any that are null. */
	private static JPanel links(JLabel... links)
	{
		JPanel line = new JPanel();
		line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		for (JLabel link : links)
		{
			if (link == null) { continue; }
			if (line.getComponentCount() > 0) { line.add(Box.createHorizontalStrut(10)); }
			// Underlined words are HTML, which would otherwise stretch to share the line.
			link.setMaximumSize(link.getPreferredSize());
			line.add(link);
		}
		return fitHeight(line);
	}

	private static JLabel studioLink(String label)
	{
		JLabel studio = link(label, () -> LinkBrowser.browse(MccrFileRecorder.STUDIO_URL));
		studio.setToolTipText("Opens Studio in your browser. Drag a recording from your recordings folder into it.");
		return studio;
	}

	private static JLabel link(String label, Runnable action)
	{
		JLabel link = new JLabel("<html><u>" + label + "</u></html>");
		link.setForeground(ColorScheme.BRAND_ORANGE);
		link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		link.setAlignmentX(LEFT_ALIGNMENT);
		link.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				action.run();
			}
		});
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
		refresh.start();
	}

	@Override
	public void onDeactivate()
	{
		refresh.stop();
	}

	void dispose()
	{
		refresh.stop();
	}
}

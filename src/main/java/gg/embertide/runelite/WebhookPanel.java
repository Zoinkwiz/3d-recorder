package gg.embertide.runelite;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridLayout;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import net.runelite.client.ui.ColorScheme;

/** Mask the URL while entering it and show only the destination host afterwards. */
final class WebhookPanel extends JPanel
{
	private static final Map<String, String> LABELS = Map.of(
		"clip_key", "Manual clips", "death", "Deaths", "drop", "Big drops", "level", "Level-ups",
		"pet", "Pets", "collection_log", "Collection log", "kill", "Boss kills",
		ClipTriggers.PVP_KILL, "PvP kills", "plugin", "Other plugins");

	private final ClipWebhooks routes;
	private final JPanel list = new JPanel();
	private final JButton add = new JButton("Add webhook…");

	WebhookPanel(ClipWebhooks routes)
	{
		super(new BorderLayout(0, 10));
		this.routes = routes;
		add(new JLabel("<html>Send watch links for new clips after you upload them.<br>"
			+ "Use <b>Upload every clip</b> in settings for automatic uploads.<br>"
			+ "Closing RuneLite or disabling this plugin clears all destinations.</html>"), BorderLayout.NORTH);
		list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
		add(list, BorderLayout.CENTER);
		add.addActionListener(event -> prompt());
		add(add, BorderLayout.SOUTH);
		refresh();
	}

	static void show(Component owner, ClipWebhooks routes)
	{
		if (routes != null)
		{
			JOptionPane.showMessageDialog(owner, new WebhookPanel(routes), "Share links with webhooks", JOptionPane.PLAIN_MESSAGE);
		}
	}

	private void refresh()
	{
		list.removeAll();
		for (ClipWebhooks.Route route : routes.routes())
		{
			JLabel host = new JLabel(route.host);
			host.setForeground(ColorScheme.BRAND_ORANGE);
			JButton remove = new JButton("Remove");
			remove.addActionListener(event -> {
				routes.remove(route);
				refresh();
			});
			JPanel row = new JPanel(new BorderLayout(8, 4));
			row.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
			row.add(host, BorderLayout.CENTER);
			row.add(remove, BorderLayout.EAST);
			String triggers = ClipWebhooks.REASONS.stream().filter(route.reasons::contains)
				.map(LABELS::get).collect(Collectors.joining(", "));
			row.add(new JLabel("<html><body style='width:280px'>" + triggers + "</body></html>"), BorderLayout.SOUTH);
			list.add(row);
		}
		if (list.getComponentCount() == 0) { list.add(new JLabel("No webhooks enabled")); }
		add.setEnabled(routes.routes().size() < ClipWebhooks.LIMIT);
		list.revalidate();
		list.repaint();
		java.awt.Window window = javax.swing.SwingUtilities.getWindowAncestor(this);
		if (window != null) { window.pack(); }
	}

	private void prompt()
	{
		JPasswordField address = new JPasswordField(34);
		JPanel kinds = new JPanel(new GridLayout(0, 2, 8, 4));
		Map<String, JCheckBox> choices = new LinkedHashMap<>();
		for (String reason : ClipWebhooks.REASONS)
		{
			JCheckBox choice = new JCheckBox(LABELS.get(reason));
			choices.put(reason, choice);
			kinds.add(choice);
		}
		Object[] message = {"HTTPS webhook URL", address, "Choose which clips to share", kinds,
			"Only use a destination you trust. It receives your IP address and\n"
				+ "the watch link. Anyone with the link can view and forward it.\n"
				+ "Viewers can hear microphone audio you include in the upload."};
		try
		{
			while (JOptionPane.showOptionDialog(this, message, "Add a webhook for this session",
				JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE, null,
				new String[]{"Enable sharing", "Cancel"}, "Cancel") == 0)
			{
				Set<String> reasons = choices.entrySet().stream().filter(e -> e.getValue().isSelected())
					.map(Map.Entry::getKey).collect(Collectors.toSet());
				char[] url = address.getPassword();
				try
				{
					if (routes.add(new String(url).strip(), reasons))
					{
						refresh();
						return;
					}
				}
				finally { Arrays.fill(url, '\0'); }
				JOptionPane.showMessageDialog(this, "Choose at least one trigger and a new public HTTPS URL.\n"
					+ "Use port 443 and leave out usernames, passwords and fragments.", "Check webhook", JOptionPane.WARNING_MESSAGE);
			}
		}
		finally { address.setText(""); }
	}
}

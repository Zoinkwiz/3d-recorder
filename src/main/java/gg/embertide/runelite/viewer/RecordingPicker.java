package gg.embertide.runelite.viewer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.util.Filepath;

/** One selection for watching or pinning, even when several captures have the same title. */
final class RecordingPicker extends JPanel
{
	private final JTextField search = new JTextField();
	private final JComboBox<String> type = new JComboBox<>(new String[]{"All files", "Clips", "Recordings"});
	private final DefaultListModel<RecordingEntry> results = new DefaultListModel<>();
	private final JList<RecordingEntry> list = new JList<>(results);
	private final JButton watch = new JButton("Watch");
	private final JButton toggle = new JButton();
	private final JButton cancel = new JButton("Cancel");
	private final JLabel usage = new JLabel();
	private final List<RecordingEntry> entries;
	private final JButton remove = new JButton("Delete local…");
	private final JButton confirm = new JButton("Delete file");
	private final JButton keep = new JButton("Keep file");
	private final JLabel feedback = new JLabel(" ");
	private RecordingEntry pending;
	private boolean deleting;

	static void show(Component parent, List<RecordingEntry> entries, Predicate<String> pinned,
		BiConsumer<String, String> pin, BiConsumer<String, String> watch, Filepath deleteTarget,
		Function<RecordingEntry, CompletableFuture<Void>> delete)
	{
		JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), "Open recording", Dialog.ModalityType.APPLICATION_MODAL);
		RecordingPicker picker = new RecordingPicker(entries, pinned, pin, watch, dialog::dispose, delete);
		dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
		dialog.setContentPane(picker);
		dialog.getRootPane().setDefaultButton(picker.watch);
		dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
			JComponent.WHEN_IN_FOCUSED_WINDOW);
		dialog.pack();
		dialog.setLocationRelativeTo(dialog.getOwner());
		if (deleteTarget != null)
		{
			if (!picker.confirmDeletion(deleteTarget))
			{
				dialog.dispose();
				JOptionPane.showMessageDialog(parent, "This recording is no longer available to delete.");
				return;
			}
			SwingUtilities.invokeLater(picker.keep::requestFocusInWindow);
		}
		else SwingUtilities.invokeLater(picker.search::requestFocusInWindow);
		dialog.setVisible(true);
	}

	RecordingPicker(List<RecordingEntry> entries, Predicate<String> pinned, BiConsumer<String, String> pin,
		BiConsumer<String, String> open, Runnable close)
	{
		this(entries, pinned, pin, open, close, null);
	}

	RecordingPicker(List<RecordingEntry> source, Predicate<String> pinned, BiConsumer<String, String> pin,
		BiConsumer<String, String> open, Runnable close, Function<RecordingEntry, CompletableFuture<Void>> delete)
	{
		super(new BorderLayout(8, 10));
		entries = new ArrayList<>(source);
		setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		JPanel filters = new JPanel(new BorderLayout(8, 0));
		JLabel label = new JLabel("Search");
		label.setLabelFor(search);
		search.setToolTipText("Search by title, date or file name");
		type.getAccessibleContext().setAccessibleName("File type");
		filters.add(label, BorderLayout.WEST);
		filters.add(search, BorderLayout.CENTER);
		filters.add(type, BorderLayout.EAST);
		JPanel top = new JPanel(new BorderLayout(0, 8));
		top.add(filters, BorderLayout.NORTH);
		top.add(usage, BorderLayout.CENTER);
		usage.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		add(top, BorderLayout.NORTH);

		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.getAccessibleContext().setAccessibleName("Recordings and clips, newest first");
		list.setCellRenderer(new Row());
		list.setFixedCellHeight(32);
		JScrollPane pane = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		pane.setPreferredSize(new Dimension(630, 258));
		add(pane, BorderLayout.CENTER);

		JTextField filename = new JTextField();
		filename.setEditable(false);
		filename.setColumns(12);
		filename.setBorder(BorderFactory.createEmptyBorder());
		filename.setOpaque(false);
		filename.getAccessibleContext().setAccessibleName("Selected path");
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		JButton copy = new JButton("Copy path");
		copy.addActionListener(e ->
		{
			filename.selectAll();
			filename.copy();
			filename.requestFocusInWindow();
		});
		buttons.add(copy);
		if (delete != null)
		{
			buttons.add(remove);
			buttons.add(confirm);
			// Keep the final Delete action away from the first click.
			buttons.add(keep);
			keep.setVisible(false);
			confirm.setVisible(false);
			confirm.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
		}
		if (pin != null) buttons.add(toggle);
		buttons.add(cancel);
		buttons.add(watch);
		JPanel footer = new JPanel(new BorderLayout(0, 10));
		footer.add(filename, BorderLayout.NORTH);
		footer.add(feedback, BorderLayout.CENTER);
		footer.add(buttons, BorderLayout.SOUTH);
		add(footer, BorderLayout.SOUTH);

		list.addListSelectionListener(e ->
		{
			RecordingEntry selected = list.getSelectedValue();
			if (!deleting) confirm(null);
			filename.setText(selected == null ? "No matching recordings or clips" : selected.file.toString());
			filename.setCaretPosition(filename.getText().length());
			copy.setEnabled(selected != null);
			remove.setEnabled(selected != null && selected.bytes >= 0 && selected.modified != null);
			watch.setEnabled(selected != null);
			toggle.setEnabled(selected != null);
			toggle.setText(selected != null && pinned.test(selected.name) ? "Unpin from Recent clips" : "Pin to top of Recent clips");
		});
		remove.addActionListener(e -> confirm(list.getSelectedValue()));
		keep.addActionListener(e -> confirm(null));
		confirm.addActionListener(e ->
		{
			RecordingEntry target = pending;
			if (target == null || target != list.getSelectedValue() || deleting || delete == null) return;
			deleting = true;
			for (Component c : List.of(search, type, list, toggle, watch, keep, confirm)) c.setEnabled(false);
			feedback.setText("Deleting local file…");
			delete.apply(target).whenCompleteAsync((ignored, error) ->
			{
				deleting = false;
				for (Component c : List.of(search, type, list, toggle, watch, keep, confirm)) c.setEnabled(true);
				confirm(null);
				if (error == null)
				{
					int index = list.getSelectedIndex();
					entries.remove(target);
					filter(entries);
					if (!results.isEmpty()) list.setSelectedIndex(Math.max(0, Math.min(index, results.size() - 1)));
					feedback.setText("Local file deleted. Shared links are unchanged.");
				}
				else
				{
					Throwable cause = error.getCause() == null ? error : error.getCause();
					feedback.setText("Could not delete. " + (cause instanceof java.io.IOException
						? cause.getMessage() : "Reopen the list and try again."));
				}
			}, SwingUtilities::invokeLater);
		});
		watch.addActionListener(e -> choose(open, close));
		toggle.addActionListener(e -> choose(pin, close));
		cancel.addActionListener(e -> close.run());
		list.addMouseListener(new MouseAdapter()
		{
			@Override public void mouseClicked(MouseEvent e)
			{
				int row = list.locationToIndex(e.getPoint());
				if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e) && row >= 0
					&& list.getCellBounds(row, row).contains(e.getPoint())) watch.doClick(0);
			}
		});
		search.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override public void insertUpdate(DocumentEvent e) { filter(entries); }
			@Override public void removeUpdate(DocumentEvent e) { filter(entries); }
			@Override public void changedUpdate(DocumentEvent e) { filter(entries); }
		});
		type.addActionListener(e -> filter(entries));
		filter(entries);
	}

	boolean confirmDeletion(Filepath target)
	{
		for (RecordingEntry entry : entries)
		{
			if (!entry.file.equals(target)) continue;
			list.setSelectedValue(entry, true);
			if (list.getSelectedValue() != entry || !remove.isEnabled()) return false;
			confirm(entry);
			return true;
		}
		return false;
	}

	private void confirm(RecordingEntry entry)
	{
		pending = entry;
		remove.setVisible(entry == null);
		toggle.setVisible(entry == null);
		watch.setVisible(entry == null);
		cancel.setVisible(entry == null);
		confirm.setVisible(entry != null);
		keep.setVisible(entry != null);
		feedback.setText(entry == null ? " " : "Permanently delete the selected local file? Shared links stay active.");
	}

	private void choose(BiConsumer<String, String> action, Runnable close)
	{
		RecordingEntry selected = list.getSelectedValue();
		if (selected == null || action == null || deleting || pending != null) return;
		close.run();
		action.accept(selected.name, selected.title);
	}

	private void filter(List<RecordingEntry> entries)
	{
		String query = search.getText();
		int kind = type.getSelectedIndex();
		results.clear();
		for (RecordingEntry entry : entries)
		{
			if ((kind == 0 || (kind == 1) == entry.clip) && entry.matches(query)) results.addElement(entry);
		}
		long total = 0;
		boolean incomplete = false;
		for (RecordingEntry entry : entries)
		{
			if (entry.bytes < 0) incomplete = true;
			else total += entry.bytes;
		}
		usage.setText(results.size() + " of " + entries.size() + " shown  ·  " + (incomplete ? "At least " : "")
			+ size(total) + " in this folder");
		if (!results.isEmpty())
		{
			list.setSelectedIndex(0);
			list.ensureIndexIsVisible(0);
		}
	}

	static String size(long bytes)
	{
		if (bytes < 0) return "Unknown";
		if (bytes < 1024) return bytes + " B";
		if (bytes < 1L << 20) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024d);
		if (bytes < 1L << 30) return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576d);
		return String.format(Locale.ROOT, "%.1f GiB", bytes / 1073741824d);
	}

	private static final class Row extends JPanel implements ListCellRenderer<RecordingEntry>
	{
		private final JLabel kind = new JLabel(), title = new JLabel(), date = new JLabel(), bytes = new JLabel();

		Row()
		{
			super(new BorderLayout(10, 0));
			setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 9));
			title.putClientProperty("html.disable", true);
			kind.setPreferredSize(new Dimension(76, 24));
			add(kind, BorderLayout.WEST);
			add(title, BorderLayout.CENTER);
			JPanel info = new JPanel(new BorderLayout(8, 0));
			info.setOpaque(false);
			bytes.setHorizontalAlignment(JLabel.RIGHT);
			bytes.setPreferredSize(new Dimension(84, 24));
			info.add(date, BorderLayout.CENTER);
			info.add(bytes, BorderLayout.EAST);
			add(info, BorderLayout.EAST);
		}

		@Override public Component getListCellRendererComponent(JList<? extends RecordingEntry> owner,
			RecordingEntry value, int index, boolean selected, boolean focused)
		{
			setBackground(selected ? owner.getSelectionBackground() : owner.getBackground());
			kind.setText(value.clip ? "Clip" : "Recording");
			title.setText(value.title);
			date.setText(value.date);
			bytes.setText(RecordingPicker.size(value.bytes));
			title.setForeground(selected ? owner.getSelectionForeground() : owner.getForeground());
			kind.setForeground(value.clip && !selected ? ColorScheme.BRAND_ORANGE : title.getForeground());
			date.setForeground(selected ? title.getForeground() : ColorScheme.LIGHT_GRAY_COLOR);
			bytes.setForeground(date.getForeground());
			getAccessibleContext().setAccessibleName(kind.getText() + " " + value.title + " " + value.date + " " + bytes.getText());
			return this;
		}
	}
}

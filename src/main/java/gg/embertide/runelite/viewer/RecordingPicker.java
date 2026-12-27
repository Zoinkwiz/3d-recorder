package gg.embertide.runelite.viewer;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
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

/** One selection for watching or pinning, even when several captures have the same title. */
final class RecordingPicker extends JPanel
{
	private final JTextField search = new JTextField();
	private final JComboBox<String> type = new JComboBox<>(new String[]{"All files", "Clips", "Recordings"});
	private final DefaultListModel<RecordingEntry> results = new DefaultListModel<>();
	private final JList<RecordingEntry> list = new JList<>(results);
	private final JButton watch = new JButton("Watch");

	static void show(Component parent, List<RecordingEntry> entries, Predicate<String> pinned,
		BiConsumer<String, String> pin, BiConsumer<String, String> watch)
	{
		JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), "Open recording", Dialog.ModalityType.APPLICATION_MODAL);
		RecordingPicker picker = new RecordingPicker(entries, pinned, pin, watch, dialog::dispose);
		dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
		dialog.setContentPane(picker);
		dialog.getRootPane().setDefaultButton(picker.watch);
		dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
			JComponent.WHEN_IN_FOCUSED_WINDOW);
		dialog.pack();
		dialog.setLocationRelativeTo(dialog.getOwner());
		SwingUtilities.invokeLater(picker.search::requestFocusInWindow);
		dialog.setVisible(true);
	}

	RecordingPicker(List<RecordingEntry> entries, Predicate<String> pinned, BiConsumer<String, String> pin,
		BiConsumer<String, String> open, Runnable close)
	{
		super(new BorderLayout(8, 10));
		setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		JPanel filters = new JPanel(new BorderLayout(8, 0));
		JLabel label = new JLabel("Search");
		label.setLabelFor(search);
		search.setToolTipText("Search by title, date or file name");
		type.getAccessibleContext().setAccessibleName("File type");
		filters.add(label, BorderLayout.WEST);
		filters.add(search, BorderLayout.CENTER);
		filters.add(type, BorderLayout.EAST);
		add(filters, BorderLayout.NORTH);

		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.getAccessibleContext().setAccessibleName("Recordings and clips, newest first");
		list.setCellRenderer(new Row());
		list.setFixedCellHeight(32);
		JScrollPane pane = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		pane.setPreferredSize(new Dimension(540, 258));
		add(pane, BorderLayout.CENTER);

		JTextField filename = new JTextField();
		filename.setEditable(false);
		filename.setColumns(12);
		filename.setBorder(BorderFactory.createEmptyBorder());
		filename.setOpaque(false);
		filename.getAccessibleContext().setAccessibleName("Selected file name");
		JButton toggle = new JButton();
		JButton cancel = new JButton("Cancel");
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		if (pin != null) buttons.add(toggle);
		buttons.add(cancel);
		buttons.add(watch);
		JPanel footer = new JPanel(new BorderLayout(0, 10));
		footer.add(filename, BorderLayout.NORTH);
		footer.add(buttons, BorderLayout.SOUTH);
		add(footer, BorderLayout.SOUTH);

		list.addListSelectionListener(e ->
		{
			RecordingEntry selected = list.getSelectedValue();
			filename.setText(selected == null ? "No matching recordings or clips" : selected.name);
			filename.setCaretPosition(0);
			watch.setEnabled(selected != null);
			toggle.setEnabled(selected != null);
			toggle.setText(selected != null && pinned.test(selected.name) ? "Unpin from Recent clips" : "Pin to top of Recent clips");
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

	private void choose(BiConsumer<String, String> action, Runnable close)
	{
		RecordingEntry selected = list.getSelectedValue();
		if (selected == null || action == null) return;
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
		if (!results.isEmpty())
		{
			list.setSelectedIndex(0);
			list.ensureIndexIsVisible(0);
		}
	}

	private static final class Row extends JPanel implements ListCellRenderer<RecordingEntry>
	{
		private final JLabel kind = new JLabel(), title = new JLabel(), date = new JLabel();

		Row()
		{
			super(new BorderLayout(10, 0));
			setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 9));
			title.putClientProperty("html.disable", true);
			kind.setPreferredSize(new Dimension(76, 24));
			add(kind, BorderLayout.WEST);
			add(title, BorderLayout.CENTER);
			add(date, BorderLayout.EAST);
		}

		@Override public Component getListCellRendererComponent(JList<? extends RecordingEntry> owner,
			RecordingEntry value, int index, boolean selected, boolean focused)
		{
			setBackground(selected ? owner.getSelectionBackground() : owner.getBackground());
			kind.setText(value.clip ? "Clip" : "Recording");
			title.setText(value.title);
			date.setText(value.date);
			title.setForeground(selected ? owner.getSelectionForeground() : owner.getForeground());
			kind.setForeground(value.clip && !selected ? ColorScheme.BRAND_ORANGE : title.getForeground());
			date.setForeground(selected ? title.getForeground() : ColorScheme.LIGHT_GRAY_COLOR);
			getAccessibleContext().setAccessibleName(kind.getText() + " " + value.title + " " + value.date);
			return this;
		}
	}
}

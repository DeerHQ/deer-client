package deer.client.app.editor;

import deer.client.app.I18n;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import javafx.collections.ListChangeListener;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;

/** Il menu della scheda dello script: rinomina, fissa, chiusure multiple, percorso. */
public final class TabMenu {
    private static final String PINNED = "deer.pinned";
    private static final String NAME = "deer.tabName";

    /** Ciò che il menu chiede alla finestra. */
    public interface Host {
        /** La scheda con il suo editor costruito. */
        Tab real(Tab tab);

        void close(List<Tab> tabs);

        void showFolder(Path folder);
    }

    private final TabPane tabs;
    private final Host host;

    public TabMenu(TabPane tabs, Host host) {
        this.tabs = tabs;
        this.host = host;
        tabs.getTabs().addListener((ListChangeListener<Tab>) change -> {
            while (change.next()) {
                change.getAddedSubList().forEach(this::install);
            }
        });
    }

    private void install(Tab tab) {
        if (tab.getContextMenu() == null) {
            ContextMenu menu = new ContextMenu();
            menu.getItems().setAll(items(() -> tab));
            menu.setOnShowing(e -> menu.getItems().setAll(items(() -> tab)));
            tab.setContextMenu(menu);
        }
    }

    /** Le voci per la scheda data: servono al menu contestuale e al menu «File», per la tastiera. */
    public List<MenuItem> items(java.util.function.Supplier<Tab> on) {
        Tab tab = on.get();
        SqlEditorTab editor = tab instanceof SqlEditorTab e ? e : null;
        Path file = editor == null ? null : editor.file();
        List<MenuItem> out = new ArrayList<>();
        out.add(item("tabs.rename", tab == null, on, this::rename));
        out.add(item(pinned(tab) ? "tabs.unpin" : "tabs.pin", tab == null, on, t -> pin(t, !pinned(t))));
        out.add(item("tabs.closeOthers", tab == null, on,
                t -> host.close(tabs.getTabs().stream().filter(x -> x != t && !pinned(x)).toList())));
        out.add(item("tabs.closeRight", tab == null, on, t -> host.close(tabs.getTabs()
                .subList(tabs.getTabs().indexOf(t) + 1, tabs.getTabs().size()).stream()
                .filter(x -> !pinned(x)).toList())));
        out.add(item("tabs.copyPath", tab != null && editor != null && file == null, on, t -> {
            if (t instanceof SqlEditorTab e && e.file() != null) {
                ClipboardContent content = new ClipboardContent();
                content.putString(e.file().toAbsolutePath().toString());
                Clipboard.getSystemClipboard().setContent(content);
            }
        }));
        out.add(item("tabs.showFolder", tab != null && editor != null && file == null, on, t -> {
            if (t instanceof SqlEditorTab e && e.file() != null) {
                host.showFolder(e.file().toAbsolutePath().getParent());
            }
        }));
        MenuItem session = item("session.title", tab != null && editor == null, on, t -> {
            if (t instanceof SqlEditorTab e) {
                e.showSessionSettings();
            }
        });
        out.add(session);
        boolean noEditor = tab != null && editor == null;
        Menu color = new Menu(I18n.t("tabs.color"));
        color.setDisable(noEditor || editor != null && editor.profile().isEmpty());
        for (String choice : java.util.stream.Stream.concat(java.util.stream.Stream.of(""),
                ConnectionColors.CHOICES.stream()).toList()) {
            String key = "tabs.color." + (choice.isEmpty() ? "none" : choice);
            color.getItems().add(item(key, false, on, t -> {
                if (t instanceof SqlEditorTab e) {
                    e.setConnectionColor(choice);
                }
            }));
        }
        out.add(color);
        for (String mode : List.of(EditorSplit.BELOW, EditorSplit.SIDE, EditorSplit.NONE)) {
            String key = "tabs.split." + (mode.isEmpty() ? "none" : mode);
            out.add(item(key, noEditor, on, t -> {
                if (t instanceof SqlEditorTab e) {
                    e.splitView(mode);
                }
            }));
        }
        return out;
    }

    private MenuItem item(String key, boolean disabled, java.util.function.Supplier<Tab> on, Consumer<Tab> action) {
        MenuItem item = new MenuItem(I18n.t(key));
        item.setDisable(disabled);
        item.setOnAction(e -> {
            Tab t = on.get();
            if (t != null && tabs.getTabs().contains(t)) {
                action.accept(host.real(t));
            }
        });
        return item;
    }

    private void rename(Tab tab) {
        if (!(tab instanceof SqlEditorTab editor)) {
            return;
        }
        TextInputDialog dialog = new TextInputDialog(editor.tabName());
        dialog.initOwner(tabs.getScene().getWindow());
        dialog.setTitle(I18n.t("tabs.rename"));
        dialog.setHeaderText(I18n.t(editor.file() == null ? "tabs.renameHint" : "tabs.renameFileHint"));
        dialog.showAndWait().ifPresent(name -> editor.setTabName(name.strip()));
    }

    public static boolean pinned(Tab tab) {
        return tab != null && Boolean.TRUE.equals(tab.getProperties().get(PINNED));
    }

    static void setChanged(Tab tab, boolean changed) {
        tab.getProperties().put("deer.session", changed);
    }

    /** Il segno sulla scheda con impostazioni di sessione diverse da quelle del motore. */
    static String changedMark(Tab tab) {
        return Boolean.TRUE.equals(tab.getProperties().get("deer.session")) ? " ⚙" : "";
    }

    public static String name(Tab tab) {
        return (String) tab.getProperties().getOrDefault(NAME, "");
    }

    static void setName(Tab tab, String name) {
        tab.getProperties().put(NAME, name);
    }

    /** Fissata, la scheda va davanti; l'ordinamento non la toglie dalle schede, quindi non la chiude. */
    private void pin(Tab tab, boolean pin) {
        tab.getProperties().put(PINNED, pin);
        if (tab instanceof SqlEditorTab editor) {
            editor.showTitle();
        }
        tabs.getTabs().sort(Comparator.comparing(t -> !pinned(t)));
    }

    /** Lo stato salvato nella sessione, rimesso sulla scheda. */
    public static void restore(Tab tab, boolean pinned, String name) {
        tab.getProperties().put(PINNED, pinned);
        tab.getProperties().put(NAME, name);
    }

    /** Il titolo visibile: il nome scelto, con il nome del file fra parentesi perché non è stato rinominato. */
    public static String title(String base, String name, boolean hasFile, boolean pinned) {
        String shown = name == null || name.isBlank() ? base : hasFile ? name + " (" + base + ")" : name;
        return pinned ? "• " + shown : shown;
    }
}

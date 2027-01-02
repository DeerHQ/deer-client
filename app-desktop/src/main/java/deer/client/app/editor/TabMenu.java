package deer.client.app.editor;

import deer.client.app.I18n;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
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

        /** Porta la scheda nell'altro gruppo. */
        void move(Tab tab);

        void showFolder(Path folder);
    }

    private final Host host;

    public TabMenu(Host host) {
        this.host = host;
    }

    /** Il menu contestuale della scheda, se non ne ha già uno suo. */
    public void install(Tab tab) {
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
                t -> host.close(group(t).stream().filter(x -> x != t && !pinned(x)).toList())));
        out.add(item("tabs.closeRight", tab == null, on, t -> host.close(group(t)
                .subList(group(t).indexOf(t) + 1, group(t).size()).stream()
                .filter(x -> !pinned(x)).toList())));
        out.add(item("tabs.copyPath", editor == null || file == null, on, t -> {
            if (t instanceof SqlEditorTab e && e.file() != null) {
                ClipboardContent content = new ClipboardContent();
                content.putString(e.file().toAbsolutePath().toString());
                Clipboard.getSystemClipboard().setContent(content);
            }
        }));
        out.add(item("tabs.showFolder", editor == null || file == null, on, t -> {
            if (t instanceof SqlEditorTab e && e.file() != null) {
                host.showFolder(e.file().toAbsolutePath().getParent());
            }
        }));
        out.add(item("tabs.moveToOtherGroup", tab == null, on, host::move));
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
            if (t != null && t.getTabPane() != null) {
                action.accept(host.real(t));
            }
        });
        return item;
    }

    private static List<Tab> group(Tab tab) {
        return tab.getTabPane().getTabs();
    }

    private void rename(Tab tab) {
        SqlEditorTab editor = tab instanceof SqlEditorTab e ? e : null;
        TextInputDialog dialog = new TextInputDialog(editor == null ? name(tab) : editor.tabName());
        dialog.initOwner(tab.getTabPane().getScene().getWindow());
        dialog.setTitle(I18n.t("tabs.rename"));
        dialog.setHeaderText(I18n.t(editor != null && editor.file() != null ? "tabs.renameFileHint"
                : "tabs.renameHint"));
        dialog.showAndWait().ifPresent(name -> {
            if (editor != null) {
                editor.setTabName(name.strip());
            } else {
                setName(tab, name.strip());
                relabel(tab);
            }
        });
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
        } else {
            relabel(tab);
        }
        tab.getTabPane().getTabs().sort(Comparator.comparing(t -> !pinned(t)));
    }

    /** Lo stato salvato nella sessione, rimesso sulla scheda. */
    public static void restore(Tab tab, boolean pinned, String name) {
        tab.getProperties().put(PINNED, pinned);
        tab.getProperties().put(NAME, name);
    }

    /** Nome e fissaggio di una scheda passano a quella che ne prende il posto, o tornano dalla sessione. */
    public static void carry(Tab tab, boolean pinned, String name) {
        if (pinned || !name.isEmpty()) {
            restore(tab, pinned, name);
            relabel(tab);
        }
    }

    /**
     * Il titolo di una scheda che non è uno script: notebook e oggetti lo riscrivono da sé, quindi si
     * tiene il loro e ci si rimette sopra il nome scelto.
     */
    private static void relabel(Tab tab) {
        if (tab.getProperties().putIfAbsent("deer.base", java.util.Objects.toString(tab.getText(), "")) == null) {
            tab.textProperty().addListener((o, a, b) -> {
                if (!java.util.Objects.equals(b, tab.getProperties().get("deer.shown"))) {
                    tab.getProperties().put("deer.base", java.util.Objects.toString(b, ""));
                    show(tab);
                }
            });
        }
        show(tab);
    }

    private static void show(Tab tab) {
        String shown = title((String) tab.getProperties().get("deer.base"), name(tab), true, pinned(tab));
        tab.getProperties().put("deer.shown", shown);
        tab.setText(shown);
    }

    /** Il titolo visibile: il nome scelto, con il nome del file fra parentesi perché non è stato rinominato. */
    public static String title(String base, String name, boolean hasFile, boolean pinned) {
        String shown = name == null || name.isBlank() ? base : hasFile ? name + " (" + base + ")" : name;
        return pinned ? "• " + shown : shown;
    }
}

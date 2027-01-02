package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.ui.A11y;
import deer.client.app.ui.KeyText;
import deer.client.app.ui.OpenWindows;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * L'elenco cercabile delle scorciatoie da tastiera, che si possono cambiare:
 * un comando si sceglie e si preme la combinazione nuova. Se un altro comando
 * la usa già, la finestra lo dice e chiede se toglierla a quello. Si può
 * rimettere la predefinita di un comando o di tutti, ed esportare o importare
 * le scelte in un file JSON. Le scelte valgono subito, nei menu e nell'editor.
 */
public final class ShortcutsDialog {
    private ShortcutsDialog() {}

    /** Una riga: un comando che si può cambiare, o una scorciatoia fissa (fuori dai menu). */
    private record Row(String id, ShortcutList.Entry fixed) {}

    /**
     * Apre la finestra.
     *
     * @param fixed le scorciatoie fuori dai menu, che non si cambiano (Ctrl+Tab…)
     * @param mac vero su macOS
     * @param onChange chiamata dopo ogni cambio, per salvare
     */
    public static void show(FileWork files, List<ShortcutList.Entry> fixed, boolean mac, Runnable onChange) {
        if (OpenWindows.front(ShortcutsDialog.class)) {
            return;
        }
        ObservableList<Row> all = FXCollections.observableArrayList();
        Runnable reload = () -> {
            List<Row> rows = new ArrayList<>();
            for (Keymap.Command c : Keymap.commands()) {
                rows.add(new Row(c.id(), null));
            }
            for (ShortcutList.Entry e : fixed) {
                rows.add(new Row(null, e));
            }
            all.setAll(rows);
        };
        reload.run();
        FilteredList<Row> items = new FilteredList<>(all);
        TableView<Row> table = A11y.name(new TableView<>(items), I18n.t("access.shortcutsTable"));
        table.getColumns().add(column(I18n.t("shortcuts.command"), r -> r.fixed() != null ? r.fixed().command()
                : A11y.plain(Keymap.command(r.id()).label()), 260));
        table.getColumns().add(column(I18n.t("shortcuts.key"), ShortcutsDialog::keyText, 170));
        table.getColumns().add(column(I18n.t("shortcuts.menu"), r -> r.fixed() != null ? r.fixed().menu()
                : Keymap.command(r.id()).group(), 170));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getStyleClass().add("shortcuts-table");
        table.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(Row r, boolean empty) {
                super.updateItem(r, empty);
                getStyleClass().remove("shortcut-custom");
                if (!empty && r != null && r.id() != null && Keymap.isCustom(r.id())) {
                    getStyleClass().add("shortcut-custom");
                }
            }
        });
        Label none = new Label(I18n.t("shortcuts.none"));
        none.getStyleClass().add("nav-message");
        table.setPlaceholder(none);
        TextField search = new TextField();
        search.setPromptText(I18n.t("shortcuts.search"));
        Runnable filter = () -> items.setPredicate(r -> ShortcutList.matches(
                new ShortcutList.Entry(r.fixed() != null ? r.fixed().menu() : Keymap.command(r.id()).group(),
                        r.fixed() != null ? r.fixed().command() : A11y.plain(Keymap.command(r.id()).label()),
                        r.fixed() != null ? r.fixed().key() : Keymap.effective(r.id())),
                search.getText(), KeyText::of));
        search.textProperty().addListener(o -> filter.run());

        Button change = new Button(I18n.t("shortcuts.change"));
        Button clear = new Button(I18n.t("shortcuts.clear"));
        Button reset = new Button(I18n.t("shortcuts.reset"));
        Button resetAll = new Button(I18n.t("shortcuts.resetAll"));
        Button export = new Button(I18n.t("shortcuts.export"));
        Button importButton = new Button(I18n.t("shortcuts.import"));
        Runnable changed = () -> {
            onChange.run();
            // Si cerca anche per tasto: cambiato quello, cambia ciò che si trova.
            filter.run();
            table.refresh();
        };
        Runnable updateButtons = () -> {
            Row r = table.getSelectionModel().getSelectedItem();
            boolean editable = r != null && r.id() != null;
            change.setDisable(!editable);
            clear.setDisable(!editable || Keymap.effective(r.id()) == null);
            reset.setDisable(!editable || !Keymap.isCustom(r.id()));
        };
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons.run());
        change.setOnAction(e -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r != null && r.id() != null) {
                capture(r.id(), mac).ifPresent(k -> {
                    if (assign(r.id(), k)) {
                        changed.run();
                    }
                });
            }
            updateButtons.run();
        });
        table.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                change.fire();
            }
        });
        clear.setOnAction(e -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r != null && r.id() != null) {
                Keymap.set(r.id(), null);
                changed.run();
            }
            updateButtons.run();
        });
        reset.setOnAction(e -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r != null && r.id() != null && assign(r.id(), Keymap.command(r.id()).defaultKey())) {
                changed.run();
            }
            updateButtons.run();
        });
        resetAll.setOnAction(e -> {
            if (Fx.confirm(I18n.t("shortcuts.title"), I18n.t("shortcuts.resetAllConfirm"))) {
                Keymap.resetAll();
                changed.run();
            }
            updateButtons.run();
        });
        export.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setInitialFileName("deer-client-scorciatoie.json");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
            File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, table.getScene().getWindow());
            if (f != null) {
                files.write(I18n.t("shortcuts.export"), f.toPath(), Keymap.export(), () -> { });
            }
        });
        importButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
            File f = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, table.getScene().getWindow());
            if (f == null) {
                return;
            }
            String title = I18n.t("shortcuts.import");
            Fx.on(files.run(title, f.toPath(), null, () -> Keymap.parseExport(Files.readString(f.toPath(),
                    StandardCharsets.UTF_8))), read -> {
                Keymap.load(read);
                changed.run();
                updateButtons.run();
                Fx.info(title, I18n.t("shortcuts.imported", read.size()));
            }, ex -> Fx.error(title, I18n.t("shortcuts.importBad", Fx.message(ex))));
        });
        javafx.scene.control.MenuButton schemes = new javafx.scene.control.MenuButton(I18n.t("shortcuts.schemes"));
        javafx.scene.control.MenuItem restore = new javafx.scene.control.MenuItem(I18n.t("shortcuts.schemeRestore"));
        for (KeySchemes.Scheme s : KeySchemes.Scheme.values()) {
            String name = s == KeySchemes.Scheme.ORACLE ? "shortcuts.schemeOracle" : "shortcuts.schemeTsql";
            javafx.scene.control.MenuItem item = new javafx.scene.control.MenuItem(I18n.t(name));
            item.setOnAction(e -> {
                KeySchemes.Plan plan = KeySchemes.plan(s);
                StringBuilder changes = new StringBuilder();
                plan.changes().forEach((id, k) -> changes.append('\n')
                        .append(A11y.plain(Keymap.command(id).label())).append(": ").append(KeyText.of(k)));
                String conflicts = plan.conflicts().isEmpty() ? I18n.t("shortcuts.schemeNoConflicts")
                        : String.join(", ", plan.conflicts().stream().map(c -> A11y.plain(c.label())).toList());
                if (Fx.confirm(I18n.t(name), I18n.t("shortcuts.schemeConfirm", changes, conflicts))) {
                    KeySchemes.apply(plan);
                    changed.run();
                }
                updateButtons.run();
            });
            schemes.getItems().add(item);
        }
        restore.setOnAction(e -> {
            KeySchemes.restore();
            changed.run();
            updateButtons.run();
        });
        schemes.getItems().add(restore);
        schemes.setOnShowing(e -> restore.setDisable(!KeySchemes.canRestore()));
        updateButtons.run();
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox actions = new HBox(6, change, clear, reset, spacer, schemes, resetAll, export, importButton);
        actions.getStyleClass().add("shortcuts-actions");
        VBox top = new VBox(6, search);
        top.getStyleClass().add("shortcuts-top");
        BorderPane root = new BorderPane(table);
        root.setTop(top);
        root.setBottom(actions);
        root.getStyleClass().add("shortcuts-window");
        VBox.setVgrow(table, Priority.ALWAYS);
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("shortcuts.title"));
        OpenWindows.opened(stage, ShortcutsDialog.class);
        Scene scene = new Scene(root, 760, 560);
        scene.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
        stage.setScene(scene);
        stage.show();
        search.requestFocus();
    }

    /**
     * Dà la combinazione al comando. Se un altro la usa, chiede se toglierla
     * a quello.
     *
     * @return falso se l'utente ha rinunciato
     */
    static boolean assign(String id, KeyCombination key) {
        if (Keymap.reserved(key).isPresent()) {
            return false;
        }
        List<Keymap.Conflict> conflicts = Keymap.conflicts(id, key);
        if (!conflicts.isEmpty()) {
            String names = String.join(", ", conflicts.stream().map(c -> "«" + A11y.plain(c.label()) + "»").toList());
            if (!Fx.confirm(I18n.t("shortcuts.conflictTitle"),
                    I18n.t("shortcuts.conflict", KeyText.of(key), names))) {
                return false;
            }
            for (Keymap.Conflict c : conflicts) {
                Keymap.set(c.id(), null);
            }
        }
        Keymap.set(id, key);
        return true;
    }

    /** Chiede di premere la combinazione nuova; vuoto se l'utente annulla. */
    private static Optional<KeyCombination> capture(String id, boolean mac) {
        Label pressed = new Label(I18n.t("shortcuts.pressKeys"));
        pressed.getStyleClass().add("shortcut-capture");
        pressed.setWrapText(true);
        pressed.setTextAlignment(TextAlignment.CENTER);
        pressed.setFocusTraversable(true);
        Label warning = new Label();
        warning.getStyleClass().add("prefs-hint");
        warning.setWrapText(true);
        KeyCombination[] result = new KeyCombination[1];
        VBox box = new VBox(10, new Label(A11y.plain(Keymap.command(id).label())), pressed, warning);
        box.setPrefWidth(420);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("shortcuts.change"));
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var ok = dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.setDisable(true);
        // Il tasto da assegnare si prende prima che la scena possa eseguire la sua azione, per esempio l'aiuto.
        dialog.getDialogPane().getScene().getWindow().addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            KeyCombination k = KeyCapture.from(e.getCode(), e.isShiftDown(), e.isControlDown(), e.isAltDown(),
                    e.isMetaDown(), mac);
            if (k == null) {
                return;
            }
            e.consume();
            result[0] = k;
            pressed.setText(KeyText.of(k));
            var reserved = Keymap.reserved(k);
            ok.setDisable(reserved.isPresent());
            if (reserved.isPresent()) {
                warning.setText(I18n.t("shortcuts.reserved", I18n.t(reserved.get().labelKey())));
                return;
            }
            List<Keymap.Conflict> conflicts = Keymap.conflicts(id, k);
            warning.setText(conflicts.isEmpty() ? "" : I18n.t("shortcuts.usedBy", String.join(", ",
                    conflicts.stream().map(c -> "«" + A11y.plain(c.label()) + "»").toList())));
        });
        Fx.focusOnShow(dialog, pressed);
        return dialog.showAndWait().filter(b -> b == ButtonType.OK && result[0] != null).map(b -> result[0]);
    }

    private static String keyText(Row r) {
        if (r.fixed() != null) {
            return KeyText.of(r.fixed().key());
        }
        KeyCombination k = Keymap.effective(r.id());
        String text = k == null ? "—" : KeyText.of(k);
        return Keymap.isCustom(r.id()) ? text + "  ✎" : text;
    }

    private static TableColumn<Row, String> column(String title, java.util.function.Function<Row, String> value,
            double width) {
        TableColumn<Row, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}

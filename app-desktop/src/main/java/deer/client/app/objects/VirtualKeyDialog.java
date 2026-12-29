package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.WriteBehind;
import deer.client.app.ui.A11y;
import deer.client.db.ColumnDef;
import deer.client.db.TableInfo;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Le chiavi esterne virtuali di una tabella: quelle dichiarate (in uscita e
 * in entrata), da togliere, e una nuova da aggiungere scegliendo colonne,
 * tabella puntata e colonne puntate. Si salvano solo nel client: la modifica
 * vale subito e il file si scrive fuori dal thread JavaFX.
 */
final class VirtualKeyDialog {
    private VirtualKeyDialog() {}

    /**
     * @param tables le tabelle dello schema, per scegliere quella puntata
     * @param column la colonna da proporre già scelta, anche {@code null}
     */
    static void show(WriteBehind writes, VirtualKeyStore store, String profileId, TableInfo table,
            List<TableInfo> tables, String column, boolean caseSensitive) {
        Dialog<ButtonType> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.vkey.title"));
        d.setHeaderText(I18n.t("grid.vkey.header", table.table().name()));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        String schema = table.table().schema();
        String name = table.table().name();

        ListView<VirtualKey> existing = A11y.name(new ListView<>(), I18n.t("grid.vkey.existing"));
        existing.setPrefHeight(120);
        existing.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(VirtualKey k, boolean empty) {
                super.updateItem(k, empty);
                setText(empty || k == null ? null : describe(k));
            }
        });
        Runnable refresh = () -> existing.getItems().setAll(store.keys(profileId).stream()
                .filter(k -> k.from(schema, name, caseSensitive) || k.to(schema, name, caseSensitive)).toList());
        refresh.run();
        Button remove = new Button(I18n.t("grid.vkey.remove"));
        remove.setOnAction(e -> {
            VirtualKey k = existing.getSelectionModel().getSelectedItem();
            if (k != null) {
                if (store.removeInMemory(profileId, k)) {
                    VirtualKeyFiles.saveToReport(writes, store).ifPresent(write -> Fx.on(write, saved -> { },
                            ex -> Fx.error(I18n.t("grid.vkey.title"), ex)));
                }
                refresh.run();
            }
        });

        ListView<String> from = A11y.name(new ListView<>(FXCollections.observableArrayList(
                table.columns().stream().map(ColumnDef::name).toList())), I18n.t("grid.vkey.columns"));
        from.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        from.setPrefSize(180, 160);
        if (column != null) {
            from.getSelectionModel().select(column);
        }
        ComboBox<TableInfo> target = A11y.name(new ComboBox<>(FXCollections.observableArrayList(tables)),
                I18n.t("grid.vkey.target"));
        target.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(TableInfo t) {
                return t == null ? "" : t.table().qualifiedName();
            }

            @Override
            public TableInfo fromString(String s) {
                return null;
            }
        });
        ListView<String> to = A11y.name(new ListView<>(), I18n.t("grid.vkey.targetColumns"));
        to.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        to.setPrefSize(180, 160);
        target.valueProperty().addListener((o, a, t) -> {
            to.getItems().setAll(t == null ? List.of() : t.columns().stream().map(ColumnDef::name).toList());
            if (t != null) {
                t.primaryKey().forEach(pk -> to.getSelectionModel().select(pk));
            }
        });
        if (column != null) {
            // Una colonna «cliente_id» propone la tabella «clienti» o «cliente».
            String base = column.toLowerCase(Locale.ROOT).replaceAll("_?id$", "");
            tables.stream().filter(t -> !base.isEmpty() && t.table().name().toLowerCase(Locale.ROOT).startsWith(base))
                    .findFirst().ifPresent(target::setValue);
        }
        Label problem = new Label();
        problem.getStyleClass().add("muted");
        Button add = new Button(I18n.t("grid.vkey.add"));
        add.setOnAction(e -> {
            List<String> cols = new ArrayList<>(from.getSelectionModel().getSelectedItems());
            List<String> refs = new ArrayList<>(to.getSelectionModel().getSelectedItems());
            TableInfo t = target.getValue();
            try {
                if (t == null) {
                    throw new IllegalArgumentException(I18n.t("grid.vkey.pickTarget"));
                }
                VirtualKey k = new VirtualKey(schema, name, cols, t.table().schema(), t.table().name(), refs);
                boolean added = store.addInMemory(profileId, k);
                problem.setText(I18n.t("grid.vkey.added", describe(k)));
                refresh.run();
                if (added) {
                    VirtualKeyFiles.saveToReport(writes, store).ifPresent(write -> reportFailure(write, problem));
                }
            } catch (IllegalArgumentException ex) {
                problem.setText("✗ " + Fx.message(ex));
            }
        });
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        form.addRow(0, new Label(I18n.t("grid.vkey.columns")), new Label(I18n.t("grid.vkey.target")),
                new Label(I18n.t("grid.vkey.targetColumns")));
        form.addRow(1, from, target, to);
        Label note = new Label(I18n.t("grid.vkey.note"));
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        VBox box = new VBox(8, new Label(I18n.t("grid.vkey.existing")), existing, new HBox(remove), form,
                new HBox(8, add, problem), note);
        box.setPrefWidth(640);
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        d.showAndWait();
    }

    /**
     * L'errore della scrittura va sotto i campi se la finestra c'è ancora,
     * altrimenti in un avviso. Chi aspetta il file non tiene la finestra.
     */
    private static void reportFailure(CompletableFuture<?> saved, Label problem) {
        WeakReference<Label> label = new WeakReference<>(problem);
        Fx.on(saved, done -> { }, e -> {
            Label open = label.get();
            if (open != null && open.getScene() != null && open.getScene().getWindow().isShowing()) {
                open.setText("✗ " + Fx.message(e));
            } else {
                Fx.error(I18n.t("grid.vkey.title"), e);
            }
        });
    }

    static String describe(VirtualKey k) {
        return k.table() + "(" + String.join(", ", k.columns()) + ") → "
                + (k.refSchema() == null ? "" : k.refSchema() + ".") + k.refTable() + "("
                + String.join(", ", k.refColumns()) + ")";
    }
}

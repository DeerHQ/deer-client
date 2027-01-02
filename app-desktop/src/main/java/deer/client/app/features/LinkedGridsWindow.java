package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.engine.BoundStatement;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.engine.RowChecks;
import deer.client.engine.ValueFormatter;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.Duration;

/**
 * Griglie collegate su più livelli: la riga scelta in una griglia filtra quelle sotto, per chiave esterna o per
 * colonne indicate dall'utente. Dove la tabella ha una chiave le righe si modificano, aggiungono ed eliminano,
 * e tutti i livelli si salvano in una sola transazione; disposizione salvabile, contenuto esportabile in JSON o XML.
 */
public final class LinkedGridsWindow {
    private static final int LIMIT = 500;

    /** Un livello: la tabella, da quale dipende e con quali colonne. */
    private static final class Level {
        final MetaNode table;
        final int parent;
        final List<String> parentColumns;
        final List<String> columns;
        final TableView<List<Object>> view = new TableView<>();
        final Label note = new Label();
        List<String> names = List.of();
        UnaryOperator<List<Object>> mask = UnaryOperator.identity();
        int generation;
        DataEditor editor;
        /** Le righe lette modificate o eliminate, per valori della chiave. */
        final Map<List<Object>, Pending> changed = new LinkedHashMap<>();
        /** Le righe nuove, con i testi scritti in ciascuna. */
        final Map<List<Object>, Map<String, String>> inserted = new IdentityHashMap<>();
        final List<List<Object>> insertedOrder = new ArrayList<>();

        Level(MetaNode table, int parent, List<String> parentColumns, List<String> columns) {
            this.table = table;
            this.parent = parent;
            this.parentColumns = parentColumns;
            this.columns = columns;
        }
    }

    /** La riga com'era e i testi nuovi; {@code delete} se va eliminata. */
    private record Pending(Map<String, Object> read, Map<String, String> typed, boolean delete) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final List<Level> levels = new ArrayList<>();
    private final SplitPane grids = new SplitPane();

    private LinkedGridsWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
        this.plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        grids.setOrientation(Orientation.VERTICAL);
    }

    public static void show(AppContext app, ConnectionProfile profile, MetaNode table) {
        LinkedGridsWindow w = new LinkedGridsWindow(app, profile);
        Button save = new Button(I18n.t("linked.save"));
        save.setOnAction(e -> w.saveLayout());
        Button load = new Button(I18n.t("linked.load"));
        load.setOnAction(e -> w.loadLayout());
        Button export = new Button(I18n.t("linked.export"));
        export.setOnAction(e -> w.export());
        Button apply = new Button(I18n.t("linked.apply"));
        apply.setDisable(w.profile.readOnly());
        apply.setOnAction(e -> w.apply(false));
        HBox bar = new HBox(8, apply, save, load, export,
                deer.client.app.admin.ProtectedRead.badge(() -> new ConnectionProfile[] {profile}));
        BorderPane root = new BorderPane(w.grids);
        root.setTop(bar);
        javafx.scene.Scene scene = new javafx.scene.Scene(root, 900, 700);
        javafx.stage.Stage stage = new javafx.stage.Stage();
        stage.initOwner(Fx.owner());
        stage.setTitle(I18n.t("linked.title") + " · " + table.qualifiedName());
        if (Fx.owner() != null && Fx.owner().getScene() != null) {
            scene.getStylesheets().addAll(Fx.owner().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setOnCloseRequest(e -> {
            if (!w.discard()) {
                e.consume();
            }
        });
        stage.show();
        w.add(new Level(table, -1, List.of(), List.of()));
        w.reload(0);
    }

    private void add(Level level) {
        int index = levels.size();
        levels.add(level);
        String title = level.table.qualifiedName() + (level.parent < 0 ? ""
                : " ← " + levels.get(level.parent).table.name() + " (" + String.join(", ", level.columns) + " = "
                        + String.join(", ", level.parentColumns) + ")");
        Button link = new Button(I18n.t("linked.add"));
        link.setOnAction(e -> chooseChild(index));
        Label head = new Label(title);
        head.getStyleClass().add("feature-subtitle");
        A11y.name(level.view, title);
        Button newRow = new Button(I18n.t("linked.newRow"));
        Button delete = new Button(I18n.t("linked.deleteRow"));
        newRow.setDisable(true);
        delete.setDisable(true);
        newRow.setOnAction(e -> newRow(index));
        delete.setOnAction(e -> deleteRow(level));
        VBox box = new VBox(4, new HBox(8, head, link, newRow, delete, level.note), level.view);
        if (!profile.readOnly()) {
            Fx.on(app.sessions().connect(profile).thenCompose(s -> {
                try {
                    return s.metadata().tableInfo(level.table);
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }), info -> {
                DataEditor editor = new DataEditor(plugin, info);
                if (editor.canUpdateRows()) {
                    level.editor = editor;
                    level.view.setEditable(true);
                    newRow.setDisable(false);
                    delete.setDisable(false);
                }
            }, e -> level.note.setText(Fx.message(e)));
        }
        VBox.setVgrow(level.view, Priority.ALWAYS);
        grids.getItems().add(box);
        PauseTransition wait = new PauseTransition(Duration.millis(250));
        wait.setOnFinished(e -> {
            for (int i = index + 1; i < levels.size(); i++) {
                if (levels.get(i).parent == index) {
                    reload(i);
                }
            }
        });
        level.view.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> wait.playFromStart());
    }

    private void reload(int index) {
        Level level = levels.get(index);
        int generation = ++level.generation;
        level.view.getItems().clear();
        List<Object> values = new ArrayList<>();
        StringBuilder where = new StringBuilder();
        if (level.parent >= 0) {
            Level parent = levels.get(level.parent);
            List<Object> row = parent.view.getSelectionModel().getSelectedItem();
            if (row == null || parent.inserted.containsKey(row)) {
                showInserted(level);
                reloadChildren(index);
                return;
            }
            for (int i = 0; i < level.columns.size(); i++) {
                int at = indexOf(parent.names, level.parentColumns.get(i));
                Object value = at < 0 ? null : row.get(at);
                if (value == null) {
                    // Con un NULL nella chiave non c'è nessuna riga collegata.
                    showInserted(level);
                    reloadChildren(index);
                    return;
                }
                where.append(i == 0 ? " WHERE " : " AND ").append(plugin.quoteIdentifier(level.columns.get(i)))
                        .append(" = ?");
                values.add(value);
            }
        }
        BoundStatement statement = new BoundStatement("SELECT * FROM " + plugin.qualified(level.table) + where,
                values);
        level.note.setText("…");
        Fx.on(app.sessions().connect(profile).thenCompose((DatabaseSession s) -> s.query(statement, LIMIT)), rows -> {
            if (generation == level.generation) {
                fill(level, rows);
                reloadChildren(index);
            }
        }, e -> {
            if (generation == level.generation) {
                level.note.setText(Fx.message(e));
            }
        });
    }

    private void reloadChildren(int index) {
        for (int i = index + 1; i < levels.size(); i++) {
            if (levels.get(i).parent == index) {
                reload(i);
            }
        }
    }

    private static int indexOf(List<String> names, String name) {
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    private void fill(Level level, ExecutionResult.Rows rows) {
        List<String> names = rows.columns().stream().map(c -> c.label()).toList();
        if (!names.equals(level.names)) {
            level.names = names;
            level.view.getColumns().clear();
            for (int i = 0; i < names.size(); i++) {
                int at = i;
                TableColumn<List<Object>, String> column = new TableColumn<>(names.get(i));
                column.setCellValueFactory(c -> new ReadOnlyStringWrapper(shown(level, c.getValue(), at)));
                column.setCellFactory(javafx.scene.control.cell.TextFieldTableCell.forTableColumn());
                column.setOnEditCommit(e -> edit(level, e.getRowValue(), at, e.getNewValue()));
                column.setSortable(false);
                level.view.getColumns().add(column);
            }
        }
        level.mask = Masking.rowMask(profile, rows.columns());
        level.view.getItems().setAll(rows.rows());
        level.note.setText(I18n.t(rows.hasMore() ? "linked.more" : "linked.rows", rows.rows().size()));
        showInserted(level);
        if (!rows.rows().isEmpty()) {
            level.view.getSelectionModel().select(0);
        }
    }

    // ------------------------------------------------------------ modifiche

    private static List<Object> key(Level level, List<Object> row) {
        return level.editor.keyColumns().stream().map(k -> row.get(indexOf(level.names, k))).toList();
    }

    private Pending pending(Level level, List<Object> row) {
        return level.editor == null || level.inserted.containsKey(row) ? null : level.changed.get(key(level, row));
    }

    private String shown(Level level, List<Object> row, int at) {
        String name = level.names.get(at);
        Map<String, String> added = level.inserted.get(row);
        Pending p = pending(level, row);
        Map<String, String> typed = added != null ? added : p == null ? null : p.typed();
        String value = typed != null && typed.containsKey(name) ? typed.get(name)
                : text(level.mask.apply(row).get(at));
        return p != null && p.delete() ? "✕ " + value : value;
    }

    private void edit(Level level, List<Object> row, int at, String value) {
        String name = level.names.get(at);
        Map<String, String> added = level.inserted.get(row);
        if (added != null) {
            added.put(name, value);
        } else if (level.editor != null && !java.util.Objects.equals(value, shown(level, row, at))) {
            Object old = row.get(at);
            // Un valore mascherato, binario o letto solo in parte non si riscrive da qui.
            if (!java.util.Objects.equals(level.mask.apply(row).get(at), old) || old instanceof byte[]
                    || old instanceof ValueFormatter.Lob || old instanceof ValueFormatter.Binary
                    || old != null && ValueFormatter.isPreview(old)) {
                level.view.refresh();
                return;
            }
            Pending p = level.changed.computeIfAbsent(key(level, row),
                    k -> new Pending(read(level, row), new LinkedHashMap<>(), false));
            p.typed().put(name, value);
        }
        level.view.refresh();
    }

    private static Map<String, Object> read(Level level, List<Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < level.names.size(); i++) {
            out.put(level.names.get(i), row.get(i));
        }
        return out;
    }

    private void deleteRow(Level level) {
        List<Object> row = level.view.getSelectionModel().getSelectedItem();
        if (row == null) {
            return;
        }
        if (level.inserted.remove(row) != null) {
            level.insertedOrder.removeIf(r -> r == row);
            level.view.getItems().removeIf(r -> r == row);
        } else {
            List<Object> key = key(level, row);
            Pending p = level.changed.get(key);
            if (p != null && p.delete()) {
                level.changed.remove(key);
            } else {
                level.changed.put(key, new Pending(read(level, row), Map.of(), true));
            }
        }
        level.view.refresh();
    }

    /** Una riga vuota, già legata alla riga scelta nel livello sopra. */
    private void newRow(int index) {
        Level level = levels.get(index);
        if (level.names.isEmpty()) {
            return;
        }
        List<Object> row = new ArrayList<>(java.util.Collections.nCopies(level.names.size(), null));
        Map<String, String> typed = new LinkedHashMap<>();
        if (level.parent >= 0) {
            Level parent = levels.get(level.parent);
            List<Object> above = parent.view.getSelectionModel().getSelectedItem();
            if (above == null) {
                return;
            }
            for (int i = 0; i < level.columns.size(); i++) {
                int from = indexOf(parent.names, level.parentColumns.get(i));
                int to = indexOf(level.names, level.columns.get(i));
                if (from >= 0 && to >= 0) {
                    String value = shown(parent, above, from);
                    if (!value.isEmpty()) {
                        typed.put(level.names.get(to), value);
                    }
                }
            }
        }
        level.inserted.put(row, typed);
        level.insertedOrder.add(row);
        level.view.getItems().add(row);
        level.view.getSelectionModel().select(level.view.getItems().size() - 1);
    }

    /** Dopo una lettura rimette le righe nuove che appartengono alla riga scelta sopra. */
    private void showInserted(Level level) {
        for (List<Object> row : level.insertedOrder) {
            if (belongs(level, level.inserted.get(row))) {
                level.view.getItems().add(row);
            }
        }
    }

    private boolean belongs(Level level, Map<String, String> typed) {
        if (level.parent < 0) {
            return true;
        }
        Level parent = levels.get(level.parent);
        List<Object> above = parent.view.getSelectionModel().getSelectedItem();
        if (above == null) {
            return false;
        }
        for (int i = 0; i < level.columns.size(); i++) {
            int from = indexOf(parent.names, level.parentColumns.get(i));
            int to = indexOf(level.names, level.columns.get(i));
            if (from < 0 || to < 0
                    || !typed.getOrDefault(level.names.get(to), "").equals(shown(parent, above, from))) {
                return false;
            }
        }
        return true;
    }

    private boolean pendingChanges() {
        return levels.stream().anyMatch(l -> !l.changed.isEmpty() || !l.inserted.isEmpty());
    }

    private boolean discard() {
        return !pendingChanges() || Fx.confirm(I18n.t("linked.title"), I18n.t("linked.discard"));
    }

    private static Map<String, Object> values(Level level, Map<String, String> typed) {
        Map<String, Object> out = new LinkedHashMap<>();
        typed.forEach((name, text) -> out.put(name,
                level.editor.coerce(text, level.editor.table().column(name).orElseThrow())));
        return out;
    }

    /** Prima le eliminazioni dal basso, poi le righe nuove e le modifiche dall'alto: tutto in una transazione. */
    private void apply(boolean confirmed) {
        if (!pendingChanges() || deer.client.app.readonly.ReadOnlyNotice.blocked("data")) {
            return;
        }
        List<BoundStatement> statements = new ArrayList<>();
        List<RowChecks> checks = new ArrayList<>();
        try {
            for (int i = levels.size() - 1; i >= 0; i--) {
                Level l = levels.get(i);
                for (Pending p : l.changed.values()) {
                    if (p.delete()) {
                        statements.add(l.editor.statement(new RowChange.Delete(p.read())));
                    }
                }
            }
            for (Level l : levels) {
                for (List<Object> row : l.insertedOrder) {
                    statements.add(l.editor.statement(new RowChange.Insert(values(l, l.inserted.get(row)))));
                }
            }
            for (Level l : levels) {
                List<RowChange> read = new ArrayList<>();
                for (Pending p : l.changed.values()) {
                    if (p.delete()) {
                        read.add(new RowChange.Delete(p.read()));
                    } else {
                        RowChange update = new RowChange.Update(p.read(), values(l, p.typed()));
                        statements.add(l.editor.statement(update));
                        read.add(update);
                    }
                }
                if (!read.isEmpty()) {
                    checks.add(l.editor.checks(read));
                }
            }
        } catch (DatabaseException | RuntimeException e) {
            Fx.error(I18n.t("linked.title"), e);
            return;
        }
        String preview = DataEditor.preview(statements, plugin::shownLiteral);
        if (!confirmed && !Fx.confirm(I18n.t("linked.title"), I18n.t("linked.confirm") + "\n\n" + preview)) {
            return;
        }
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(),
                confirmed);
        RowChecks all = checks.isEmpty() ? null : RowChecks.all(checks);
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.apply(statements, all, options)), count -> {
            levels.forEach(l -> {
                l.changed.clear();
                l.inserted.clear();
                l.insertedOrder.clear();
            });
            reload(0);
        }, e -> {
            if (e instanceof ConfirmationRequiredException c && !confirmed) {
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c) + "\n\n" + preview)) {
                    apply(true);
                }
                return;
            }
            Fx.error(I18n.t("linked.title"), e);
        });
    }

    private static String text(Object value) {
        return value == null ? "" : value instanceof byte[] b ? "0x" + java.util.HexFormat.of().formatHex(b)
                : String.valueOf(value);
    }

    /** Le figlie per chiave esterna, o una tabella e le colonne scritte dall'utente. */
    private void chooseChild(int parent) {
        MetaNode table = levels.get(parent).table;
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().references(table);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), found -> choose(parent, found), e -> choose(parent, List.of()));
    }

    private void choose(int parent, List<ReferenceDef> references) {
        String custom = I18n.t("linked.custom");
        List<String> labels = new ArrayList<>();
        references.forEach(r -> labels.add(r.table() + " (" + String.join(", ", r.key().columns()) + ")"));
        labels.add(custom);
        ChoiceDialog<String> choice = new ChoiceDialog<>(labels.getFirst(), labels);
        choice.initOwner(Fx.owner());
        choice.setHeaderText(I18n.t("linked.choose"));
        String chosen = choice.showAndWait().orElse(null);
        if (chosen == null) {
            return;
        }
        MetaNode base = levels.get(parent).table;
        if (!chosen.equals(custom)) {
            ReferenceDef r = references.get(labels.indexOf(chosen));
            add(new Level(base.otherTable(r.schema(), r.table()), parent, r.key().refColumns(), r.key().columns()));
        } else {
            TextInputDialog input = new TextInputDialog();
            input.initOwner(Fx.owner());
            input.setHeaderText(I18n.t("linked.customHelp"));
            String[] parts = input.showAndWait().map(t -> t.strip().split("\\s+", 2)).orElse(null);
            if (parts == null || parts.length < 2) {
                return;
            }
            List<String> child = new ArrayList<>();
            List<String> from = new ArrayList<>();
            for (String pair : parts[1].split(",")) {
                String[] two = pair.split("=");
                if (two.length != 2) {
                    return;
                }
                child.add(two[0].strip());
                from.add(two[1].strip());
            }
            int dot = parts[0].lastIndexOf('.');
            add(new Level(base.otherTable(dot < 0 ? null : parts[0].substring(0, dot), parts[0].substring(dot + 1)),
                    parent, from, child));
        }
        reload(levels.size() - 1);
    }

    // ------------------------------------------------------------ disposizione ed esportazione

    private static FileChooser chooser(String... extensions) {
        FileChooser chooser = new FileChooser();
        for (String extension : extensions) {
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(extension.toUpperCase(
                    java.util.Locale.ROOT), "*." + extension));
        }
        return chooser;
    }

    private void background(Write write) {
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                write.run();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> { }, e -> Fx.error(I18n.t("linked.title"), e));
    }

    private interface Write {
        void run() throws IOException;
    }

    private void saveLayout() {
        File file = FileDialogs.save(FileDialogs.Kind.OTHER, chooser("properties"), Fx.owner());
        if (file == null) {
            return;
        }
        Properties p = new Properties();
        for (int i = 0; i < levels.size(); i++) {
            Level l = levels.get(i);
            p.setProperty(i + ".name", l.table.name());
            p.setProperty(i + ".catalog", l.table.catalog() == null ? "" : l.table.catalog());
            p.setProperty(i + ".schema", l.table.schema() == null ? "" : l.table.schema());
            p.setProperty(i + ".parent", String.valueOf(l.parent));
            p.setProperty(i + ".from", String.join("\n", l.parentColumns));
            p.setProperty(i + ".to", String.join("\n", l.columns));
        }
        background(() -> {
            try (OutputStream out = Files.newOutputStream(file.toPath())) {
                p.store(out, null);
            }
        });
    }

    private void loadLayout() {
        File file = FileDialogs.open(FileDialogs.Kind.OTHER, chooser("properties"), Fx.owner());
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(file.toPath())) {
                p.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return p;
        }, app.background()), p -> {
            if (!discard()) {
                return;
            }
            levels.clear();
            grids.getItems().clear();
            for (int i = 0; p.getProperty(i + ".name") != null; i++) {
                String catalog = p.getProperty(i + ".catalog", "");
                String schema = p.getProperty(i + ".schema", "");
                int parent = Integer.parseInt(p.getProperty(i + ".parent", "-1"));
                String from = p.getProperty(i + ".from", "");
                String to = p.getProperty(i + ".to", "");
                add(new Level(new MetaNode(MetaKind.TABLE, p.getProperty(i + ".name"),
                        catalog.isEmpty() ? null : catalog, schema.isEmpty() ? null : schema, null, null, "", false),
                        parent < i ? parent : -1, from.isEmpty() ? List.of() : List.of(from.split("\n")),
                        to.isEmpty() ? List.of() : List.of(to.split("\n"))));
            }
            if (!levels.isEmpty()) {
                reload(0);
            }
        }, e -> Fx.error(I18n.t("linked.title"), e));
    }

    private void export() {
        if (deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        Boolean sensitive = deer.client.app.privacy.MaskingDialog.askExport(profile);
        if (sensitive == null) {
            return;
        }
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser("json", "xml"), Fx.owner());
        if (file == null) {
            return;
        }
        boolean xml = file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xml");
        List<LinkedExport.Grid> shown = new ArrayList<>();
        for (Level l : levels) {
            shown.add(new LinkedExport.Grid(l.table.name(), l.parent, l.names,
                    l.view.getItems().stream().map(row -> (sensitive ? row : l.mask.apply(row)).stream()
                            .map(v -> v == null ? null : text(v)).toList()).toList(),
                    l.view.getSelectionModel().getSelectedIndex()));
        }
        background(() -> Files.writeString(file.toPath(), xml ? LinkedExport.xml(shown) : LinkedExport.json(shown),
                StandardCharsets.UTF_8));
    }
}

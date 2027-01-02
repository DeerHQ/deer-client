package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrder;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.mock.GeneratorKind;
import deer.client.transfer.mock.GeneratorSpec;
import deer.client.transfer.mock.LinkedMock;
import deer.client.transfer.mock.MockColumn;
import deer.client.transfer.mock.MockPlans;
import deer.client.transfer.mock.ParentKeys;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * I dati di prova per più tabelle collegate: si spuntano le tabelle, si dice quante righe o quante per ogni riga
 * del padre, si guarda lo script e solo dopo la conferma si inserisce, prima i padri. Il progetto si salva e si
 * riapre. In produzione non si genera.
 */
public final class LinkedMockWindow {
    private static final int SHOWN = 100;

    private final AppContext app;
    private final ComboBox<ConnectionProfile> profile = new ComboBox<>();
    private final TableView<Line> lines = new TableView<>();
    private final TextField rows = new TextField();
    private final ComboBox<String> parent = new ComboBox<>();
    private final TextField ratio = new TextField();
    private final TextField seed = new TextField("1");
    private final ComboBox<String> language = new ComboBox<>(FXCollections.observableArrayList("it", "en"));
    private final TextArea preview = new TextArea();
    private final Button script = new Button(I18n.t("mock.script"));
    private final Button insert = new Button(I18n.t("mock.insert"));
    private final Label status = new Label();
    private boolean filling;
    private Stage stage;
    /** Il progetto da applicare quando le tabelle sono lette. */
    private LinkedMock pending;

    /** Una tabella dell'elenco. */
    private static final class Line {
        final MetaNode table;
        final String name;
        final BooleanProperty selected = new SimpleBooleanProperty();
        String rows = "10";
        String parent = "";
        String ratio = "3";

        Line(MetaNode table) {
            this.table = table;
            this.name = table.qualifiedName();
        }
    }

    /** I generatori scelti a mano, per tabella e colonna. */
    private final Map<String, GeneratorSpec> generators = new HashMap<>();

    private static List<MockColumn> plan(TableInfo info, List<ParentKeys> parents, LinkedMock project) {
        List<MockColumn> plan = plan(info, parents, project.language());
        plan.replaceAll(c -> {
            GeneratorSpec chosen = project.generators().get(LinkedMock.key(info.table().qualifiedName(), c.name()));
            return chosen == null ? c : c.withSpec(chosen);
        });
        return plan;
    }

    /** I generatori di una tabella, colonna per colonna. */
    private void chooseGenerators(Line line) {
        ConnectionProfile p = profile.getValue();
        String lang = language.getValue();
        Fx.on(app.sessions().connect(p).thenCompose(s -> {
            try {
                return s.metadata().tableInfo(line.table);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), info -> {
            var grid = new javafx.scene.layout.GridPane();
            grid.setHgap(6);
            grid.setVgap(4);
            List<MockDataDialog.ColumnEditor> editors = new ArrayList<>();
            List<MockColumn> suggested = MockPlans.suggest(info, lang);
            for (MockColumn c : suggested) {
                var editor = new MockDataDialog.ColumnEditor(c);
                GeneratorSpec chosen = generators.get(LinkedMock.key(line.name, c.name()));
                if (chosen != null) {
                    editor.set(chosen);
                }
                editors.add(editor);
                grid.addRow(editors.size(), editor.name, editor.kind, editor.from, editor.to, editor.step,
                        editor.values, editor.nulls, editor.unique);
            }
            var dialog = new javafx.scene.control.Dialog<javafx.scene.control.ButtonType>();
            dialog.initOwner(stage);
            dialog.setTitle(I18n.t("linkedmock.generators") + " · " + line.name);
            dialog.setResizable(true);
            var scroll = new javafx.scene.control.ScrollPane(grid);
            scroll.setPrefSize(900, 420);
            dialog.getDialogPane().setContent(scroll);
            dialog.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                    javafx.scene.control.ButtonType.CANCEL);
            if (dialog.showAndWait().orElse(null) != javafx.scene.control.ButtonType.OK) {
                return;
            }
            for (int i = 0; i < editors.size(); i++) {
                String key = LinkedMock.key(line.name, suggested.get(i).name());
                GeneratorSpec spec = editors.get(i).toColumn().spec();
                // Si tiene solo ciò che è diverso dalla proposta.
                if (spec.equals(suggested.get(i).spec())) {
                    generators.remove(key);
                } else {
                    generators.put(key, spec);
                }
            }
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    private LinkedMockWindow(AppContext app) {
        this.app = app;
    }

    /** Apre la finestra sulla connessione data. */
    public static Stage show(AppContext app, ConnectionProfile p) {
        LinkedMockWindow already = OpenWindows.find(LinkedMockWindow.class, p).orElse(null);
        if (already != null) {
            return already.stage;
        }
        LinkedMockWindow w = new LinkedMockWindow(app);
        w.stage = ToolWindow.open(I18n.t("linkedmock.title"), w.build(p), 900, 720);
        OpenWindows.opened(w.stage, w, p);
        return w.stage;
    }

    private VBox build(ConnectionProfile initial) {
        profile.setItems(FXCollections.observableArrayList(app.sqlConnections()));
        profile.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        A11y.name(profile, I18n.t("datacompare.connection"));
        language.setValue("it");
        A11y.name(language, I18n.t("linkedmock.language"));
        lines.setEditable(true);
        TableColumn<Line, Boolean> chosen = new TableColumn<>(I18n.t("datasets.chosen"));
        chosen.setCellValueFactory(c -> c.getValue().selected);
        chosen.setCellFactory(CheckBoxTableCell.forTableColumn(chosen));
        lines.getColumns().add(chosen);
        column("datacompare.table", 300, l -> l.name);
        column("datasets.rows", 100, l -> l.parent.isEmpty() ? l.rows : "");
        column("linkedmock.parent", 220, l -> l.parent);
        column("linkedmock.ratio", 120, l -> l.parent.isEmpty() ? "" : l.ratio);
        A11y.name(lines, I18n.t("linkedmock.title"));
        VBox.setVgrow(lines, Priority.ALWAYS);
        A11y.name(rows, I18n.t("datasets.rows"));
        A11y.name(parent, I18n.t("linkedmock.parent"));
        A11y.name(ratio, I18n.t("linkedmock.ratio"));
        HBox detail = new HBox(8, new Label(I18n.t("datasets.rows")), rows, new Label(I18n.t("linkedmock.parent")),
                parent, new Label(I18n.t("linkedmock.ratio")), ratio);
        Button choose = new Button(I18n.t("linkedmock.generators"));
        choose.setOnAction(e -> {
            Line line = lines.getSelectionModel().getSelectedItem();
            if (line != null) {
                chooseGenerators(line);
            }
        });
        detail.getChildren().add(choose);
        detail.setAlignment(Pos.CENTER_LEFT);
        detail.setDisable(true);
        lines.getSelectionModel().selectedItemProperty().addListener((o, a, line) -> {
            detail.setDisable(line == null);
            if (line != null) {
                filling = true;
                List<String> others = new ArrayList<>();
                others.add("");
                lines.getItems().stream().filter(l -> l.selected.get() && l != line).forEach(l -> others.add(l.name));
                parent.getItems().setAll(others);
                parent.setValue(line.parent);
                rows.setText(line.rows);
                ratio.setText(line.ratio);
                filling = false;
            }
        });
        rows.textProperty().addListener((o, a, b) -> edited(l -> l.rows = b));
        parent.valueProperty().addListener((o, a, b) -> edited(l -> l.parent = b == null ? "" : b));
        ratio.textProperty().addListener((o, a, b) -> edited(l -> l.ratio = b));
        preview.setEditable(false);
        preview.getStyleClass().add("feature-code");
        preview.setPrefRowCount(12);
        A11y.name(preview, I18n.t("mock.script"));
        Button save = new Button(I18n.t("linkedmock.save"));
        Button open = new Button(I18n.t("linkedmock.open"));
        save.setOnAction(e -> save());
        open.setOnAction(e -> open());
        script.setOnAction(e -> preview());
        insert.setOnAction(e -> askAndInsert());
        profile.valueProperty().addListener((o, a, b) -> load());
        profile.setValue(initial);
        HBox top = new HBox(8, new Label(I18n.t("datacompare.connection")), profile,
                new Label(I18n.t("linkedmock.seed")), seed, new Label(I18n.t("linkedmock.language")), language);
        top.setAlignment(Pos.CENTER_LEFT);
        HBox buttons = new HBox(8, script, insert, save, open,
                deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.TOOLS));
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        VBox root = new VBox(8, top, lines, detail, buttons, preview, status);
        root.setPadding(new Insets(8));
        return root;
    }

    private void column(String titleKey, double width, java.util.function.Function<Line, String> value) {
        TableColumn<Line, String> c = new TableColumn<>(I18n.t(titleKey));
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(value.apply(v.getValue())));
        c.setPrefWidth(width);
        c.setEditable(false);
        lines.getColumns().add(c);
    }

    private void edited(java.util.function.Consumer<Line> change) {
        Line line = lines.getSelectionModel().getSelectedItem();
        if (!filling && line != null) {
            change.accept(line);
            preview.clear();
            lines.refresh();
        }
    }

    private void load() {
        ConnectionProfile p = profile.getValue();
        if (p == null) {
            return;
        }
        lines.getItems().clear();
        preview.clear();
        insert.setDisable(p.readOnly() || !LinkedMock.allowed(p.environment()));
        script.setDisable(!LinkedMock.allowed(p.environment()));
        if (!LinkedMock.allowed(p.environment())) {
            status.setText(I18n.t("mock.production"));
            return;
        }
        status.setText(p.readOnly() ? I18n.t("mock.readOnly") : "");
        Fx.on(app.sessions().connect(p).thenCompose(s -> {
            try {
                return s.metadata().search("*", Set.of(MetaKind.TABLE), 0);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), nodes -> {
            if (!p.equals(profile.getValue())) {
                return;
            }
            lines.getItems().setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE).map(Line::new).toList());
            lines.getItems().forEach(l -> l.selected.addListener(o -> preview.clear()));
            apply();
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    /** Il progetto scritto nella finestra. */
    private LinkedMock project() {
        List<LinkedMock.Entry> entries = lines.getItems().stream().filter(l -> l.selected.get())
                .map(l -> new LinkedMock.Entry(l.name, Long.parseLong(l.rows.strip()), l.parent,
                        new BigDecimal(l.ratio.strip().replace(',', '.'))))
                .toList();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException(I18n.t("linkedmock.choose"));
        }
        return new LinkedMock(Long.parseLong(seed.getText().strip()), language.getValue(), entries,
                Map.copyOf(generators));
    }

    private void apply() {
        if (pending == null) {
            return;
        }
        seed.setText(Long.toString(pending.seed()));
        language.setValue(pending.language());
        generators.clear();
        generators.putAll(pending.generators());
        Map<String, LinkedMock.Entry> wanted = new HashMap<>();
        pending.entries().forEach(e -> wanted.put(e.table(), e));
        pending = null;
        for (Line l : lines.getItems()) {
            LinkedMock.Entry e = wanted.remove(l.name);
            l.selected.set(e != null);
            if (e != null) {
                l.rows = Long.toString(e.rows());
                l.parent = e.parent();
                l.ratio = e.ratio().toPlainString();
            }
        }
        lines.refresh();
        status.setText(wanted.isEmpty() ? "" : I18n.t("linkedmock.missing", String.join(", ", wanted.keySet())));
    }

    private void save() {
        LinkedMock project;
        try {
            project = project();
        } catch (IllegalArgumentException e) {
            status.setText("✗ " + Fx.message(e));
            return;
        }
        FileChooser chooser = chooser();
        chooser.setInitialFileName("dati-di-prova.properties");
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (f == null) {
            return;
        }
        Path file = f.toPath();
        Fx.on(CompletableFuture.runAsync(() -> {
            try (var out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                project.save(out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> status.setText(I18n.t("compare.saved", f.getName())),
                e -> status.setText("✗ " + Fx.message(e)));
    }

    private void open() {
        File f = FileDialogs.open(FileDialogs.Kind.EXPORT, chooser(), stage);
        if (f == null) {
            return;
        }
        Path file = f.toPath();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                return LinkedMock.load(in);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), project -> {
            pending = project;
            preview.clear();
            apply();
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    private static FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Properties", "*.properties"));
        return chooser;
    }

    /** Le tabelle scelte, lette e ordinate: padri prima. */
    private CompletableFuture<List<TableInfo>> ordered(DatabaseSession s, List<MetaNode> tables) {
        List<CompletableFuture<TableInfo>> reads = new ArrayList<>();
        try {
            for (MetaNode t : tables) {
                reads.add(s.metadata().tableInfo(t));
            }
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        return CompletableFuture.allOf(reads.toArray(CompletableFuture<?>[]::new)).thenApply(x -> {
            TableOrder order = TableOrder.of(reads.stream().map(CompletableFuture::join).toList());
            if (!order.cycles().isEmpty()) {
                throw new IllegalArgumentException(I18n.t("linkedmock.cycle", String.join(", ",
                        order.cycles().stream().map(t -> t.table().qualifiedName()).toList())));
            }
            return order.order();
        });
    }

    /** I generatori di una tabella: una chiave esterna senza righe da puntare resta vuota, se può. */
    private static List<MockColumn> plan(TableInfo info, List<ParentKeys> parents, String lang) {
        List<MockColumn> plan = new ArrayList<>(MockPlans.suggest(info, lang));
        for (ParentKeys p : parents) {
            if (p.tuples().isEmpty()) {
                plan.replaceAll(c -> c.nullable() && c.spec().kind() == GeneratorKind.FOREIGN_KEY
                        && p.columns().stream().anyMatch(c.name()::equalsIgnoreCase)
                        ? c.withSpec(GeneratorSpec.of(GeneratorKind.NULL)) : c);
            }
        }
        return plan;
    }

    /** Lo script, senza scrivere: le chiavi dei padri nuovi sono quelle che le righe avranno su tabelle ferme. */
    private void preview() {
        ConnectionProfile p = profile.getValue();
        LinkedMock project;
        Map<String, Long> counts;
        try {
            project = project();
            counts = project.counts();
        } catch (IllegalArgumentException e) {
            status.setText("✗ " + Fx.message(e));
            return;
        }
        if (!LinkedMock.allowed(p.environment())) {
            status.setText(I18n.t("mock.production"));
            return;
        }
        preview.clear();
        status.setText(I18n.t("nav.loading"));
        List<MetaNode> tables = tables(project);
        Fx.on(app.sessions().connect(p).thenCompose(s -> ordered(s, tables)
                .thenCompose(order -> script(s, project, counts, order))), text -> {
            preview.setText(text);
            status.setText("");
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    private List<MetaNode> tables(LinkedMock project) {
        return project.entries().stream().map(e -> lines.getItems().stream().filter(l -> l.name.equals(e.table()))
                .findFirst().orElseThrow().table).toList();
    }

    private CompletableFuture<String> script(DatabaseSession s, LinkedMock project, Map<String, Long> counts,
            List<TableInfo> order) {
        CompletableFuture<StringBuilder> chain = CompletableFuture.completedFuture(new StringBuilder());
        // Le righe già generate, per le chiavi delle figlie.
        Map<TableInfo, LinkedMock.Rows> made = new HashMap<>();
        Map<TableInfo, Long> first = new HashMap<>();
        DatabasePlugin plugin = s.plugin();
        for (TableInfo info : order) {
            chain = chain.thenCompose(sb -> MockDataDialog.parentKeys(s, info).thenCompose(existing -> {
                List<ParentKeys> parents = new ArrayList<>();
                for (int k = 0; k < existing.size(); k++) {
                    parents.add(predicted(info.foreignKeys().get(k), existing.get(k), order, made));
                }
                return MockDataDialog.sequenceStarts(s, info.table(), plan(info, parents, project))
                        .thenApplyAsync(plan -> {
                            long count = counts.get(info.table().qualifiedName());
                            LinkedMock.Rows data = LinkedMock.rows(info, plan, parents, project.seed(), count);
                            made.put(info, data);
                            append(sb, plugin, info, data, count);
                            return sb;
                        });
            }));
        }
        return chain.thenApply(StringBuilder::toString);
    }

    /** Le chiavi che ci sono già, più quelle che il padre generato avrà. */
    private static ParentKeys predicted(ForeignKeyDef fk, ParentKeys existing, List<TableInfo> order,
            Map<TableInfo, LinkedMock.Rows> made) {
        int at = TableOrder.parent(order, fk);
        LinkedMock.Rows rows = at < 0 ? null : made.get(order.get(at));
        if (rows == null) {
            return existing;
        }
        List<String> names = rows.columns().stream().map(c -> c.name().toLowerCase(Locale.ROOT)).toList();
        int[] positions = fk.refColumns().stream().mapToInt(c -> names.indexOf(c.toLowerCase(Locale.ROOT)))
                .toArray();
        List<List<Object>> tuples = new ArrayList<>(existing.tuples());
        long next = tuples.stream().map(t -> t.getFirst()).filter(Number.class::isInstance)
                .mapToLong(v -> ((Number) v).longValue()).max().orElse(0);
        for (List<Object> row : rows.values()) {
            next++;
            List<Object> tuple = new ArrayList<>();
            for (int position : positions) {
                // Una colonna che assegna il database: il numero successivo.
                tuple.add(position < 0 ? (Object) next : row.get(position));
            }
            tuples.add(tuple);
        }
        return new ParentKeys(existing.columns(), tuples);
    }

    private static void append(StringBuilder sb, DatabasePlugin plugin, TableInfo info, LinkedMock.Rows data,
            long count) {
        List<MockColumn> cols = data.columns();
        String head = "INSERT INTO " + plugin.qualified(info.table()) + " ("
                + String.join(", ", cols.stream().map(c -> plugin.quoteIdentifier(c.name())).toList()) + ")\nVALUES (";
        sb.append("-- ").append(info.table().qualifiedName().replaceAll("\\R", " ")).append(": ").append(count)
                .append('\n');
        for (List<Object> row : data.values().subList(0, Math.min(SHOWN, data.values().size()))) {
            sb.append(deer.client.db.ControlCharacters.statement(plugin, literal -> {
                List<String> literals = new ArrayList<>();
                for (int i = 0; i < row.size(); i++) {
                    literals.add(literal.apply(row.get(i), cols.get(i).jdbcType()));
                }
                return head + String.join(", ", literals) + ");";
            })).append('\n');
        }
        if (count > SHOWN) {
            sb.append("-- ").append(I18n.t("mock.scriptMore", count - SHOWN)).append('\n');
        }
    }

    private void askAndInsert() {
        ConnectionProfile p = profile.getValue();
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("mock")) {
            return;
        }
        if (p.readOnly() || !LinkedMock.allowed(p.environment())) {
            Fx.error(I18n.t("mock.insert"), I18n.t(p.readOnly() ? "mock.readOnly" : "mock.production"));
            return;
        }
        if (preview.getText().isEmpty()) {
            // Prima si guarda, poi si inserisce.
            preview();
            return;
        }
        LinkedMock project;
        Map<String, Long> counts;
        try {
            project = project();
            counts = project.counts();
        } catch (IllegalArgumentException e) {
            status.setText("✗ " + Fx.message(e));
            return;
        }
        String list = String.join("\n", counts.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
                .toList());
        if (!Fx.confirm(I18n.t("mock.insert"),
                I18n.t("linkedmock.confirm", p.name(), p.environment()) + "\n\n" + list)) {
            return;
        }
        insert(p, project, counts);
    }

    private void insert(ConnectionProfile p, LinkedMock project, Map<String, Long> counts) {
        insert.setDisable(true);
        status.setText(I18n.t("nav.loading"));
        List<MetaNode> tables = tables(project);
        List<String> written = java.util.Collections.synchronizedList(new ArrayList<>());
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        CompletableFuture<DatabaseSession> work = app.sessions().connect(p).thenCompose(s -> ordered(s, tables)
                .thenCompose(order -> {
                    CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
                    for (TableInfo info : order) {
                        // Le chiavi dei padri si leggono dopo averli inseriti: sono quelle vere.
                        chain = chain.thenCompose(x -> MockDataDialog.parentKeys(s, info).thenCompose(parents ->
                                MockDataDialog.sequenceStarts(s, info.table(),
                                        plan(info, parents, project)).thenComposeAsync(plan -> {
                                            LinkedMock.Rows data = LinkedMock.rows(info, plan, parents,
                                                    project.seed(), counts.get(info.table().qualifiedName()));
                                            return s.insertBatch(info.table(),
                                                    data.columns().stream().map(MockColumn::name).toList(),
                                                    data.values().stream().map(MockDataDialog::bindable).iterator(),
                                                    500, options).thenAccept(n -> written.add(
                                                            info.table().qualifiedName() + ": " + n));
                                        })));
                    }
                    return chain.thenApply(x -> s);
                }));
        Fx.on(work, s -> {
            insert.setDisable(false);
            tables.forEach(t -> deer.client.app.grid.TableChanges.changed(p.id(), t));
            String tx = s.isAutoCommit() ? "" : " " + I18n.t("data.savedInTransaction");
            status.setText(I18n.t("linkedmock.done", String.join(", ", written)) + tx);
        }, e -> {
            insert.setDisable(false);
            status.setText("✗ " + Fx.message(e) + (written.isEmpty() ? ""
                    : " " + I18n.t("linkedmock.done", String.join(", ", written))));
        });
    }
}

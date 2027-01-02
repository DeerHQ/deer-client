package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.mock.GeneratorKind;
import deer.client.transfer.mock.GeneratorSpec;
import deer.client.transfer.mock.MockColumn;
import deer.client.transfer.mock.MockDataGenerator;
import deer.client.transfer.mock.LinkedMock;
import deer.client.transfer.mock.MockPlans;
import deer.client.transfer.mock.ParentKeys;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.util.StringConverter;

/**
 * Il generatore di dati di prova di una tabella. Per ogni colonna si sceglie
 * un generatore ({@link MockDataGenerator}: sequenze, numeri, date, liste,
 * espressioni regolari, nomi, città, vie, email, telefoni), la percentuale
 * di {@code NULL} e se i valori sono unici; le chiavi esterne prendono le
 * chiavi che esistono nella tabella padre. Con lo stesso seme escono gli
 * stessi dati. Si vedono 20 righe di anteprima, poi lo script; solo dopo la
 * conferma, che nomina connessione e ambiente, le righe si inseriscono a
 * blocchi, con avanzamento e annullamento. Una connessione in sola lettura
 * non lo permette.
 */
public final class MockDataDialog {
    /** Le chiavi della tabella padre lette al massimo, per chiave esterna. */
    static final int MAX_PARENT_KEYS = 10_000;
    /** Le istruzioni dello script mostrate per intero al massimo. */
    static final int SCRIPT_LIMIT = 200;
    /** Le istruzioni di esempio nella conferma dell'inserimento. */
    private static final int CONFIRM_EXAMPLE = 3;
    private static final int PREVIEW_ROWS = 20;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ComboBox<MetaNode> table = new ComboBox<>();
    private final ComboBox<String> language = new ComboBox<>(FXCollections.observableArrayList("it", "en"));
    private final TextField seed = new TextField("42");
    private final Spinner<Integer> rows = new Spinner<>(1, 10_000_000, 100, 100);
    private final Spinner<Integer> batch = new Spinner<>(1, 100_000, 1000, 100);
    private final GridPane columnGrid = new GridPane();
    private final TableView<List<Object>> preview = new TableView<>();
    private final Label status = new Label();
    private final ProgressBar progress = new ProgressBar(0);
    private final Button insert = new Button(I18n.t("mock.insert"));
    private final Button stop = new Button(I18n.t("datacompare.cancel"));
    private final List<ColumnEditor> editors = new ArrayList<>();
    private TableInfo info;
    private List<ParentKeys> parents = List.of();
    private DatabaseSession session;
    private Stage stage;

    private MockDataDialog(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /**
     * Apre la finestra sulla connessione.
     *
     * @return la finestra, per chi la guida da codice
     */
    public static MockDataDialog show(AppContext app, ConnectionProfile profile) {
        MockDataDialog already = OpenWindows.find(MockDataDialog.class, profile).orElse(null);
        if (already != null) {
            return already;
        }
        MockDataDialog d = new MockDataDialog(app, profile);
        d.stage = ToolWindow.open(I18n.t("mock.title", profile.name()), d.build(), 1100, 760);
        OpenWindows.opened(d.stage, d, profile);
        d.loadTables();
        return d;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    private BorderPane build() {
        table.setConverter(TableNames.converter(table));
        table.setPrefWidth(260);
        table.valueProperty().addListener((o, a, b) -> {
            if (b != null) {
                load(b);
            }
        });
        language.setValue("it");
        language.valueProperty().addListener((o, a, b) -> editors.forEach(e -> e.language = b));
        seed.setPrefColumnCount(10);
        seed.setTooltip(new Tooltip(I18n.t("mock.seedTip")));
        rows.setEditable(true);
        batch.setEditable(true);
        Button previewButton = new Button(I18n.t("mock.preview"));
        previewButton.setOnAction(e -> preview());
        Button scriptButton = new Button(I18n.t("mock.script"));
        scriptButton.setOnAction(e -> showScript());
        insert.setOnAction(e -> askAndInsert());
        insert.setDisable(profile.readOnly() || !LinkedMock.allowed(profile.environment()));
        stop.setDisable(true);
        stop.setOnAction(e -> {
            if (session != null) {
                session.cancel();
            }
        });
        HBox top = new HBox(8, new Label(I18n.t("datacompare.table")), table, new Label(I18n.t("mock.language")),
                language, new Label(I18n.t("mock.seed")), seed, new Label(I18n.t("mock.rows")), rows,
                new Label(I18n.t("mock.batch")), batch);
        top.setAlignment(Pos.CENTER_LEFT);
        columnGrid.setHgap(6);
        columnGrid.setVgap(4);
        columnGrid.setPadding(new Insets(6));
        ScrollPane scroll = new ScrollPane(columnGrid);
        scroll.setFitToWidth(true);
        preview.setPlaceholder(new Label(I18n.t("mock.noPreview")));
        SplitPane split = new SplitPane(scroll, preview);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        progress.setPrefWidth(200);
        progress.setVisible(false);
        status.getStyleClass().add("tool-status");
        HBox actions = new HBox(8, previewButton, scriptButton, insert, stop, progress, status);
        actions.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(8, top, split, actions);
        VBox.setVgrow(split, Priority.ALWAYS);
        if (profile.readOnly()) {
            Label ro = new Label(I18n.t("mock.readOnly"));
            ro.getStyleClass().add("muted");
            box.getChildren().add(ro);
        }
        BorderPane root = new BorderPane(box);
        root.setPadding(new Insets(8));
        return root;
    }

    private CompletableFuture<DatabaseSession> connect() {
        return app.sessions().connect(profile);
    }

    private void loadTables() {
        Fx.on(connect().thenCompose(s -> {
            try {
                return s.metadata().search("*", Set.of(MetaKind.TABLE), 0);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), nodes -> table.getItems().setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE).toList()),
                e -> status.setText(Fx.message(e)));
    }

    /**
     * Sceglie la tabella e prepara i generatori proposti.
     *
     * @return quando i generatori sono pronti
     */
    public CompletableFuture<Void> selectTable(String name) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Runnable pick = () -> table.getItems().stream().filter(n -> n.name().equalsIgnoreCase(name)).findFirst()
                .ifPresentOrElse(n -> {
                    pending = done;
                    if (n.equals(table.getValue())) {
                        load(n);
                    } else {
                        table.setValue(n);
                    }
                }, () -> done.completeExceptionally(new IllegalArgumentException(name)));
        if (table.getItems().isEmpty()) {
            Fx.on(connect().thenCompose(s -> {
                try {
                    return s.metadata().search("*", Set.of(MetaKind.TABLE), 0);
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }), nodes -> {
                table.getItems().setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE).toList());
                pick.run();
            }, done::completeExceptionally);
        } else {
            pick.run();
        }
        return done;
    }

    private CompletableFuture<Void> pending;

    /** Legge la tabella, le chiavi delle tabelle padre e il massimo delle sequenze; propone i generatori. */
    private void load(MetaNode node) {
        status.setText(I18n.t("nav.loading"));
        CompletableFuture<Void> waiting = pending;
        pending = null;
        CompletableFuture<Loaded> read = connect().thenCompose(s -> {
            try {
                var md = s.metadata();
                return md.tableInfo(node).thenCompose(t -> parentKeys(s, t).thenCompose(p -> {
                    List<MockColumn> plan = MockPlans.suggest(t, language.getValue());
                    return sequenceStarts(s, node, plan).thenApply(fixed -> new Loaded(s, t, p, fixed));
                }));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(read, l -> {
            session = l.session();
            info = l.info();
            parents = l.parents();
            fillColumns(l.plan());
            preview.getItems().clear();
            preview.getColumns().clear();
            status.setText(parents.stream().anyMatch(p -> p.tuples().isEmpty())
                    ? I18n.t("mock.emptyParent") : "");
            if (waiting != null) {
                waiting.complete(null);
            }
        }, e -> {
            status.setText("✗ " + Fx.message(e));
            if (waiting != null) {
                waiting.completeExceptionally(e);
            }
        });
    }

    private record Loaded(DatabaseSession session, TableInfo info, List<ParentKeys> parents, List<MockColumn> plan) {}

    /** Per ogni chiave esterna, le chiavi distinte della tabella padre (al massimo {@link #MAX_PARENT_KEYS}). */
    static CompletableFuture<List<ParentKeys>> parentKeys(DatabaseSession s, TableInfo t) {
        DatabasePlugin plugin = s.plugin();
        List<CompletableFuture<ParentKeys>> reads = new ArrayList<>();
        for (ForeignKeyDef fk : t.foreignKeys()) {
            MetaNode parent = fk.target(t.table());
            String cols = String.join(", ", fk.refColumns().stream().map(plugin::quoteIdentifier).toList());
            String where = String.join(" AND ", fk.refColumns().stream()
                    .map(c -> plugin.quoteIdentifier(c) + " IS NOT NULL").toList());
            String sql = plugin.limitRows("SELECT DISTINCT " + cols + " FROM " + plugin.qualified(parent)
                    // Lo stesso ordine a ogni lettura: con lo stesso seme escono le stesse righe.
                    + " WHERE " + where + " ORDER BY " + cols, MAX_PARENT_KEYS);
            try {
                reads.add(s.metadata().query(sql, MAX_PARENT_KEYS).thenApply(r -> new ParentKeys(fk.columns(),
                        r.rows().stream().map(row -> List.<Object>copyOf(row)).toList())));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }
        return CompletableFuture.allOf(reads.toArray(CompletableFuture<?>[]::new))
                .thenApply(x -> reads.stream().map(CompletableFuture::join).toList());
    }

    /** Le sequenze partono dopo il massimo che c'è già, così non urtano la chiave primaria. */
    static CompletableFuture<List<MockColumn>> sequenceStarts(DatabaseSession s, MetaNode node,
            List<MockColumn> plan) {
        List<MockColumn> out = new ArrayList<>(plan);
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int i = 0; i < out.size(); i++) {
            int index = i;
            MockColumn c = out.get(i);
            if (c.spec().kind() != GeneratorKind.SEQUENCE) {
                continue;
            }
            String sql = "SELECT MAX(" + s.plugin().quoteIdentifier(c.name()) + ") FROM " + s.plugin().qualified(node);
            chain = chain.thenCompose(x -> {
                try {
                    return s.metadata().query(sql, 1).thenAccept(r -> {
                        String max = r.rows().isEmpty() ? null : r.rows().getFirst().getFirst();
                        if (max != null) {
                            try {
                                long next = new java.math.BigDecimal(max.strip()).longValue() + 1;
                                out.set(index, c.withSpec(c.spec().withRange(Long.toString(next), "")));
                            } catch (NumberFormatException e) {
                                // Non è un numero: la sequenza resta com'è.
                            }
                        }
                    });
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            });
        }
        return chain.thenApply(x -> out);
    }

    private void fillColumns(List<MockColumn> plan) {
        editors.clear();
        columnGrid.getChildren().clear();
        String[] headers = {"mock.column", "mock.generator", "mock.from", "mock.to", "mock.step", "mock.values",
            "mock.nullPercent", "mock.unique"};
        for (int i = 0; i < headers.length; i++) {
            Label h = new Label(header(i));
            h.getStyleClass().add("feature-subtitle");
            columnGrid.add(h, i, 0);
        }
        for (int i = 0; i < plan.size(); i++) {
            ColumnEditor e = new ColumnEditor(plan.get(i));
            editors.add(e);
            columnGrid.addRow(i + 1, e.name, e.kind, e.from, e.to, e.step, e.values, e.nulls, e.unique);
        }
    }

    private static String header(int i) {
        return switch (i) {
            case 0 -> I18n.t("mock.column");
            case 1 -> I18n.t("mock.generator");
            case 2 -> I18n.t("mock.from");
            case 3 -> I18n.t("mock.to");
            case 4 -> I18n.t("mock.step");
            case 5 -> I18n.t("mock.values");
            case 6 -> I18n.t("mock.nullPercent");
            default -> I18n.t("mock.unique");
        };
    }

    /** Le colonne con i generatori scelti. */
    public List<MockColumn> columns() {
        return editors.stream().map(ColumnEditor::toColumn).toList();
    }

    /** Cambia il generatore di una colonna. */
    public void setSpec(String column, GeneratorSpec spec) {
        editors.stream().filter(e -> e.column.name().equalsIgnoreCase(column)).findFirst()
                .ifPresent(e -> e.set(spec));
    }

    /** Il seme scritto; se non è un numero vale il suo codice hash, così resta riproducibile. */
    public long seed() {
        String s = seed.getText().strip();
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return s.hashCode();
        }
    }

    /** Imposta seme e numero di righe. */
    public void configure(long newSeed, int count) {
        seed.setText(Long.toString(newSeed));
        rows.getValueFactory().setValue(count);
    }

    private MockDataGenerator generator(long count) {
        if (info == null) {
            throw new IllegalStateException(I18n.t("mock.chooseTable"));
        }
        return new MockDataGenerator(columns(), parents, seed(), count);
    }

    /**
     * Le prime 20 righe nella tabella di anteprima.
     *
     * @return le righe, o vuoto se un generatore non è valido (il motivo è nello stato)
     */
    public List<List<Object>> preview() {
        try {
            MockDataGenerator g = generator(rows.getValue());
            List<List<Object>> data = g.take(PREVIEW_ROWS);
            preview.getColumns().clear();
            List<String> names = g.columnNames();
            for (int i = 0; i < names.size(); i++) {
                int index = i;
                TableColumn<List<Object>, String> col = new TableColumn<>(names.get(i));
                col.setCellValueFactory(c -> new ReadOnlyStringWrapper(String.valueOf(c.getValue().get(index))));
                preview.getColumns().add(col);
            }
            preview.getItems().setAll(data);
            status.setText(I18n.t("mock.previewDone", data.size()));
            return data;
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText("✗ " + Fx.message(e));
            return List.of();
        }
    }

    /**
     * Lo script delle righe da inserire: le istruzioni {@code INSERT} scritte
     * con i letterali del dialetto. Oltre {@link #SCRIPT_LIMIT} righe mostra
     * le prime e dice quante altre ne seguono, uguali nella forma: le righe
     * vere escono dallo stesso seme.
     */
    public String script() {
        return script(SCRIPT_LIMIT);
    }

    private String script(int limit) {
        DatabasePlugin plugin = session.plugin();
        int count = rows.getValue();
        MockDataGenerator g = generator(count);
        List<MockColumn> cols = g.columns();
        String head = "INSERT INTO " + plugin.qualified(info.table()) + " ("
                + String.join(", ", cols.stream().map(c -> plugin.quoteIdentifier(c.name())).toList()) + ")\nVALUES (";
        StringBuilder sb = new StringBuilder(SqlComment.text(I18n.t("mock.scriptHeader", count,
                info.table().qualifiedName(), seed()))).append('\n');
        int shown = 0;
        while (g.hasNext() && shown < limit) {
            List<Object> row = g.next();
            sb.append(ControlCharacters.statement(plugin, literal -> {
                List<String> literals = new ArrayList<>();
                for (int i = 0; i < row.size(); i++) {
                    literals.add(literal.apply(row.get(i), cols.get(i).jdbcType()));
                }
                return head + String.join(", ", literals) + ");";
            })).append('\n');
            shown++;
        }
        if (count > shown) {
            sb.append("-- ").append(I18n.t("mock.scriptMore", count - shown)).append('\n');
        }
        return sb.toString();
    }

    private void showScript() {
        try {
            String sql = script();
            Dialog<ButtonType> d = new Dialog<>();
            d.initOwner(stage);
            d.setTitle(I18n.t("mock.script"));
            TextArea area = new TextArea(sql);
            area.setEditable(false);
            area.getStyleClass().add("feature-code");
            area.setPrefSize(760, 420);
            d.getDialogPane().setContent(area);
            d.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
            d.setResizable(true);
            d.show();
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText("✗ " + Fx.message(e));
        }
    }

    /** Chiede conferma con le prime istruzioni dello script, poi inserisce. */
    private void askAndInsert() {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("mock")) {
            return;
        }
        if (profile.readOnly()) {
            Fx.error(I18n.t("mock.insert"), I18n.t("mock.readOnly"));
            return;
        }
        if (!LinkedMock.allowed(profile.environment())) {
            Fx.error(I18n.t("mock.insert"), I18n.t("mock.production"));
            return;
        }
        String sql;
        try {
            sql = script(CONFIRM_EXAMPLE);
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText("✗ " + Fx.message(e));
            return;
        }
        if (Fx.confirm(I18n.t("mock.insert"), I18n.t("mock.confirm", rows.getValue(),
                TableNames.label(table.getItems(), info.table()), profile.name(), profile.environment()) + "\n\n" + sql)) {
            insertConfirmed();
        }
    }

    /**
     * Inserisce le righe: da chiamare solo dopo che l'utente ha visto lo
     * script, o il suo esempio, e confermato. Rifiuta le connessioni in sola lettura.
     *
     * @return le righe inserite
     */
    public CompletableFuture<Long> insertConfirmed() {
        if (profile.readOnly()) {
            return CompletableFuture.failedFuture(new DatabaseException(I18n.t("mock.readOnly")));
        }
        if (!LinkedMock.allowed(profile.environment())) {
            return CompletableFuture.failedFuture(new DatabaseException(I18n.t("mock.production")));
        }
        MockDataGenerator g;
        try {
            g = generator(rows.getValue());
        } catch (IllegalArgumentException | IllegalStateException e) {
            status.setText("✗ " + Fx.message(e));
            return CompletableFuture.failedFuture(e);
        }
        long total = rows.getValue();
        AtomicLong done = new AtomicLong();
        Iterator<List<Object>> counted = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return g.hasNext();
            }

            @Override
            public List<Object> next() {
                List<Object> row = g.next();
                done.incrementAndGet();
                return bindable(row);
            }
        };
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
        insert.setDisable(true);
        stop.setDisable(false);
        progress.setVisible(true);
        Timeline tick = new Timeline(new KeyFrame(Duration.millis(200), e -> {
            progress.setProgress((double) done.get() / Math.max(1, total));
            status.setText(I18n.t("mock.inserting", done.get(), total));
        }));
        tick.setCycleCount(Timeline.INDEFINITE);
        tick.play();
        CompletableFuture<Long> out = session.insertBatch(info.table(), g.columnNames(), counted, batch.getValue(),
                options);
        CompletableFuture<Long> shown = new CompletableFuture<>();
        Fx.on(out, n -> {
            tick.stop();
            finish();
            deer.client.app.grid.TableChanges.changed(profile.id(), info.table());
            String tx = session.isAutoCommit() ? "" : " " + I18n.t("data.savedInTransaction");
            status.setText(I18n.t("mock.inserted", n, TableNames.label(table.getItems(), info.table())) + tx);
            shown.complete(n);
        }, e -> {
            tick.stop();
            finish();
            status.setText("✗ " + Fx.message(e));
            shown.completeExceptionally(e);
        });
        return shown;
    }

    private void finish() {
        insert.setDisable(profile.readOnly() || !LinkedMock.allowed(profile.environment()));
        stop.setDisable(true);
        progress.setVisible(false);
    }

    /** Date e ore diventano testo ISO, che l'inserimento converte nel tipo della colonna. */
    static List<Object> bindable(List<Object> row) {
        List<Object> out = new ArrayList<>(row.size());
        for (Object v : row) {
            if (v instanceof LocalDate d) {
                out.add(d.toString());
            } else if (v instanceof LocalDateTime t) {
                out.add(t.toString().replace('T', ' '));
            } else {
                out.add(v);
            }
        }
        return out;
    }

    /** Lo stato mostrato in basso. */
    public String status() {
        return status.getText();
    }

    // ------------------------------------------------------------------ una colonna

    /** I campi del generatore di una colonna. */
    private static final class ColumnEditor {
        final MockColumn column;
        final Label name = new Label();
        final ComboBox<GeneratorKind> kind = new ComboBox<>(FXCollections.observableArrayList(
                GeneratorKind.values()));
        final TextField from = new TextField();
        final TextField to = new TextField();
        final TextField step = new TextField();
        final TextField values = new TextField();
        final Spinner<Integer> nulls = new Spinner<>(0, 100, 0, 5);
        final CheckBox unique = new CheckBox();
        String language;

        ColumnEditor(MockColumn c) {
            this.column = c;
            name.setText(c.name() + "  " + c.typeName().toLowerCase(java.util.Locale.ROOT)
                    + (c.nullable() ? "" : " NOT NULL"));
            name.setMinWidth(180);
            kind.setConverter(new StringConverter<>() {
                @Override
                public String toString(GeneratorKind k) {
                    return k == null ? "" : kindLabel(k);
                }

                @Override
                public GeneratorKind fromString(String s) {
                    return null;
                }
            });
            from.setPrefColumnCount(9);
            to.setPrefColumnCount(9);
            step.setPrefColumnCount(3);
            values.setPrefColumnCount(18);
            nulls.setPrefWidth(80);
            nulls.setEditable(true);
            kind.valueProperty().addListener((o, a, b) -> enable());
            if (c.computed()) {
                kind.setDisable(true);
                // Un controllo spento non mostra il suo suggerimento: lo mostra il nome.
                name.setTooltip(new Tooltip(I18n.t("mock.computedTip")));
            }
            set(c.spec());
        }

        void set(GeneratorSpec wanted) {
            GeneratorSpec s = column.withSpec(wanted).spec();
            kind.setValue(s.kind());
            from.setText(s.from());
            to.setText(s.to());
            step.setText(Integer.toString(s.step()));
            values.setText(s.kind() == GeneratorKind.REGEX ? s.pattern() : s.values());
            nulls.getValueFactory().setValue(s.nullPercent());
            unique.setSelected(s.unique());
            language = s.language();
            enable();
        }

        private void enable() {
            GeneratorKind k = kind.getValue();
            boolean range = k == GeneratorKind.SEQUENCE || k == GeneratorKind.INTEGER || k == GeneratorKind.DECIMAL
                    || k == GeneratorKind.DATE || k == GeneratorKind.DATETIME;
            from.setDisable(!range);
            to.setDisable(!range || k == GeneratorKind.SEQUENCE);
            step.setDisable(k != GeneratorKind.SEQUENCE && k != GeneratorKind.DECIMAL);
            values.setDisable(k != GeneratorKind.LIST && k != GeneratorKind.REGEX);
            values.setPromptText(k == GeneratorKind.REGEX ? "[A-Z]{3}-\\d{4}" : "a, b, c");
            boolean writes = k != GeneratorKind.SKIP && k != GeneratorKind.NULL;
            nulls.setDisable(!writes);
            unique.setDisable(!writes || k == GeneratorKind.SEQUENCE);
        }

        MockColumn toColumn() {
            GeneratorKind k = kind.getValue();
            int st;
            try {
                st = Integer.parseInt(step.getText().strip());
            } catch (NumberFormatException e) {
                st = 1;
            }
            GeneratorSpec s = new GeneratorSpec(k, from.getText(), to.getText(), st,
                    k == GeneratorKind.LIST ? values.getText() : "", k == GeneratorKind.REGEX ? values.getText() : "",
                    language, nulls.getValue(), unique.isSelected() && !unique.isDisabled());
            return column.withSpec(s);
        }
    }

    static String kindLabel(GeneratorKind k) {
        return switch (k) {
            case SKIP -> I18n.t("mock.kind.skip");
            case SEQUENCE -> I18n.t("mock.kind.sequence");
            case INTEGER -> I18n.t("mock.kind.integer");
            case DECIMAL -> I18n.t("mock.kind.decimal");
            case DATE -> I18n.t("mock.kind.date");
            case DATETIME -> I18n.t("mock.kind.datetime");
            case BOOLEAN -> I18n.t("mock.kind.boolean");
            case LIST -> I18n.t("mock.kind.list");
            case REGEX -> I18n.t("mock.kind.regex");
            case FIRST_NAME -> I18n.t("mock.kind.firstName");
            case LAST_NAME -> I18n.t("mock.kind.lastName");
            case FULL_NAME -> I18n.t("mock.kind.fullName");
            case CITY -> I18n.t("mock.kind.city");
            case STREET -> I18n.t("mock.kind.street");
            case EMAIL -> I18n.t("mock.kind.email");
            case PHONE -> I18n.t("mock.kind.phone");
            case FOREIGN_KEY -> I18n.t("mock.kind.foreignKey");
            case NULL -> I18n.t("mock.kind.null");
        };
    }
}

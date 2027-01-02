package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.CompareReports;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare;
import deer.client.engine.DataCompareScript;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;
import javafx.util.StringConverter;

/**
 * Il confronto dei dati di due tabelle o due query, sulla stessa
 * connessione o su due diverse. Le colonne chiave vengono dalla chiave
 * primaria della tabella di sinistra e si possono cambiare. Le due parti si
 * leggono in streaming, ordinate per chiave ({@link DataCompare}), con
 * avanzamento e annullamento; poi si vedono i conteggi, le colonne non confrontate, la griglia delle
 * differenze con le celle cambiate evidenziate, lo script che rende la
 * destra uguale alla sinistra (mostrato prima di eseguirlo) e il rapporto
 * HTML.
 */
public final class DataCompareDialog {
    private final AppContext app;
    private final Side left;
    private final Side right;
    private final TextField keys = new TextField();
    private final Button run = new Button(I18n.t("datacompare.run"));
    private final Button cancel = new Button(I18n.t("datacompare.cancel"));
    private final Button script = new Button(I18n.t("datacompare.script"));
    private final Button report = new Button(I18n.t("datacompare.report"));
    private final Label status = new Label();
    private final Label counts = new Label();
    private final Label notes = new Label();
    private final Label outdated = new Label();
    private final TableView<Row> grid = new TableView<>();
    private DataCompare running;
    private DataCompare.Result result;
    private Compared compared;
    /** Le parti dell'esito mostrato, o del confronto in corso. */
    private Part leftPart;
    private Part rightPart;
    /** Le colonne chiave di quell'esito: con altre lo script cercherebbe le righe in un altro modo. */
    private List<String> comparedKeys;
    /** Perché la struttura della tabella di destra non si è letta; {@code null} se si è letta o non serviva. */
    private volatile Throwable unreadTable;
    private final BiConsumer<ConnectionProfile, String> openInEditor;

    /**
     * Una riga della griglia: una parte di una differenza.
     *
     * @param kind il tipo di differenza
     * @param first vero per la prima riga della differenza
     * @param side la freccia della parte: ← sinistra, → destra
     * @param values i valori
     * @param changed gli indici delle colonne cambiate
     */
    public record Row(DataCompare.Kind kind, boolean first, String side, List<Object> values, List<Integer> changed) {}

    /**
     * Che cosa si è confrontato, per lo script e il rapporto.
     *
     * @param rightTable la struttura della tabella di destra, per lo script; {@code null} se a destra c'è una
     *     query, se non ci sono differenze o se non si è potuta leggere
     */
    private record Compared(ConnectionProfile leftProfile, String leftName, ConnectionProfile rightProfile,
            String rightName, TableInfo rightTable, DatabaseSession rightSession) {}

    /**
     * Che cosa è scelto su un lato: una tabella, oppure una query se {@code table} è {@code null}. Si prende quando
     * si preme «Confronta»: la scelta può cambiare mentre il confronto si collega e legge.
     */
    private record Part(ConnectionProfile profile, MetaNode table, String query, String label) {
        String sql(DatabaseSession s, List<String> keys, DatabaseSession other) {
            return table != null ? DataCompare.tableQuery(s.plugin(), table, List.of(), keys, other.plugin())
                    : DataCompare.wrapQuery(s.plugin(), query, keys, other.plugin());
        }

        /** Il comando che sceglie lo schema di una query; una tabella ha già il suo nel nome. */
        String schemaSql(DatabaseSession s, String schema) {
            return schema == null || table != null ? null : s.plugin().setSchemaSql(schema).orElse(null);
        }

        /** Vero se legge le stesse righe, comunque si chiami la connessione. */
        boolean same(Part other) {
            return other != null && profile != null && other.profile != null && profile.id().equals(other.profile.id())
                    && java.util.Objects.equals(table, other.table) && java.util.Objects.equals(query, other.query);
        }
    }

    private javafx.scene.control.Label plainBadge;

    private DataCompareDialog(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        this.app = app;
        this.openInEditor = openInEditor;
        left = new Side(I18n.t("datacompare.left"), profile, true);
        right = new Side(I18n.t("datacompare.right"), profile, false);
    }

    /**
     * Apre la finestra, con la connessione data su entrambi i lati.
     *
     * @param openInEditor apre uno script in un editor della connessione
     * @return la finestra, per chi la guida da codice
     */
    public static DataCompareDialog show(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        DataCompareDialog already = OpenWindows.find(DataCompareDialog.class, profile).orElse(null);
        if (already != null) {
            return already;
        }
        DataCompareDialog d = new DataCompareDialog(app, profile, openInEditor);
        d.stage = ToolWindow.open(I18n.t("datacompare.title"), d.build(), 1100, 760);
        OpenWindows.opened(d.stage, d, profile);
        d.stage.setOnHidden(e -> d.stop());
        return d;
    }

    /**
     * Apre la finestra con la stessa query sulle due connessioni: manca solo la chiave. È una finestra a parte
     * da quella di {@link #show}, dove può esserci un altro confronto.
     *
     * @param schema lo schema da cui leggono le query, o {@code null} per quello di ogni connessione
     */
    static DataCompareDialog showQueries(AppContext app, ConnectionProfile leftProfile,
            ConnectionProfile rightProfile, String sql, String schema,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        DataCompareDialog already = OpenWindows.find(DataCompareDialog.class, leftProfile, rightProfile, sql, schema)
                .orElse(null);
        if (already != null) {
            return already;
        }
        DataCompareDialog d = new DataCompareDialog(app, leftProfile, openInEditor);
        d.schema = schema;
        d.stage = ToolWindow.open(I18n.t("datacompare.title"), d.build(), 1100, 760);
        OpenWindows.opened(d.stage, d, leftProfile, rightProfile, sql, schema);
        d.stage.setOnHidden(e -> d.stop());
        d.query(true, leftProfile, sql);
        d.query(false, rightProfile, sql);
        d.status.setText(I18n.t("datacompare.writeKeys"));
        d.keys.requestFocus();
        return d;
    }

    private Stage stage;
    /** Lo schema da cui leggono le query scritte a mano, o {@code null} per quello della connessione. */
    private String schema;

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    private BorderPane build() {
        keys.setPromptText(I18n.t("datacompare.keysPrompt"));
        keys.textProperty().addListener(o -> partsChanged());
        HBox.setHgrow(keys, Priority.ALWAYS);
        run.setDefaultButton(true);
        run.setOnAction(e -> compare());
        cancel.setDisable(true);
        cancel.setOnAction(e -> stop());
        script.setDisable(true);
        script.setOnAction(e -> showScript());
        report.setDisable(true);
        report.setOnAction(e -> saveReport());
        HBox keyBar = new HBox(8, new Label(I18n.t("datacompare.keys")), keys, run, cancel,
                deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.DATA_COMPARE));
        keyBar.setAlignment(Pos.CENTER_LEFT);
        SplitPane sides = new SplitPane(left.pane(), right.pane());
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        counts.getStyleClass().add("feature-subtitle");
        notes.getStyleClass().add("data-compare-notes");
        notes.setWrapText(true);
        notes.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        notes.visibleProperty().bind(notes.textProperty().isNotEmpty());
        notes.managedProperty().bind(notes.visibleProperty());
        outdated.getStyleClass().add("data-compare-notes");
        outdated.setWrapText(true);
        outdated.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        outdated.visibleProperty().bind(outdated.textProperty().isNotEmpty());
        outdated.managedProperty().bind(outdated.visibleProperty());
        grid.setPlaceholder(new Label(I18n.t("datacompare.noResult")));
        HBox resultBar = new HBox(8, counts, new javafx.scene.layout.Region(), script, report);
        HBox.setHgrow(resultBar.getChildren().get(1), Priority.ALWAYS);
        resultBar.setAlignment(Pos.CENTER_LEFT);
        plainBadge = deer.client.app.admin.ProtectedRead.badge(() -> compared == null ? new ConnectionProfile[0]
                : new ConnectionProfile[] {compared.leftProfile(), compared.rightProfile()});
        VBox top = new VBox(8, plainBadge, sides, keyBar, status);
        VBox bottom = new VBox(6, resultBar, outdated, notes, grid);
        VBox.setVgrow(grid, Priority.ALWAYS);
        SplitPane main = new SplitPane(top, bottom);
        main.setOrientation(javafx.geometry.Orientation.VERTICAL);
        main.setDividerPositions(0.42);
        BorderPane root = new BorderPane(main);
        root.setPadding(new Insets(8));
        return root;
    }

    /** Sceglie una tabella su un lato. */
    public void select(boolean leftSide, ConnectionProfile profile, String table) {
        (leftSide ? left : right).choose(profile, table);
    }

    /** Usa una query su un lato. */
    public void query(boolean leftSide, ConnectionProfile profile, String sql) {
        Side s = leftSide ? left : right;
        s.profile.setValue(profile);
        s.queryMode.setSelected(true);
        s.query.setText(sql);
    }

    /** Le colonne chiave, separate da virgole. */
    public TextField keys() {
        return keys;
    }

    /** L'esito dell'ultimo confronto. */
    public Optional<DataCompare.Result> result() {
        return Optional.ofNullable(result);
    }

    /** L'avviso su ciò che non è stato confrontato, accanto all'esito; vuoto se niente. */
    public String notes() {
        return notes.getText();
    }

    /** Le righe della griglia. */
    public List<Row> rows() {
        return List.copyOf(grid.getItems());
    }

    /**
     * Avvia il confronto.
     *
     * @return l'esito, quando è pronto
     */
    public CompletableFuture<DataCompare.Result> compare() {
        List<String> keyList = keyColumns(keys.getText());
        if (keyList.isEmpty()) {
            Fx.error(I18n.t("datacompare.title"), I18n.t("datacompare.noKeys"));
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("datacompare.noKeys")));
        }
        Optional<String> problem = left.problem().or(right::problem);
        if (problem.isPresent()) {
            Fx.error(I18n.t("datacompare.title"), problem.get());
            return CompletableFuture.failedFuture(new IllegalStateException(problem.get()));
        }
        Part lp = left.part();
        Part rp = right.part();
        leftPart = lp;
        rightPart = rp;
        comparedKeys = keyList;
        DataCompare compare = new DataCompare();
        running = compare;
        busy(true);
        result = null;
        grid.setPlaceholder(new Label());
        grid.getItems().clear();
        counts.setText("");
        notes.setText("");
        outdated.setText("");
        unreadTable = null;
        Timeline progress = new Timeline(new KeyFrame(Duration.millis(300),
                e -> status.setText(I18n.t("datacompare.reading", compare.rowsRead()))));
        progress.setCycleCount(Timeline.INDEFINITE);
        progress.play();
        CompletableFuture<DatabaseSession> ls = app.sessions().connect(lp.profile());
        CompletableFuture<DatabaseSession> rs = app.sessions().connect(rp.profile());
        CompletableFuture<DataCompare.Result> out = new CompletableFuture<>();
        CompletableFuture<DataCompare.Result> work = ls.thenCombine(rs, (a, b) -> new DatabaseSession[] {a, b})
                .thenCompose(pair -> readParts(compare, lp, rp, pair[0], pair[1], keyList)
                        .thenCompose(res -> structure(pair[1], res.same() ? Optional.empty()
                                : Optional.ofNullable(rp.table())).thenApply(info -> {
                                    compared = new Compared(lp.profile(), lp.label(), rp.profile(), rp.label(), info,
                                            pair[1]);
                                    return res;
                                })));
        Fx.on(work, r -> {
            progress.stop();
            busy(false);
            deer.client.app.admin.ProtectedRead.refresh(plainBadge);
            show(r);
            out.complete(r);
        }, e -> {
            progress.stop();
            busy(false);
            status.setText("✗ " + Fx.message(e));
            out.completeExceptionally(e);
        });
        return out;
    }

    private CompletableFuture<DataCompare.Result> readParts(DataCompare compare, Part lp, Part rp,
            DatabaseSession ls, DatabaseSession rs, List<String> keys) {
        if (lp.table() != null && rp.table() != null) {
            return compare.runTables(ls, lp.table(), rs, rp.table(), keys);
        }
        DataCompare.Source l = new DataCompare.Source(ls, lp.sql(ls, keys, rs), lp.schemaSql(ls, schema));
        DataCompare.Source r = new DataCompare.Source(rs, rp.sql(rs, keys, ls), rp.schemaSql(rs, schema));
        return compare.run(l, r, keys);
    }

    /**
     * La struttura della tabella da allineare: dice quali colonne calcola il database, e lo script non le può
     * scrivere. Se non si legge il confronto resta valido, ma senza script.
     */
    private CompletableFuture<TableInfo> structure(DatabaseSession session, Optional<MetaNode> table) {
        if (table.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<TableInfo> info;
        try {
            MetadataService md = session.metadata();
            info = md.tableInfo(table.get()).thenCompose(t -> md.comparableTables(List.of(t)))
                    .thenApply(List::getFirst);
        } catch (DatabaseException e) {
            info = CompletableFuture.failedFuture(e);
        }
        return info.exceptionally(e -> {
            unreadTable = e;
            return null;
        });
    }

    private void stop() {
        if (running != null) {
            running.cancel();
        }
    }

    private void busy(boolean on) {
        run.setDisable(on);
        cancel.setDisable(!on);
        if (on) {
            script.setDisable(true);
            report.setDisable(true);
        }
    }

    private void show(DataCompare.Result r) {
        result = r;
        status.setText(I18n.t("datacompare.done", r.leftRows(), r.rightRows())
                + (r.truncated() ? " " + I18n.t("datacompare.truncated", r.differences().size()) : "")
                + (r.ambiguousColumns().isEmpty() ? ""
                        : " " + I18n.t("datacompare.ambiguous", String.join(", ", r.ambiguousColumns())))
                + (unreadTable == null ? "" : " " + I18n.t("datacompare.noStructure", Fx.message(unreadTable))));
        counts.setText(r.same() ? I18n.t(r.skippedColumns() ? "datacompare.sameCompared" : "datacompare.same")
                : I18n.t("datacompare.counts", r.onlyLeft(), r.onlyRight(), r.different(), r.equal()));
        notes.setText(String.join("\n", CompareReports.coverage(r)));
        grid.getColumns().clear();
        TableColumn<Row, String> kind = new TableColumn<>(I18n.t("datacompare.kind"));
        kind.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().first() ? kindLabel(c.getValue().kind())
                : ""));
        kind.setPrefWidth(120);
        TableColumn<Row, String> side = new TableColumn<>(I18n.t("datacompare.side"));
        side.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().side()));
        side.setPrefWidth(50);
        grid.getColumns().add(kind);
        grid.getColumns().add(side);
        for (int i = 0; i < r.columns().size(); i++) {
            int index = i;
            TableColumn<Row, String> col = new TableColumn<>(r.columns().get(i));
            col.setCellValueFactory(c -> new ReadOnlyStringWrapper(CompareReports.display(
                    c.getValue().values().get(index))));
            col.setCellFactory(c -> new TableCell<>() {
                @Override
                protected void updateItem(String item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty ? null : item);
                    Row row = empty || getTableRow() == null ? null : getTableRow().getItem();
                    getStyleClass().removeAll("data-compare-changed", "data-compare-added", "data-compare-removed");
                    if (row != null) {
                        if (row.changed().contains(index)) {
                            getStyleClass().add("data-compare-changed");
                        } else if (row.kind() == DataCompare.Kind.ONLY_LEFT) {
                            getStyleClass().add("data-compare-added");
                        } else if (row.kind() == DataCompare.Kind.ONLY_RIGHT) {
                            getStyleClass().add("data-compare-removed");
                        }
                    }
                }
            });
            grid.getColumns().add(col);
        }
        List<Row> rows = new ArrayList<>();
        for (DataCompare.Difference d : r.differences()) {
            switch (d.kind()) {
                case ONLY_LEFT -> rows.add(new Row(d.kind(), true, "←", d.left(), List.of()));
                case ONLY_RIGHT -> rows.add(new Row(d.kind(), true, "→", d.right(), List.of()));
                case DIFFERENT -> {
                    rows.add(new Row(d.kind(), true, "←", d.left(), d.changed()));
                    rows.add(new Row(d.kind(), false, "→", d.right(), d.changed()));
                }
            }
        }
        grid.getItems().setAll(rows);
        report.setDisable(false);
        partsChanged();
    }

    /** Le colonne chiave scritte in «Colonne chiave», separate da virgole. */
    static List<String> keyColumns(String text) {
        return Arrays.stream(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * L'avviso per un esito che non corrisponde più a ciò che è scelto: la chiave del messaggio, o {@code null} se
     * corrisponde ancora. Gli spazi nel campo delle chiavi non contano.
     *
     * @param sameParts vero se le parti scelte sono quelle confrontate
     * @param comparedKeys le colonne chiave del confronto
     * @param keysText il campo «Colonne chiave» adesso
     */
    static String outdatedMessage(boolean sameParts, List<String> comparedKeys, String keysText) {
        if (!sameParts) {
            return "datacompare.outdated";
        }
        return keyColumns(keysText).equals(comparedKeys) ? null : "datacompare.outdatedKeys";
    }

    /** L'avviso da mostrare accanto all'esito, o {@code null} se non è superato. */
    private String staleMessage() {
        return result == null ? null : outdatedMessage(left.part().same(leftPart) && right.part().same(rightPart),
                comparedKeys, keys.getText());
    }

    /**
     * Lo script scrive nella tabella confrontata e cerca le righe con le chiavi del confronto: se a destra si sceglie
     * un'altra tabella, o si cambiano le colonne chiave, resterebbe pronto quello di prima. L'esito
     * resta, con scritto che è superato; tornando alle stesse scelte vale di nuovo.
     */
    private void partsChanged() {
        if (result == null || compared == null) {
            return;
        }
        String stale = staleMessage();
        outdated.setText(stale == null ? "" : I18n.t(stale, compared.leftName(), compared.rightName()));
        script.setDisable(stale != null || result.same() || !result.ambiguousColumns().isEmpty()
                || compared.rightTable() == null);
    }

    /** L'avviso che l'esito è delle scelte di prima, parti o colonne chiave; vuoto se è di quelle di adesso. */
    public String outdated() {
        return outdated.getText();
    }

    private static String kindLabel(DataCompare.Kind k) {
        return switch (k) {
            case ONLY_LEFT -> I18n.t("datacompare.onlyLeft");
            case ONLY_RIGHT -> I18n.t("datacompare.onlyRight");
            case DIFFERENT -> I18n.t("datacompare.different");
        };
    }

    /**
     * Lo script che rende la destra uguale alla sinistra; vuoto senza un confronto su una tabella a destra, o se le
     * parti scelte o le colonne chiave sono cambiate.
     */
    public String script() {
        if (result == null || compared == null || compared.rightTable() == null || staleMessage() != null) {
            return "";
        }
        return DataCompareScript.script(result, compared.rightSession().plugin(), compared.rightTable());
    }

    /**
     * Lo script per l'anteprima, che lo richiede quando torna dopo un'esecuzione fallita in background: intanto le
     * scelte possono essere cambiate, o il confronto rifatto, e allora è vuoto.
     */
    public Supplier<String> previewScript() {
        String sql = script();
        DataCompare.Result shown = result;
        return () -> result == shown && staleMessage() == null ? sql : "";
    }

    /** Il rapporto HTML dell'ultimo confronto; vuoto se non c'è. */
    public String reportHtml() {
        return result == null || compared == null ? ""
                : CompareReports.dataHtml(compared.leftName(), compared.rightName(), result);
    }

    private void showScript() {
        Supplier<String> sql;
        try {
            sql = previewScript();
        } catch (IllegalArgumentException e) {
            // Un valore che nell'SQL cambierebbe, con il driver generico.
            Fx.error(I18n.t("datacompare.script"), e);
            return;
        }
        if (sql.get().isBlank()) {
            return;
        }
        if (result.truncated()) {
            Fx.info(I18n.t("datacompare.script"), I18n.t("datacompare.scriptPartial", result.differences().size()));
        }
        int stuck = DataCompareScript.onlyComputed(result, compared.rightTable());
        if (stuck > 0) {
            Fx.info(I18n.t("datacompare.script"), I18n.t("datacompare.computedOnly", stuck, String.join(", ",
                    DataCompareScript.computedColumns(result, compared.rightTable()))));
        }
        ConnectionProfile target = compared.rightProfile();
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(compared.leftProfile(), target)) {
            return;
        }
        SqlActionDialog.show(app, target, new SqlActionDialog.Request(I18n.t("datacompare.scriptTitle"),
                I18n.t("datacompare.scriptHeader", compared.rightName(), target.name()), null, sql, List.of()),
                text -> openInEditor.accept(target, text), null);
    }

    private void saveReport() {
        if (result == null || compared == null) {
            return;
        }
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(compared.leftProfile(), compared.rightProfile())) {
            return;
        }
        String left = compared.leftName();
        String right = compared.rightName();
        DataCompare.Result shown = result;
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("confronto-dati.html");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("HTML", "*.html"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (f == null) {
            return;
        }
        Path file = f.toPath();
        String title = I18n.t("datacompare.report");
        var written = app.fileWork().run(title, file, null, () -> Files.writeString(file,
                CompareReports.dataHtml(left, right, shown), StandardCharsets.UTF_8));
        Fx.on(written, done -> { }, e -> Fx.error(title, e));
        Fx.onWhileAlive(written, this, (w, done) -> w.status.setText(I18n.t("compare.saved", f.getName())),
                (w, e) -> { });
    }

    // ------------------------------------------------------------------ un lato

    /** Un lato del confronto: connessione e tabella, oppure una query. */
    private final class Side {
        private final String title;
        private final boolean isLeft;
        final ComboBox<ConnectionProfile> profile = new ComboBox<>();
        final ComboBox<MetaNode> table = new ComboBox<>();
        final RadioButton tableMode = new RadioButton(I18n.t("datacompare.table"));
        final RadioButton queryMode = new RadioButton(I18n.t("datacompare.query"));
        final TextArea query = new TextArea();
        private String pendingTable;

        Side(String title, ConnectionProfile initial, boolean isLeft) {
            this.title = title;
            this.isLeft = isLeft;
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
            table.setConverter(TableNames.converter(table));
            table.setMaxWidth(Double.MAX_VALUE);
            profile.valueProperty().addListener((o, a, b) -> loadTables(b));
            table.valueProperty().addListener((o, a, b) -> {
                if (b != null && isLeft) {
                    proposeKeys(b);
                }
            });
            for (var chosen : List.of(profile.valueProperty(), table.valueProperty(), queryMode.selectedProperty(),
                    query.textProperty())) {
                chosen.addListener(o -> partsChanged());
            }
            ToggleGroup mode = new ToggleGroup();
            tableMode.setToggleGroup(mode);
            queryMode.setToggleGroup(mode);
            tableMode.setSelected(true);
            query.setPromptText(I18n.t("datacompare.queryPrompt"));
            query.getStyleClass().add("feature-code");
            query.setPrefRowCount(4);
            query.disableProperty().bind(tableMode.selectedProperty());
            table.disableProperty().bind(queryMode.selectedProperty());
            profile.setValue(initial);
        }

        TitledPane pane() {
            GridPane g = new GridPane();
            g.setHgap(8);
            g.setVgap(6);
            g.addRow(0, new Label(I18n.t("datacompare.connection")), profile);
            g.addRow(1, tableMode, table);
            g.addRow(2, queryMode);
            g.add(query, 0, 3, 2, 1);
            GridPane.setHgrow(table, Priority.ALWAYS);
            GridPane.setHgrow(query, Priority.ALWAYS);
            TitledPane p = new TitledPane(title, g);
            p.setCollapsible(false);
            p.setMaxHeight(Double.MAX_VALUE);
            return p;
        }

        void choose(ConnectionProfile p, String name) {
            tableMode.setSelected(true);
            pendingTable = name;
            if (p.equals(profile.getValue())) {
                pickPending();
            } else {
                profile.setValue(p);
            }
        }

        private void pickPending() {
            if (pendingTable == null) {
                return;
            }
            table.getItems().stream().filter(n -> n.name().equalsIgnoreCase(pendingTable)
                    || n.qualifiedName().equalsIgnoreCase(pendingTable)
                    || TableNames.label(table.getItems(), n).equalsIgnoreCase(pendingTable)).findFirst().ifPresent(n -> {
                        pendingTable = null;
                        table.setValue(n);
                    });
        }

        private void loadTables(ConnectionProfile p) {
            table.getItems().clear();
            if (p == null) {
                return;
            }
            Fx.on(app.sessions().connect(p).thenCompose(s -> {
                try {
                    return s.metadata().search("*", Set.of(MetaKind.TABLE, MetaKind.VIEW), 0);
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }), nodes -> {
                if (!p.equals(profile.getValue())) {
                    return; // le tabelle di una connessione che non è più quella scelta
                }
                table.getItems().setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE
                        || n.kind() == MetaKind.VIEW).toList());
                pickPending();
            }, e -> status.setText(Fx.message(e)));
        }

        private void proposeKeys(MetaNode node) {
            Fx.on(app.sessions().connect(profile.getValue()).thenCompose(s -> {
                try {
                    return s.metadata().tableInfo(node);
                } catch (DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }), info -> {
                if (!node.equals(table.getValue())) {
                    return;
                }
                if (!info.primaryKey().isEmpty()) {
                    keys.setText(String.join(", ", info.primaryKey()));
                } else {
                    status.setText(I18n.t("datacompare.noPrimaryKey", node.name()));
                }
            }, e -> status.setText(Fx.message(e)));
        }

        Optional<String> problem() {
            if (profile.getValue() == null) {
                return Optional.of(I18n.t("datacompare.chooseConnection", title));
            }
            if (tableMode.isSelected() && table.getValue() == null) {
                return Optional.of(I18n.t("datacompare.chooseTable", title));
            }
            if (queryMode.isSelected() && query.getText().isBlank()) {
                return Optional.of(I18n.t("datacompare.writeQuery", title));
            }
            return Optional.empty();
        }

        /** Ciò che è scelto adesso; dopo {@link #problem()} vuoto, tutto quello che serve a leggere. */
        Part part() {
            boolean one = tableMode.isSelected();
            ConnectionProfile p = profile.getValue();
            return new Part(p, one ? table.getValue() : null, one ? "" : query.getText(), (p == null ? "" : p.name())
                    + " · " + (one ? TableNames.label(table.getItems(), table.getValue())
                            : I18n.t("datacompare.query")));
        }

        @Override
        public String toString() {
            return isLeft ? "left" : "right";
        }
    }
}

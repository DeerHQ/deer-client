package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.IndexDetail;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.Observable;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.control.cell.ComboBoxTableCell;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Il progettista della struttura di una tabella, come «Create table» ed
 * «Edit table» di DBeaver: nome e commento, una griglia modificabile delle
 * colonne, gli indici e le chiavi esterne. Per una tabella nuova genera il
 * {@code CREATE TABLE}; per una esistente le {@code ALTER TABLE} della
 * differenza ({@link TableDiff}). Il DDL lo scrive un {@link DdlDialect}.
 *
 * <p>Il progettista non esegue nulla: «Applica» passa lo script a
 * {@code onApply}, «Apri nell'editor SQL» a {@code onOpenInEditor}.
 */
public final class TableDesigner extends BorderPane {
    /** I tipi proposti nella colonna «Tipo»; si può scriverne un altro. */
    public static final List<String> COMMON_TYPES = List.of("INTEGER", "BIGINT", "SMALLINT", "DECIMAL", "NUMERIC",
            "REAL", "DOUBLE PRECISION", "FLOAT", "BOOLEAN", "CHAR", "VARCHAR", "TEXT", "DATE", "TIME", "TIMESTAMP",
            "TIMESTAMP WITH TIME ZONE", "BLOB", "CLOB", "BINARY", "VARBINARY", "UUID", "JSON");
    private static final List<String> RULES = List.of("NO ACTION", "RESTRICT", "CASCADE", "SET NULL", "SET DEFAULT");

    private final DdlDialect dialect;
    private final Consumer<String> onApply;
    private final Consumer<String> onOpenInEditor;
    private TableSpec original;
    private TableRef target;
    /** Ciò che la finestra mostra senza modifiche dell'utente; {@code null} finché la tabella è nuova. */
    private TableSpec unedited;
    /** Vero mentre uno script di questo progettista è in corso: un altro ripeterebbe le stesse istruzioni. */
    private boolean applying;
    /** Chi controlla l'impatto prima di togliere una colonna esistente; {@code null} se nessuno. */
    private ColumnDropCheck columnDropCheck;

    /** Chi mostra il lineage di una colonna esistente; {@code null} se nessuno. */
    private java.util.function.BiConsumer<TableRef, String> columnLineage;
    private final Button lineageButton = new Button(I18n.t("features.designer.lineage"));

    /** Il controllo prima di togliere una colonna che esiste già nel database. */
    @FunctionalInterface
    public interface ColumnDropCheck {
        /** Mostra che cosa usa la colonna e chiama {@code proceed} solo se l'utente conferma. */
        void check(TableRef table, String column, Runnable proceed);
    }

    private final TextField nameField = new TextField();
    private final TextField commentField = new TextField();
    private final Label modeLabel = new Label();
    private final Label schemaLabel = new Label();
    private final Label problemsLabel = new Label();
    /** I tipi che il server ha solo dalla sua versione. */
    private List<String> versionTypes = List.of();
    private final ObservableList<String> typeChoices = FXCollections.observableArrayList(COMMON_TYPES);
    private final ObservableList<ColumnRow> columns = FXCollections.observableArrayList(ColumnRow::observables);
    private final ObservableList<IndexRow> indexes = FXCollections.observableArrayList(IndexRow::observables);
    private final ObservableList<ForeignKeyRow> foreignKeys =
            FXCollections.observableArrayList(ForeignKeyRow::observables);
    private final TableView<ColumnRow> columnTable = A11y.name(new TableView<>(columns),
            I18n.t("access.designerColumns"));
    private final TableView<IndexRow> indexTable = A11y.name(new TableView<>(indexes), I18n.t("access.indexesTable"));
    private final TableView<ForeignKeyRow> foreignKeyTable = A11y.name(new TableView<>(foreignKeys),
            I18n.t("access.foreignKeysTable"));
    private final TextArea sqlArea = FeatureSupport.codeArea();
    private final LockNoticePane lockNotice = new LockNoticePane();
    /** La sessione per l'avviso sui blocchi; {@code null} senza connessione. */
    private java.util.function.Supplier<CompletableFuture<deer.client.engine.DatabaseSession>> lockSession;
    private java.util.function.Function<String, List<String>> statements;
    private final TabPane tabs = new TabPane();
    private final Tab sqlTab = new Tab(I18n.t("features.designer.tab.sql"));
    private final Button applyButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.designer.apply")), deer.client.app.ui.Icon.CHECK);
    private int newColumns;
    private final Button sizeButton = new Button(I18n.t("features.designer.size"));
    private Runnable estimateSize;

    /**
     * Il progettista di una tabella nuova.
     *
     * @param dialect il dialetto del DDL
     * @param newTable catalogo e schema della tabella; il nome è quello proposto, anche vuoto
     * @param onApply riceve lo script quando l'utente preme «Applica»
     * @param onOpenInEditor riceve lo script quando l'utente lo apre nell'editor SQL
     */
    public TableDesigner(DdlDialect dialect, TableRef newTable, Consumer<String> onApply,
            Consumer<String> onOpenInEditor) {
        this.dialect = dialect;
        this.onApply = onApply;
        this.onOpenInEditor = onOpenInEditor;
        build();
        startNew(newTable);
    }

    /**
     * Il progettista di una tabella esistente.
     *
     * @param dialect il dialetto del DDL
     * @param existing la struttura letta dal catalogo
     * @param onApply riceve le {@code ALTER TABLE} quando l'utente preme «Applica»
     * @param onOpenInEditor riceve lo script quando l'utente lo apre nell'editor SQL
     */
    public TableDesigner(DdlDialect dialect, TableInfo existing, Consumer<String> onApply,
            Consumer<String> onOpenInEditor) {
        this.dialect = dialect;
        this.onApply = onApply;
        this.onOpenInEditor = onOpenInEditor;
        build();
        load(existing);
    }

    /** Il progettista di una tabella nuova nello schema dato, con il dialetto standard del database del profilo. */
    public static TableDesigner create(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<String> onApply, Consumer<String> onOpenInEditor) {
        return withInsight(app, profile, new TableDesigner(GenericDdlDialect.forProfile(app, profile),
                new TableRef(catalog, schema, ""), onApply, onOpenInEditor));
    }

    /** La stima dello spazio di ciò che la finestra mostra adesso, chiave primaria compresa. */
    private void estimateSize(AppContext app, ConnectionProfile profile, deer.client.db.DatabasePlugin plugin) {
        columnTable.edit(-1, null);
        indexTable.edit(-1, null);
        TableSpec spec = currentSpec();
        var keys = new ArrayList<deer.client.app.load.SizeEstimateWindow.Key>();
        List<String> primary = spec.columns().stream().filter(ColumnSpec::primaryKey).map(ColumnSpec::name)
                .toList();
        if (!primary.isEmpty()) {
            keys.add(new deer.client.app.load.SizeEstimateWindow.Key("PK", primary));
        }
        spec.indexes().forEach(i -> keys.add(new deer.client.app.load.SizeEstimateWindow.Key(i.name(), i.columns())));
        deer.client.app.load.SizeEstimateWindow.design(app, profile, plugin, spec.table().name(),
                spec.columns().stream().map(c -> new deer.client.app.load.SizeEstimateWindow.Planned(c.name(),
                        c.type(), c.length())).toList(), keys);
    }

    /** Impatto e lineage delle colonne che esistono già: servono appena la tabella è nel database. */
    private static TableDesigner withInsight(AppContext app, ConnectionProfile profile, TableDesigner d) {
        d.columnDropCheck = (t, c, go) -> deer.client.app.insight.ImpactDialog.beforeDrop(app, profile,
                new deer.client.analysis.impact.ImpactTarget(t.catalog(), t.schema(), t.name(), c), go);
        d.columnLineage = (t, c) -> deer.client.app.insight.LineageWindow.show(app, null, profile, t.catalog(),
                t.schema(), t.name(), c);
        d.lockSession = () -> app.sessions().connect(profile);
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.versionTypes()), types -> {
            d.versionTypes = types;
            types.stream().filter(t -> !d.typeChoices.contains(t)).forEach(d.typeChoices::add);
        }, e -> { });
        var flavor = app.plugins().byId(profile.driverId()).map(deer.client.db.DatabasePlugin::flavor)
                .orElse(deer.client.sql.SqlFlavor.STANDARD);
        d.statements = script -> new deer.client.sql.SqlScriptSplitter(flavor).split(script).stream()
                .map(deer.client.sql.SqlStatement::text).toList();
        d.showMode();
        var admin = app.plugins().byId(profile.driverId()).map(p -> p.admin()).orElse(null);
        if (admin != null && d.target != null) {
            boolean exists = d.original != null;
            MetaNode node = exists ? new MetaNode(deer.client.db.MetaKind.TABLE, d.target.name(), d.target.catalog(),
                    d.target.schema(), null, null, "", false)
                    : MetaNode.folder(deer.client.db.MetaKind.TABLE, "Tabelle", d.target.catalog(),
                            d.target.schema(), null);
            if (!admin.forms(node).isEmpty()) {
                d.tabs.getTabs().add(d.tabs.getTabs().indexOf(d.sqlTab), deer.client.app.admin.TableDetails.options(
                        app, profile, node, d.onOpenInEditor));
            }
        }
        app.plugins().byId(profile.driverId()).filter(p -> p.sizeEstimates().isPresent()).ifPresent(p -> {
            d.sizeButton.setVisible(true);
            d.sizeButton.setManaged(true);
            d.estimateSize = () -> d.estimateSize(app, profile, p);
        });
        return d;
    }

    /**
     * Legge la struttura della tabella e apre il progettista. Il future si
     * completa sul thread dell'interfaccia; va chiamato da lì, perché la
     * connessione può chiedere la password.
     */
    public static CompletableFuture<TableDesigner> edit(AppContext app, ConnectionProfile profile, MetaNode table,
            Consumer<String> onApply, Consumer<String> onOpenInEditor) {
        CompletableFuture<TableDesigner> result = new CompletableFuture<>();
        CompletableFuture<TableInfo> info = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().tableToEdit(table);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(info, i -> result.complete(withInsight(app, profile, new TableDesigner(
                GenericDdlDialect.forProfile(app, profile), i, onApply, onOpenInEditor))),
                result::completeExceptionally);
        return result;
    }

    /** Riparte dalla struttura di una tabella esistente. */
    public void load(TableInfo info) {
        start(TableSpec.fromTableInfo(info));
    }

    private void start(TableSpec existing) {
        original = existing;
        target = existing.table();
        showMode();
        fill(existing);
        unedited = currentSpec();
    }

    /**
     * La tabella nel database ora è questa: il progettista la modifica, anche se finora la creava. Ciò che
     * l'utente ha scritto e il database non ha ancora resta nella finestra.
     *
     * @param now la struttura che c'è adesso
     * @param done ciò che lo script riuscito chiedeva: se la finestra è ancora così non resta niente da fare
     */
    void follow(TableSpec now, TableSpec done) {
        TableSpec wanted = currentSpec();
        TableSpec before = original;
        start(now);
        if (!wanted.equals(done)) {
            fill(TableDiff.remaining(before, wanted, now));
        }
    }

    /** Dove sono arrivate le colonne con uno script fermato a metà; {@code null} se non si sa. */
    TableDiff.Progress progress(TableSpec before, TableSpec wanted, TableSpec now, int executed) {
        return before == null ? null : TableDiff.progress(before, wanted, now, executed, dialect);
    }

    /**
     * Lo script si è fermato a metà: la tabella nel database ora è questa, e nella finestra resta ciò che manca.
     *
     * @param progress vedi {@link #progress}
     */
    void resume(TableSpec now, TableDiff.Progress progress) {
        TableSpec wanted = currentSpec();
        TableSpec before = original;
        start(now);
        fill(TableDiff.remaining(before, wanted, now, progress));
    }

    /** Come {@link #follow(TableSpec, TableSpec)}, se l'utente non ha scritto niente dall'ultima volta. */
    void follow(TableSpec now) {
        follow(now, unedited);
    }

    /**
     * Ciò che si era applicato è stato annullato: si torna alla tabella che c'è. Se intanto l'utente ha scritto
     * altro non si butta niente, e torna da applicare anche ciò che il rollback ha tolto.
     *
     * @param before la struttura prima della transazione, o {@code null} se la tabella è nata lì
     * @param names i nomi che le colonne avevano allora
     */
    void undone(TableSpec now, TableSpec before, FormerNames names) {
        TableSpec wanted = currentSpec();
        if (wanted.equals(unedited)) {
            start(now);
        } else if (!now.equals(original)) {
            // Se è uguale il motore aveva già confermato il DDL, come MySQL: non è tornato indietro niente.
            start(now);
            fill(TableDiff.remaining(before, names.restore(wanted), now));
        }
    }

    /** La tabella com'è nel database; per una nuova, il catalogo e lo schema in cui nascerà. */
    TableRef target() {
        return target;
    }

    /** La struttura da cui partono le modifiche, o {@code null} se la tabella è nuova. */
    TableSpec original() {
        return original;
    }

    /** La creazione è stata annullata: si riparte da una tabella nuova, con ciò che la finestra mostra. */
    void createAgain(TableRef ref) {
        TableSpec wanted = currentSpec();
        original = null;
        target = ref;
        showMode();
        fill(wanted.withTable(ref.withName(wanted.table().name())).withColumns(wanted.columns().stream()
                .map(c -> c.withOriginalName(null)).toList()));
    }

    /** Uno script di questo progettista è partito o finito: finché è in corso non se ne applica un altro. */
    void setApplying(boolean running) {
        applying = running;
        changed();
    }

    /** Vero se il progettista crea una tabella nuova. */
    public boolean isNewTable() {
        return original == null;
    }

    /** La struttura come è ora nel progettista. */
    public TableSpec currentSpec() {
        List<ColumnSpec> cols = columns.stream().map(ColumnRow::toSpec).toList();
        List<IndexSpec> idx = indexes.stream().map(IndexRow::toSpec).toList();
        List<ForeignKeySpec> fks = foreignKeys.stream().map(ForeignKeyRow::toSpec).toList();
        return new TableSpec(target.withName(nameField.getText().strip()), cols, idx, fks, commentField.getText(),
                original == null ? "" : original.primaryKeyName());
    }

    /** I problemi che impediscono di generare il DDL; vuota se non ce ne sono. */
    public List<String> problems() {
        List<String> out = new ArrayList<>();
        for (ColumnRow r : columns) {
            if (ColumnRow.parseSize(r.length.get()) < 0 || ColumnRow.parseSize(r.scale.get()) < 0) {
                out.add(I18n.t("features.designer.problem.size", r.name.get()));
            }
        }
        TableSpec spec = currentSpec();
        out.addAll(TableValidation.problems(spec));
        out.addAll(TableValidation.autoIncrementProblems(original, spec, dialect));
        if (original != null) {
            out.addAll(TableDiff.problems(original, spec, dialect));
        }
        return out;
    }

    /** Lo script: {@code CREATE TABLE} per una tabella nuova, le {@code ALTER TABLE} per una esistente. */
    public String script() {
        TableSpec spec = currentSpec();
        List<String> statements = original == null ? dialect.createTable(spec)
                : TableDiff.alterStatements(original, spec, dialect);
        return DdlScript.join(statements);
    }

    /** Il progettista dentro una scheda chiudibile, con il nome della tabella come titolo. */
    public Tab asTab() {
        Tab tab = new Tab();
        tab.textProperty().bind(nameField.textProperty().map(n -> n.isBlank() ? I18n.t("features.designer.newTable")
                : n));
        tab.setGraphic(deer.client.app.ui.Icons.get(deer.client.app.ui.Icon.EDIT));
        tab.setContent(this);
        return tab;
    }

    // ------------------------------------------------------------------ costruzione

    private void build() {
        getStyleClass().add("table-designer");
        modeLabel.getStyleClass().add("feature-title");
        schemaLabel.getStyleClass().add("muted");
        nameField.setPromptText(I18n.t("features.designer.tableName"));
        commentField.setPromptText(I18n.t("features.designer.comment"));
        GridPane header = new GridPane();
        header.setHgap(8);
        header.setVgap(6);
        header.setPadding(new Insets(8));
        header.getStyleClass().add("feature-header");
        ColumnConstraints labels = new ColumnConstraints();
        ColumnConstraints fields = new ColumnConstraints();
        fields.setHgrow(Priority.ALWAYS);
        fields.setMaxWidth(640);
        header.getColumnConstraints().addAll(labels, fields);
        HBox title = new HBox(12, modeLabel, schemaLabel);
        title.setAlignment(Pos.BASELINE_LEFT);
        header.add(title, 0, 0, 2, 1);
        header.addRow(1, new Label(I18n.t("features.designer.tableName")), nameField);
        header.addRow(2, new Label(I18n.t("features.designer.comment")), commentField);
        A11y.form(header);
        setTop(header);

        Tab columnsTab = new Tab(I18n.t("features.designer.tab.columns"), columnsPane());
        Tab indexesTab = new Tab(I18n.t("features.designer.tab.indexes"), indexesPane());
        Tab fkTab = new Tab(I18n.t("features.designer.tab.foreignKeys"), foreignKeysPane());
        VBox.setVgrow(sqlArea, javafx.scene.layout.Priority.ALWAYS);
        sqlTab.setContent(new VBox(sqlArea, lockNotice));
        tabs.getTabs().addAll(columnsTab, indexesTab, fkTab, sqlTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        A11y.name(tabs, I18n.t("access.designerTabs"));
        A11y.name(sqlArea, I18n.t("access.designerDdl"));
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            // Una cella ancora aperta si conferma prima di leggere la struttura.
            columnTable.edit(-1, null);
            indexTable.edit(-1, null);
            foreignKeyTable.edit(-1, null);
            if (b == sqlTab) {
                refreshSql();
            }
        });
        setCenter(tabs);

        problemsLabel.getStyleClass().add("feature-problems");
        problemsLabel.setWrapText(true);
        problemsLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(problemsLabel, Priority.ALWAYS);
        Button preview = FeatureSupport.button(I18n.t("features.designer.preview"), null, this::preview);
        deer.client.app.ui.Icons.with(preview, deer.client.app.ui.Icon.CODE);
        Button open = FeatureSupport.button(I18n.t("features.designer.openInEditor"), null, this::openInEditor);
        deer.client.app.ui.Icons.with(open, deer.client.app.ui.Icon.EXTERNAL);
        applyButton.setOnAction(e -> apply());
        applyButton.setDefaultButton(true);
        sizeButton.setOnAction(e -> estimateSize.run());
        sizeButton.setVisible(false);
        sizeButton.setManaged(false);
        HBox bottom = new HBox(8, problemsLabel, sizeButton, preview, open, applyButton);
        bottom.setAlignment(Pos.CENTER_RIGHT);
        bottom.setPadding(new Insets(6, 8, 6, 8));
        bottom.getStyleClass().add("feature-bar");
        setBottom(bottom);

        nameField.textProperty().addListener((o, a, b) -> changed());
        commentField.textProperty().addListener((o, a, b) -> changed());
        columns.addListener((ListChangeListener<ColumnRow>) c -> changed());
        indexes.addListener((ListChangeListener<IndexRow>) c -> changed());
        foreignKeys.addListener((ListChangeListener<ForeignKeyRow>) c -> changed());
    }

    private Region columnsPane() {
        columnTable.setEditable(true);
        columnTable.setPlaceholder(new Label(I18n.t("features.designer.noColumns")));
        columnTable.getStyleClass().add("designer-columns");
        TableColumn<ColumnRow, String> type = new TableColumn<>(I18n.t("features.designer.col.type"));
        type.setCellValueFactory(cd -> cd.getValue().type);
        type.setCellFactory(c -> new EditableCell<>(typeChoices));
        type.setPrefWidth(150);
        type.setSortable(false);
        columnTable.getColumns().add(textColumn(I18n.t("features.designer.col.name"), r -> r.name, 160));
        columnTable.getColumns().add(type);
        columnTable.getColumns().add(textColumn(I18n.t("features.designer.col.length"), r -> r.length, 85));
        columnTable.getColumns().add(textColumn(I18n.t("features.designer.col.scale"), r -> r.scale, 60));
        columnTable.getColumns().add(checkColumn(I18n.t("features.designer.col.notNull"), r -> r.notNull, 70));
        columnTable.getColumns().add(textColumn(I18n.t("features.designer.col.default"), r -> r.defaultValue, 120));
        columnTable.getColumns().add(checkColumn(I18n.t("features.designer.col.primaryKey"), r -> r.primaryKey, 45));
        columnTable.getColumns().add(checkColumn(I18n.t("features.designer.col.autoIncrement"), r -> r.autoIncrement,
                55));
        columnTable.getColumns().add(textColumn(I18n.t("features.designer.col.comment"), r -> r.comment, 200));

        Button add = FeatureSupport.button(I18n.t("features.designer.addColumn"), null, this::addColumn);
        deer.client.app.ui.Icons.with(add, deer.client.app.ui.Icon.ADD);
        Button remove = FeatureSupport.button(I18n.t("features.designer.removeColumn"), null,
                this::removeColumn);
        deer.client.app.ui.Icons.with(remove, deer.client.app.ui.Icon.TRASH);
        Button up = FeatureSupport.button("", I18n.t("features.designer.moveUp"), () -> move(-1));
        deer.client.app.ui.Icons.only(up, deer.client.app.ui.Icon.CHEVRON_UP, I18n.t("features.designer.moveUp"));
        Button down = FeatureSupport.button("", I18n.t("features.designer.moveDown"), () -> move(1));
        deer.client.app.ui.Icons.only(down, deer.client.app.ui.Icon.CHEVRON_DOWN, I18n.t("features.designer.moveDown"));
        remove.disableProperty().bind(columnTable.getSelectionModel().selectedItemProperty().isNull());
        up.disableProperty().bind(remove.disableProperty());
        down.disableProperty().bind(remove.disableProperty());
        lineageButton.setTooltip(new javafx.scene.control.Tooltip(I18n.t("features.designer.lineageTip")));
        lineageButton.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> lineageColumn() == null, columnTable.getSelectionModel().selectedItemProperty()));
        lineageButton.setOnAction(e -> {
            String column = lineageColumn();
            if (column != null && columnLineage != null) {
                columnLineage.accept(target, column);
            }
        });
        return withToolbar(columnTable, add, remove, up, down, lineageButton);
    }

    private Region indexesPane() {
        indexTable.setEditable(true);
        indexTable.setPlaceholder(new Label(I18n.t("features.designer.noIndexes")));
        indexTable.getColumns().add(textColumn(I18n.t("features.designer.col.name"), r -> r.name, 200));
        indexTable.getColumns().add(checkColumn(I18n.t("features.designer.col.unique"), r -> r.unique, 70));
        indexTable.getColumns().add(textColumn(I18n.t("features.designer.col.columns"), r -> r.columns, 320));
        TableColumn<IndexRow, String> more = new TableColumn<>(I18n.t("features.designer.col.indexDetail"));
        more.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().more()));
        more.setEditable(false);
        more.setPrefWidth(240);
        indexTable.getColumns().add(more);
        Button add = FeatureSupport.button(I18n.t("features.designer.addIndex"), null, () -> {
            IndexRow row = new IndexRow(new IndexSpec(suggestName("idx"), false, selectedColumnNames()));
            indexes.add(row);
            indexTable.getSelectionModel().select(row);
        });
        deer.client.app.ui.Icons.with(add, deer.client.app.ui.Icon.ADD);
        Button remove = FeatureSupport.button(I18n.t("features.designer.remove"), null,
                () -> removeSelected(indexTable, indexes));
        deer.client.app.ui.Icons.with(remove, deer.client.app.ui.Icon.TRASH);
        remove.disableProperty().bind(indexTable.getSelectionModel().selectedItemProperty().isNull());
        Label hint = new Label(I18n.t("features.designer.listHint"));
        hint.getStyleClass().add("muted");
        return withToolbar(indexTable, add, remove, hint);
    }

    private Region foreignKeysPane() {
        foreignKeyTable.setEditable(true);
        foreignKeyTable.setPlaceholder(new Label(I18n.t("features.designer.noForeignKeys")));
        foreignKeyTable.getColumns().add(textColumn(I18n.t("features.designer.col.name"), r -> r.name, 160));
        foreignKeyTable.getColumns().add(textColumn(I18n.t("features.designer.col.columns"), r -> r.columns, 140));
        foreignKeyTable.getColumns().add(textColumn(I18n.t("features.designer.col.refTable"), r -> r.refTable, 160));
        foreignKeyTable.getColumns().add(textColumn(I18n.t("features.designer.col.refColumns"), r -> r.refColumns,
                140));
        foreignKeyTable.getColumns().add(ruleColumn(I18n.t("features.designer.col.onUpdate"), r -> r.onUpdate));
        foreignKeyTable.getColumns().add(ruleColumn(I18n.t("features.designer.col.onDelete"), r -> r.onDelete));
        Button add = FeatureSupport.button(I18n.t("features.designer.addForeignKey"), null, () -> {
            ForeignKeyRow row = new ForeignKeyRow(new ForeignKeySpec(suggestName("fk"), selectedColumnNames(),
                    null, "", List.of(), null, null));
            foreignKeys.add(row);
            foreignKeyTable.getSelectionModel().select(row);
        });
        deer.client.app.ui.Icons.with(add, deer.client.app.ui.Icon.ADD);
        Button remove = FeatureSupport.button(I18n.t("features.designer.remove"), null,
                () -> removeSelected(foreignKeyTable, foreignKeys));
        deer.client.app.ui.Icons.with(remove, deer.client.app.ui.Icon.TRASH);
        remove.disableProperty().bind(foreignKeyTable.getSelectionModel().selectedItemProperty().isNull());
        Label hint = new Label(I18n.t("features.designer.listHint"));
        hint.getStyleClass().add("muted");
        return withToolbar(foreignKeyTable, add, remove, hint);
    }

    private static Region withToolbar(TableView<?> table, javafx.scene.Node... controls) {
        HBox bar = new HBox(6, controls);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 6, 4, 6));
        bar.getStyleClass().add("feature-toolbar");
        VBox box = new VBox(bar, table);
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private static <R> TableColumn<R, String> textColumn(String title, Function<R, StringProperty> property,
            double width) {
        TableColumn<R, String> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> property.apply(cd.getValue()));
        col.setCellFactory(c -> new EditableCell<>());
        col.setPrefWidth(width);
        col.setSortable(false);
        return col;
    }

    private static <R> TableColumn<R, Boolean> checkColumn(String title, Function<R, BooleanProperty> property,
            double width) {
        TableColumn<R, Boolean> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> property.apply(cd.getValue()));
        // La casella di ogni riga porta il nome della colonna: «Chiave primaria», «Non nullo»…
        col.setCellFactory(c -> A11y.checkCell(new CheckBoxTableCell<>(i -> col.getCellObservableValue(i)), col::getText));
        col.setPrefWidth(width);
        col.setSortable(false);
        col.getStyleClass().add("designer-check");
        return col;
    }

    private static TableColumn<ForeignKeyRow, String> ruleColumn(String title,
            Function<ForeignKeyRow, StringProperty> property) {
        TableColumn<ForeignKeyRow, String> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> property.apply(cd.getValue()));
        col.setCellFactory(ComboBoxTableCell.forTableColumn(FXCollections.observableArrayList(RULES)));
        col.setPrefWidth(110);
        col.setSortable(false);
        return col;
    }

    // ------------------------------------------------------------------ stato

    private void startNew(TableRef ref) {
        original = null;
        target = ref;
        showMode();
        ColumnSpec id = new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, "");
        fill(new TableSpec(ref, List.of(id), List.of(), List.of(), ""));
    }

    private void showMode() {
        modeLabel.setText(I18n.t(original == null ? "features.designer.newTable" : "features.designer.editTable"));
        // Il lineage vale per una colonna che esiste già nel database.
        lineageButton.setVisible(original != null && columnLineage != null);
        lineageButton.setManaged(lineageButton.isVisible());
    }

    private void fill(TableSpec spec) {
        String schema = spec.table().schema();
        schemaLabel.setText(schema == null || schema.isEmpty() ? "" : I18n.t("features.designer.schema", schema));
        nameField.setText(spec.table().name());
        commentField.setText(spec.comment());
        Set<String> types = new LinkedHashSet<>(COMMON_TYPES);
        types.addAll(versionTypes);
        for (ColumnSpec c : spec.columns()) {
            if (!c.type().isEmpty()) {
                types.add(c.type());
            }
        }
        typeChoices.setAll(types);
        columns.setAll(spec.columns().stream().map(this::newRow).toList());
        indexes.setAll(spec.indexes().stream().map(IndexRow::new).toList());
        foreignKeys.setAll(spec.foreignKeys().stream().map(ForeignKeyRow::new).toList());
        newColumns = 0;
        changed();
    }

    private void changed() {
        List<String> problems = problems();
        problemsLabel.setText(!problems.isEmpty() ? "⚠ " + String.join(" · ", problems)
                : applying ? I18n.t("features.designer.applying") : "");
        problemsLabel.setTooltip(problems.isEmpty() ? null : new Tooltip(String.join("\n", problems)));
        applyButton.setDisable(!problems.isEmpty());
        if (tabs.getSelectionModel().getSelectedItem() == sqlTab) {
            refreshSql();
        }
    }

    private void refreshSql() {
        List<String> problems = problems();
        if (!problems.isEmpty()) {
            sqlArea.setText(SqlComment.text(String.join("\n", problems)) + "\n");
            lockNotice.show(null, List.of(), null);
            return;
        }
        String script = script();
        sqlArea.setText(script.isEmpty() ? "-- " + I18n.t("features.designer.noChanges") + "\n" : script);
        if (lockSession != null) {
            lockNotice.show(lockSession, statements.apply(script), onOpenInEditor);
        }
    }

    private void preview() {
        tabs.getSelectionModel().select(sqlTab);
        refreshSql();
    }

    private void openInEditor() {
        if (!problems().isEmpty()) {
            preview();
            return;
        }
        onOpenInEditor.accept(script());
    }

    private void apply() {
        if (applying || deer.client.app.readonly.ReadOnlyNotice.blocked("designer")) {
            return;
        }
        List<String> problems = problems();
        if (!problems.isEmpty()) {
            Fx.error(I18n.t("features.designer.apply"), String.join("\n", problems));
            return;
        }
        String script = script();
        if (script.isBlank()) {
            Fx.info(I18n.t("features.designer.apply"), I18n.t("features.designer.noChanges"));
            return;
        }
        onApply.accept(script);
    }

    private void addColumn() {
        newColumns++;
        String name = I18n.t("features.designer.newColumnName", columns.size() + 1);
        while (columnExists(name)) {
            newColumns++;
            name = I18n.t("features.designer.newColumnName", columns.size() + newColumns);
        }
        ColumnRow row = newRow(new ColumnSpec(null, name, "VARCHAR", 255, 0, false, "", false, false, ""));
        int at = columnTable.getSelectionModel().getSelectedIndex();
        columns.add(at < 0 ? columns.size() : at + 1, row);
        columnTable.getSelectionModel().select(row);
        columnTable.scrollTo(row);
    }

    /** Una riga della griglia; quando la colonna si rinomina, indici e chiavi esterne la seguono. */
    private ColumnRow newRow(ColumnSpec spec) {
        ColumnRow row = new ColumnRow(spec);
        row.name.addListener((o, a, b) -> renameInLists(a, b));
        return row;
    }

    private void renameInLists(String oldName, String newName) {
        String from = oldName == null ? "" : oldName.strip();
        String to = newName == null ? "" : newName.strip();
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) {
            return;
        }
        for (IndexRow r : indexes) {
            r.rename(from, to);
        }
        TableRef owner = original == null ? target.withName(nameField.getText().strip()) : target;
        for (ForeignKeyRow r : foreignKeys) {
            r.rename(from, to, owner);
        }
    }

    /** Sostituisce un nome in un elenco separato da virgole, solo dove compare intero. */
    static String replaceName(String list, String from, String to) {
        List<String> names = TableValidation.splitList(list);
        if (!names.contains(from)) {
            return list;
        }
        return String.join(", ", names.stream().map(n -> n.equals(from) ? to : n).toList());
    }

    private boolean columnExists(String name) {
        return columns.stream().anyMatch(r -> r.name.get().equalsIgnoreCase(name));
    }

    private void move(int delta) {
        int i = columnTable.getSelectionModel().getSelectedIndex();
        int j = i + delta;
        if (i < 0 || j < 0 || j >= columns.size()) {
            return;
        }
        ColumnRow row = columns.remove(i);
        columns.add(j, row);
        columnTable.getSelectionModel().clearAndSelect(j);
    }

    /** Il nome nel database della colonna scelta, o {@code null} se è nuova o non ce n'è una scelta. */
    private String lineageColumn() {
        ColumnRow row = columnTable.getSelectionModel().getSelectedItem();
        return row == null || original == null || row.originalName == null || row.originalName.isEmpty() ? null
                : row.originalName;
    }

    /** Toglie la colonna scelta; se esiste già nel database, prima mostra che cosa la usa. */
    private void removeColumn() {
        ColumnRow row = columnTable.getSelectionModel().getSelectedItem();
        if (row != null && original != null && row.originalName != null && !row.originalName.isEmpty()
                && columnDropCheck != null) {
            columnDropCheck.check(target, row.originalName, () -> columns.remove(row));
        } else {
            removeSelected(columnTable, columns);
        }
    }

    private static <R> void removeSelected(TableView<R> table, ObservableList<R> rows) {
        int i = table.getSelectionModel().getSelectedIndex();
        if (i >= 0) {
            rows.remove(i);
            if (!rows.isEmpty()) {
                table.getSelectionModel().clearAndSelect(Math.min(i, rows.size() - 1));
            }
        }
    }

    private List<String> selectedColumnNames() {
        ColumnRow row = columnTable.getSelectionModel().getSelectedItem();
        return row == null || row.name.get().isBlank() ? List.of() : List.of(row.name.get().strip());
    }

    private String suggestName(String prefix) {
        String table = nameField.getText().strip();
        String base = prefix + "_" + (table.isEmpty() ? "t" : table);
        List<String> cols = selectedColumnNames();
        if (!cols.isEmpty()) {
            base += "_" + cols.getFirst();
        }
        String name = base;
        int n = 2;
        while (nameTaken(name)) {
            name = base + "_" + n++;
        }
        return name;
    }

    private boolean nameTaken(String name) {
        return indexes.stream().anyMatch(r -> r.name.get().equalsIgnoreCase(name))
                || foreignKeys.stream().anyMatch(r -> r.name.get().equalsIgnoreCase(name));
    }

    // ------------------------------------------------------------------ righe

    /** Una colonna nella griglia, con le proprietà modificabili. */
    static final class ColumnRow {
        final String originalName;
        final StringProperty name = new SimpleStringProperty();
        final StringProperty type = new SimpleStringProperty();
        final StringProperty length = new SimpleStringProperty();
        final StringProperty scale = new SimpleStringProperty();
        final BooleanProperty notNull = new SimpleBooleanProperty();
        final StringProperty defaultValue = new SimpleStringProperty();
        final BooleanProperty primaryKey = new SimpleBooleanProperty();
        final BooleanProperty autoIncrement = new SimpleBooleanProperty();
        final StringProperty comment = new SimpleStringProperty();
        /** La colonna com'era: se è calcolata, il suo predefinito è la formula. */
        private final ColumnSpec original;

        ColumnRow(ColumnSpec c) {
            originalName = c.originalName();
            original = c;
            name.set(c.name());
            type.set(c.type());
            length.set(c.length() > 0 ? Integer.toString(c.length()) : "");
            scale.set(c.scale() > 0 ? Integer.toString(c.scale()) : "");
            notNull.set(c.notNull());
            defaultValue.set(c.defaultValue());
            primaryKey.set(c.primaryKey());
            autoIncrement.set(c.autoIncrement());
            comment.set(c.comment());
            TypeSize.follow(type, TypeSize::of, length, scale);
            // Una colonna della chiave primaria non accetta NULL.
            primaryKey.addListener((o, a, b) -> {
                if (b) {
                    notNull.set(true);
                }
            });
        }

        Observable[] observables() {
            return new Observable[] {name, type, length, scale, notNull, defaultValue, primaryKey, autoIncrement,
                comment};
        }

        ColumnSpec toSpec() {
            String value = defaultValue.get() == null ? "" : defaultValue.get().strip();
            // Senza la formula, che c'era, la colonna non è più calcolata.
            boolean generated = original.generated() && (!value.isEmpty() || original.defaultValue().isBlank());
            return new ColumnSpec(originalName, name.get(), type.get(), Math.max(0, parseSize(length.get())),
                    Math.max(0, parseSize(scale.get())), notNull.get(), value, primaryKey.get(),
                    autoIncrement.get(), comment.get(), generated ? generation(value)
                            : original.generated() ? "" : original.generation(), generated, original.keyPosition());
        }

        /** Come si calcola il valore, con la formula scritta adesso: il resto, per esempio se si salva, resta. */
        private String generation(String formula) {
            String was = "(" + original.defaultValue().strip() + ")";
            int at = original.generation().indexOf(was);
            return at < 0 ? "" : original.generation().substring(0, at) + "(" + formula + ")"
                    + original.generation().substring(at + was.length());
        }

        /** Il numero scritto dall'utente; 0 se vuoto, -1 se non è un numero intero non negativo. */
        static int parseSize(String text) {
            String t = text == null ? "" : text.strip();
            if (t.isEmpty()) {
                return 0;
            }
            try {
                int n = Integer.parseInt(t);
                return n < 0 ? -1 : n;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
    }

    /** Un indice nella griglia degli indici. */
    static final class IndexRow {
        final StringProperty name = new SimpleStringProperty();
        final BooleanProperty unique = new SimpleBooleanProperty();
        final StringProperty columns = new SimpleStringProperty();

        /** L'indice com'era: la condizione e il resto non si cambiano qui, ma non si devono perdere. */
        private IndexSpec original;
        private String shown;

        IndexRow(IndexSpec index) {
            original = index;
            name.set(index.name());
            unique.set(index.unique());
            shown = String.join(", ", index.columns());
            columns.set(shown);
        }

        /** Ciò che l'indice ha oltre alle colonne: qui si legge soltanto. */
        String more() {
            return original.detail() == null ? "" : original.toDef().description();
        }

        /** Una colonna della tabella ha un altro nome: l'indice resta quello. */
        void rename(String from, String to) {
            boolean same = shown.equals(columns.get());
            original = original.withColumns(original.columns().stream().map(c -> c.equals(from) ? to : c).toList());
            shown = String.join(", ", original.columns());
            columns.set(same ? shown : replaceName(columns.get(), from, to));
        }

        Observable[] observables() {
            return new Observable[] {name, unique, columns};
        }

        IndexSpec toSpec() {
            if (shown.equals(columns.get())) {
                // L'elenco non è cambiato: un'espressione può avere virgole, quindi non si rilegge dal testo.
                return new IndexSpec(name.get(), unique.get(), original.columns(), original.detail());
            }
            // Con altre colonne vale ancora la condizione, non la forma scritta per quelle di prima.
            IndexDetail old = original.detail();
            return new IndexSpec(name.get(), unique.get(), TableValidation.splitList(columns.get()), old == null ? null
                    : new IndexDetail(old.dialect(), old.kind(), "", old.predicate()));
        }
    }

    /** Una chiave esterna nella griglia delle chiavi esterne. */
    static final class ForeignKeyRow {
        final StringProperty name = new SimpleStringProperty();
        final StringProperty columns = new SimpleStringProperty();
        final StringProperty refTable = new SimpleStringProperty();
        final StringProperty refColumns = new SimpleStringProperty();
        final StringProperty onUpdate = new SimpleStringProperty();
        final StringProperty onDelete = new SimpleStringProperty();
        /** La chiave com'è stata letta: ciò che nella riga non è cambiato si prende da qui, non dal testo. */
        private ForeignKeySpec original;

        ForeignKeyRow(ForeignKeySpec fk) {
            original = fk;
            name.set(fk.name());
            columns.set(String.join(", ", fk.columns()));
            refTable.set(shownTable(fk));
            refColumns.set(String.join(", ", fk.refColumns()));
            onUpdate.set(fk.onUpdate());
            onDelete.set(fk.onDelete());
        }

        Observable[] observables() {
            return new Observable[] {name, columns, refTable, refColumns, onUpdate, onDelete};
        }

        /** Una colonna della tabella ha un altro nome: la chiave resta quella. */
        void rename(String from, String to, TableRef owner) {
            boolean same = String.join(", ", original.columns()).equals(columns.get());
            boolean sameRef = String.join(", ", original.refColumns()).equals(refColumns.get());
            boolean self = toSpec().references(owner);
            original = original.renameColumns(Map.of(from, to), self);
            columns.set(same ? String.join(", ", original.columns()) : replaceName(columns.get(), from, to));
            if (self) {
                refColumns.set(sameRef ? String.join(", ", original.refColumns())
                        : replaceName(refColumns.get(), from, to));
            }
        }

        ForeignKeySpec toSpec() {
            String schema = original.refSchema();
            String table = original.refTable();
            if (!shownTable(original).equals(refTable.get())) {
                String ref = refTable.get() == null ? "" : refTable.get().strip();
                int dot = lastDot(ref);
                schema = dot > 0 ? unquoted(ref.substring(0, dot)) : null;
                table = unquoted(ref.substring(dot > 0 ? dot + 1 : 0));
            }
            return new ForeignKeySpec(name.get(), names(original.columns(), columns.get()), schema, table,
                    names(original.refColumns(), refColumns.get()), onUpdate.get(), onDelete.get());
        }

        /** I nomi di un elenco; se il testo è ancora quello mostrato, gli originali, che possono avere virgole. */
        private static List<String> names(List<String> original, String shown) {
            return String.join(", ", original).equals(shown) ? original : TableValidation.splitList(shown);
        }

        /** Schema e tabella uniti da un punto; un nome che ha dentro un punto sta tra virgolette. */
        private static String shownTable(ForeignKeySpec fk) {
            return fk.refSchema() == null ? shownName(fk.refTable())
                    : shownName(fk.refSchema()) + "." + shownName(fk.refTable());
        }

        private static String shownName(String name) {
            return name.contains(".") || name.startsWith("\"") ? '"' + name.replace("\"", "\"\"") + '"' : name;
        }

        /** Il punto tra schema e tabella: l'ultimo fuori dalle virgolette, -1 se non c'è. */
        private static int lastDot(String ref) {
            int last = -1;
            boolean quoted = false;
            for (int i = 0; i < ref.length(); i++) {
                if (ref.charAt(i) == '"') {
                    quoted = !quoted;
                } else if (ref.charAt(i) == '.' && !quoted) {
                    last = i;
                }
            }
            return last;
        }

        private static String unquoted(String name) {
            return name.length() > 1 && name.startsWith("\"") && name.endsWith("\"")
                    ? name.substring(1, name.length() - 1).replace("\"\"", "\"") : name;
        }
    }
}

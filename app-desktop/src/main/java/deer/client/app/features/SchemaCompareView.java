package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.ItemDifference;
import deer.client.app.features.SchemaComparison.ItemType;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.app.ui.A11y;
import deer.client.app.ui.WholeButtons;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import deer.client.sqltools.diff.LineDiff;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Function;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TextArea;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * Il confronto di due schemi, anche di connessioni diverse: si scelgono
 * connessione e schema della sorgente e della destinazione, si leggono le
 * tabelle con {@code metadata().schemaModel} (e gli indici con
 * {@code tableInfo}, se richiesti) e si mostra l'esito ad albero. Accanto,
 * il DDL della tabella selezionata nei due schemi e lo script che porta la
 * destinazione alla sorgente, scritto con un {@link DdlDialect}.
 */
public final class SchemaCompareView extends BorderPane {
    private final AppContext app;
    private final Function<ConnectionProfile, DdlDialect> dialects;
    private final BiConsumer<ConnectionProfile, String> onOpenInEditor;

    private final Side source = new Side(I18n.t("features.compare.source"));
    private final Side target = new Side(I18n.t("features.compare.target"));
    private final CheckBox ignoreCase = new CheckBox(I18n.t("features.compare.ignoreCase"));
    private final CheckBox ignoreComments = new CheckBox(I18n.t("features.compare.ignoreComments"));
    private final CheckBox compareIndexes = new CheckBox(I18n.t("features.compare.compareIndexes"));
    private final CheckBox onlyDifferences = new CheckBox(I18n.t("features.compare.onlyDifferences"));
    private final CheckBox includeDrops = new CheckBox(I18n.t("features.compare.includeDrops"));
    private final CheckBox compareObjects = new CheckBox(I18n.t("features.compare.compareObjects"));
    private final CheckBox ignoreSpaces = new CheckBox(I18n.t("features.compare.ignoreSpaces"));
    private final CheckBox ignoreSchema = new CheckBox(I18n.t("features.compare.ignoreSchema"));
    private final CheckBox compareProperties = new CheckBox(I18n.t("features.compare.properties"));
    private final Button cancelButton = new Button(I18n.t("features.compare.cancel"));
    private java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
    private ObjectComparison.Result objects;
    private deer.client.db.DatabasePlugin targetPlugin;
    /** Gli oggetti che l'utente non vuole portare nella destinazione. */
    private final java.util.Set<String> excluded = new java.util.HashSet<>();
    private final javafx.scene.control.TableView<LineDiff.Row> lines = A11y.name(
            new javafx.scene.control.TableView<>(), I18n.t("features.compare.lines"));
    private final Button compareButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.compare.run")), deer.client.app.ui.Icon.DIFF);
    private final ProgressIndicator progress = new ProgressIndicator();
    private final Label summary = new Label();
    private final TreeView<DiffNode> tree = A11y.name(new TreeView<>(), I18n.t("access.compareTree"));
    private final TextArea sourceDdl = FeatureSupport.codeArea();
    private final TextArea targetDdl = FeatureSupport.codeArea();
    private final Label sourceDdlTitle = new Label();
    private final Label targetDdlTitle = new Label();
    private final TextArea scriptArea = FeatureSupport.codeArea();
    private final LockNoticePane lockNotice = new LockNoticePane();

    private final Label scriptTarget = new Label();

    private SchemaComparison.Result result;
    private Compared compared;
    /** Il numero dell'ultimo confronto: l'esito di uno più vecchio, o di scelte cambiate, si scarta. */
    private int request;
    /** Vero se c'era un esito, o stava arrivando, e una scelta è cambiata. */
    private boolean outdated;
    private int detailToken;

    /** Il confronto con il dialetto standard di ogni database. */
    public SchemaCompareView(AppContext app, BiConsumer<ConnectionProfile, String> onOpenInEditor) {
        this(app, p -> GenericDdlDialect.forProfile(app, p), onOpenInEditor);
    }

    /**
     * Il confronto con un dialetto scelto per profilo.
     *
     * @param app i servizi dell'applicazione
     * @param dialects il dialetto della destinazione, dato il suo profilo
     * @param onOpenInEditor riceve lo script, con la connessione che lo script cambia, quando l'utente lo
     *     apre nell'editor SQL
     */
    public SchemaCompareView(AppContext app, Function<ConnectionProfile, DdlDialect> dialects,
            BiConsumer<ConnectionProfile, String> onOpenInEditor) {
        this.app = app;
        this.dialects = dialects;
        this.onOpenInEditor = onOpenInEditor;
        build();
    }

    /** Sceglie connessione e schema della sorgente; lo schema si seleziona quando l'elenco è letto. */
    public void setSource(ConnectionProfile profile, String schema) {
        source.select(profile, schema);
    }

    /** Sceglie connessione e schema della destinazione. */
    public void setTarget(ConnectionProfile profile, String schema) {
        target.select(profile, schema);
    }

    /** L'esito dell'ultimo confronto, se c'è. */
    public Optional<SchemaComparison.Result> result() {
        return Optional.ofNullable(result);
    }

    /** Lo script di migrazione dell'ultimo confronto; vuoto se non c'è. */
    public String script() {
        return scriptArea.getText();
    }

    /**
     * Le istruzioni dello script di migrazione dell'ultimo confronto, una per
     * elemento; vuoto se non c'è un confronto.
     */
    public List<String> migrationStatements() {
        if (result == null || compared == null) {
            return List.of();
        }
        List<String> tables = SchemaComparison.migration(result, dialects.apply(compared.targetProfile()),
                compared.sourceSchema().schema(), compared.targetSchema().catalog(), compared.targetSchema().schema(),
                includeDrops.isSelected());
        if (objects == null) {
            return tables;
        }
        var script = ObjectScripts.script(objects,
                objects.differences().stream().filter(d -> !excluded.contains(d.key())).toList(), targetPlugin,
                compared.targetSchema(), includeDrops.isSelected());
        List<String> all = new ArrayList<>(script.before());
        all.addAll(tables);
        all.addAll(script.after());
        return all;
    }

    /** Le righe sugli oggetti da aggiungere al rapporto: differenze e cose non lette. */
    List<String> objectReport() {
        if (objects == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        objects.differences().forEach(d -> out.add(symbol(d.change()) + " " + d.kind() + " " + d.name()));
        objects.unreadable().forEach(u -> out.add(unreadableText(u)));
        return out;
    }

    private static String unreadableText(ObjectComparison.Unreadable u) {
        return I18n.t("features.compare.notRead", u.side(), u.kind() + " " + u.name(),
                String.valueOf(u.reason()));
    }

    /** I nomi di sorgente e destinazione dell'ultimo confronto, «connessione · schema». */
    public List<String> sideNames() {
        if (compared == null) {
            return List.of();
        }
        return List.of(compared.sourceProfile().name() + " · " + compared.sourceSchema().label(),
                compared.targetProfile().name() + " · " + compared.targetSchema().label());
    }

    /** Avvia il confronto, come il pulsante «Confronta». */
    public void compare() {
        if (movedAway()) {
            return;
        }
        ConnectionProfile sp = source.profile.getValue();
        ConnectionProfile tp = target.profile.getValue();
        SchemaRef ss = source.schema.getValue();
        SchemaRef ts = target.schema.getValue();
        if (sp == null || tp == null || ss == null || ts == null) {
            Fx.error(I18n.t("features.compare.title"), I18n.t("features.compare.chooseBoth"));
            return;
        }
        if (sameSchema()) {
            clearResult();
            summary.setText(I18n.t("features.compare.sameSchema"));
            return;
        }
        SchemaComparison.Options options = new SchemaComparison.Options(ignoreCase.isSelected(),
                ignoreComments.isSelected(), compareIndexes.isSelected());
        int mine = ++request;
        outdated = false;
        clearResult();
        busy(true);
        summary.setText(I18n.t("features.compare.reading"));
        boolean withObjects = compareObjects.isSelected();
        boolean withProperties = compareProperties.isSelected() && compareProperties.isVisible();
        var objectOptions = new ObjectComparison.Options(ignoreSpaces.isSelected(), ignoreComments.isSelected(),
                ignoreSchema.isSelected(), ignoreCase.isSelected());
        var stop = cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        cancelButton.setVisible(true);
        CompletableFuture<MetadataService> sm = metadata(sp);
        CompletableFuture<MetadataService> tm = metadata(tp);
        CompletableFuture<Read> a = sm.thenCompose(md -> read(md, ss, options.compareIndexes()));
        var comparison = tm.thenCompose(md ->
                a.thenCombine(read(md, ts, options.compareIndexes()), (x, y) ->
                        SchemaComparison.compare(x.tables(), y.tables(), x.traits(), y.traits(), options))
                        .thenCombine(md.viewColumnUsage(ts.schema()), (r, views) ->
                                new SchemaComparison.Result(r.tables(), r.options(), views)));
        CompletableFuture<ObjectOutcome> read = comparison.thenCompose(r -> !withObjects
                ? CompletableFuture.completedFuture(new ObjectOutcome(r, null, null))
                : sm.thenCompose(md -> ObjectScripts.read(md, ss, sp.name(), stop))
                        .thenCompose(x -> tm.thenCompose(md -> ObjectScripts.read(md, ts, tp.name(), stop))
                                .thenApplyAsync(y -> new ObjectOutcome(r,
                                        ObjectComparison.compare(x.side(), y.side(), objectOptions, stop::get),
                                        y.plugin()))));
        var compiled = !withProperties ? read : read.thenCompose(done -> done.objects() == null
                    ? CompletableFuture.completedFuture(done)
                    : sm.thenCompose(md -> tm.thenCompose(other -> ObjectScripts.withProperties(done.objects(), md,
                            ss, other, ts, objectOptions))).thenApply(all -> new ObjectOutcome(done.tables(), all,
                                    done.plugin())));
        Fx.on(compiled, r -> {
            if (mine != request) {
                return;
            }
            busy(false);
            compared = new Compared(sp, ss, tp, ts);
            objects = r.objects();
            targetPlugin = r.plugin();
            show(r.tables());
        }, e -> {
            if (mine != request) {
                return;
            }
            busy(false);
            summary.setText("");
            Fx.error(I18n.t("features.compare.title"), e);
        });
    }

    /** Apre lo script sulla connessione che cambia, come il pulsante «Apri nell'editor SQL». */
    public void openScript() {
        if (compared == null || script().isBlank()) {
            return;
        }
        Optional<ConnectionProfile> destination = ScriptDestination.find(app, I18n.t("features.compare.title"),
                compared.targetProfile());
        if (destination.isPresent()) {
            onOpenInEditor.accept(destination.get(), script());
        } else {
            source.moved();
            target.moved();
            choicesChanged();
        }
    }

    /** Il confronto dentro una scheda chiudibile. */
    public Tab asTab() {
        Tab tab = new Tab(I18n.t("features.compare.title"), this);
        tab.setGraphic(deer.client.app.ui.Icons.get(deer.client.app.ui.Icon.DIFF));
        return tab;
    }

    // ------------------------------------------------------------------ costruzione

    private void build() {
        getStyleClass().add("schema-compare");
        GridPane pickers = new GridPane();
        pickers.setHgap(8);
        pickers.setVgap(6);
        source.addTo(pickers, 0);
        target.addTo(pickers, 1);
        ignoreCase.setSelected(true);
        compareIndexes.setSelected(true);
        onlyDifferences.setSelected(true);
        compareObjects.setSelected(true);
        compareProperties.setSelected(true);
        compareProperties.disableProperty().bind(compareObjects.selectedProperty().not());
        ignoreSpaces.setSelected(true);
        ignoreSchema.setSelected(true);
        cancelButton.setVisible(false);
        cancelButton.setOnAction(e -> {
            cancelled.set(true);
            request++;
            busy(false);
            summary.setText(I18n.t("features.compare.cancelled"));
        });
        lines.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        lines.getColumns().add(lineColumn("features.compare.sourceDdl", true));
        lines.getColumns().add(lineColumn("features.compare.targetDdl", false));
        lines.setVisible(false);
        tree.setOnKeyPressed(e -> {
            var item = tree.getSelectionModel().getSelectedItem();
            if (e.getCode() == javafx.scene.input.KeyCode.SPACE && item != null && item.getValue() != null
                    && item.getValue().object() != null) {
                include(item.getValue().object(), excluded.contains(item.getValue().object().key()));
                tree.refresh();
                e.consume();
            }
        });
        progress.setVisible(false);
        progress.setPrefSize(18, 18);
        compareButton.setDefaultButton(true);
        compareButton.setOnAction(e -> compare());
        summary.getStyleClass().add("muted");
        FlowPane options = WholeButtons.row(ignoreCase, ignoreComments, compareIndexes, compareObjects,
                compareProperties, ignoreSpaces, ignoreSchema, onlyDifferences, compareButton, progress, cancelButton, summary);
        options.setHgap(12);
        VBox top = new VBox(8, pickers, options);
        top.setPadding(new Insets(8));
        top.getStyleClass().add("feature-header");
        setTop(top);

        tree.setShowRoot(false);
        tree.setCellFactory(t -> new DiffCell(excluded, this::include));
        summary.setText(I18n.t("features.compare.empty"));
        tree.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> showDetail(b));
        onlyDifferences.selectedProperty().addListener((o, a, b) -> {
            if (result != null) {
                fillTree(result);
            }
        });
        includeDrops.selectedProperty().addListener((o, a, b) -> refreshScript());

        sourceDdl.setWrapText(true);
        targetDdl.setWrapText(true);
        sourceDdlTitle.setText(I18n.t("features.compare.sourceDdl"));
        targetDdlTitle.setText(I18n.t("features.compare.targetDdl"));
        SplitPane ddl = new SplitPane(titled(sourceDdlTitle, sourceDdl), titled(targetDdlTitle, targetDdl));
        Button copy = FeatureSupport.button(I18n.t("features.copy"), null, () -> FeatureSupport.copy(script()));
        deer.client.app.ui.Icons.with(copy, deer.client.app.ui.Icon.COPY);
        Button open = FeatureSupport.button(I18n.t("features.designer.openInEditor"), null, this::openScript);
        deer.client.app.ui.Icons.with(open, deer.client.app.ui.Icon.EXTERNAL);
        Label scriptTitle = new Label(I18n.t("features.compare.script"));
        scriptTitle.getStyleClass().add("feature-subtitle");
        FlowPane scriptBar = WholeButtons.row(scriptTitle, includeDrops,
                SchemaCompareExports.reportButton(this, app.fileWork()),
                SchemaCompareExports.migrationButton(this, app.fileWork()), copy, open);
        scriptBar.setPadding(new Insets(4, 6, 4, 6));
        scriptBar.getStyleClass().add("feature-toolbar");
        scriptTitle.setLabelFor(scriptArea);
        scriptTarget.setId("script-target");
        scriptTarget.setWrapText(true);
        scriptTarget.setMinHeight(Region.USE_PREF_SIZE);
        scriptTarget.setPadding(new Insets(0, 6, 4, 6));
        VBox scriptBox = new VBox(scriptBar, scriptTarget, scriptArea, lockNotice);
        showScriptTarget();
        VBox.setVgrow(scriptArea, Priority.ALWAYS);
        SplitPane right = new SplitPane(new javafx.scene.layout.StackPane(ddl, lines), scriptBox);
        right.setOrientation(Orientation.VERTICAL);
        right.setDividerPositions(0.55);
        SplitPane center = new SplitPane(tree, right);
        center.setDividerPositions(0.33);
        setCenter(center);

        List<ConnectionProfile> profiles = app.sqlConnections();
        // Lo script vale per le scelte con cui è stato scritto: cambiandone una non resta lì, pronto per un
        // altro database.
        source.profile.valueProperty().addListener((o, a, b) -> choicesChanged());
        target.profile.valueProperty().addListener((o, a, b) -> choicesChanged());
        source.schema.valueProperty().addListener((o, a, b) -> choicesChanged());
        target.schema.valueProperty().addListener((o, a, b) -> choicesChanged());
        // Le proprietà descrittive si offrono solo se il motore della sorgente le ha.
        compareProperties.setVisible(false);
        compareProperties.managedProperty().bind(compareProperties.visibleProperty());
        source.profile.valueProperty().addListener((o, a, b) -> compareProperties.setVisible(b != null
                && app.plugins().byId(b.driverId()).map(deer.client.db.DatabasePlugin::hasSchemaProperties)
                        .orElse(false)));
        for (CheckBox option : List.of(ignoreCase, ignoreComments, compareIndexes, compareObjects,
                compareProperties, ignoreSpaces, ignoreSchema)) {
            option.selectedProperty().addListener((o, a, b) -> choicesChanged());
        }
        source.profile.setItems(FXCollections.observableArrayList(profiles));
        target.profile.setItems(FXCollections.observableArrayList(profiles));
    }

    private static Region titled(Label title, TextArea area) {
        title.getStyleClass().add("feature-subtitle");
        VBox box = new VBox(2, title, area);
        box.setPadding(new Insets(2, 4, 0, 4));
        VBox.setVgrow(area, Priority.ALWAYS);
        return box;
    }

    private void include(ObjectComparison.Difference d, boolean on) {
        if (on) {
            excluded.remove(d.key());
        } else {
            excluded.add(d.key());
        }
        refreshScript();
    }

    private static javafx.scene.control.TableColumn<LineDiff.Row, String> lineColumn(String key, boolean left) {
        var column = new javafx.scene.control.TableColumn<LineDiff.Row, String>(I18n.t(key));
        column.setSortable(false);
        column.setCellValueFactory(v -> {
            LineDiff.Row row = v.getValue();
            String mark = switch (row.kind()) {
                case EQUAL -> "  ";
                case DELETED -> "− ";
                case INSERTED -> "+ ";
                case CHANGED -> "~ ";
            };
            boolean there = (left ? row.leftLine() : row.rightLine()) >= 0;
            return new javafx.beans.property.SimpleStringProperty(there ? mark + (left ? row.left() : row.right()) : "");
        });
        return column;
    }

    private void busy(boolean on) {
        if (!on) {
            cancelButton.setVisible(false);
        }
        progress.setVisible(on);
        compareButton.setDisable(on);
    }

    /** Vero se sorgente e destinazione sono lo stesso schema della stessa connessione. */
    private boolean sameSchema() {
        ConnectionProfile sp = source.profile.getValue();
        ConnectionProfile tp = target.profile.getValue();
        SchemaRef ss = source.schema.getValue();
        return sp != null && tp != null && ss != null && sp.id().equals(tp.id())
                && ss.equals(target.schema.getValue());
    }

    /**
     * Una scelta è cambiata: l'esito e lo script di prima non valgono più, e quello di un confronto ancora in
     * corso si scarterà. Se i due lati sono lo stesso schema lo dice subito.
     */
    private void choicesChanged() {
        outdated |= result != null || progress.isVisible();
        request++;
        busy(false);
        clearResult();
        summary.setText(I18n.t(sameSchema() ? "features.compare.sameSchema"
                : outdated ? "features.compare.changed" : "features.compare.empty"));
    }

    /**
     * Vero, dopo averlo detto, se una delle connessioni scelte è stata modificata e adesso porta altrove:
     * i suoi schemi si rileggono, e il confronto si chiede di nuovo.
     */
    private boolean movedAway() {
        boolean moved = source.moved() | target.moved();
        if (moved) {
            outdated = true;
            choicesChanged();
        }
        return moved;
    }

    // ------------------------------------------------------------------ lettura

    private static CompletableFuture<Read> read(MetadataService md, SchemaRef ref, boolean withIndexes) {
        return tables(md, ref, withIndexes).thenCombine(md.unmigratedTraits(ref.catalog(), ref.schema()), Read::new);
    }

    private record Read(List<TableInfo> tables, Map<String, String> traits) {}

    /** Le tabelle di uno schema come servono a {@link SchemaComparison#compare}. */
    static CompletableFuture<List<TableInfo>> tables(MetadataService md, SchemaRef ref, boolean withIndexes) {
        return md.schemaModel(ref.catalog(), ref.schema())
                .thenCompose(tables -> withIndexes ? withIndexes(md, tables)
                        : CompletableFuture.completedFuture(tables))
                .thenCompose(md::comparableTables);
    }

    /** Rilegge ogni tabella con {@code tableInfo}, che dà anche gli indici; se una non si legge resta com'era. */
    public static CompletableFuture<List<TableInfo>> withIndexes(MetadataService md, List<TableInfo> tables) {
        List<CompletableFuture<TableInfo>> all = new ArrayList<>();
        for (TableInfo t : tables) {
            all.add(md.tableInfo(t.table()).exceptionally(e -> t));
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture<?>[]::new))
                .thenApply(v -> all.stream().map(CompletableFuture::join).toList());
    }

    /** La connessione aperta e il suo servizio dei metadati. Va chiamato dal thread dell'interfaccia. */
    private CompletableFuture<MetadataService> metadata(ConnectionProfile profile) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /**
     * Gli schemi di una connessione: dagli schemi, dai cataloghi, o uno solo se
     * il database non ne ha. Gli elenchi vengono dalla cache del profilo, come
     * nel navigator; il contenuto degli schemi da confrontare si legge invece
     * sempre dal database.
     *
     * @param cache la cache dei metadati del profilo
     * @param md il servizio che legge ciò che nella cache manca
     */
    public static CompletableFuture<List<SchemaRef>> schemas(MetadataCache cache, MetadataService md) {
        return cache.roots(md).thenCompose(roots -> {
            List<CompletableFuture<List<SchemaRef>>> parts = new ArrayList<>();
            boolean folders = false;
            for (MetaNode n : roots) {
                switch (n.kind()) {
                    case SCHEMA -> parts.add(CompletableFuture.completedFuture(
                            List.of(new SchemaRef(n.catalog(), n.schema()))));
                    case CATALOG -> parts.add(cache.children(md, n).thenApply(children -> {
                        List<SchemaRef> refs = children.stream().filter(c -> c.kind() == MetaKind.SCHEMA)
                                .map(c -> new SchemaRef(n.catalog(), c.schema())).toList();
                        return refs.isEmpty() ? List.of(new SchemaRef(n.catalog(), null)) : refs;
                    }));
                    default -> folders = true;
                }
            }
            if (parts.isEmpty() && folders) {
                return CompletableFuture.completedFuture(List.of(new SchemaRef(null, null)));
            }
            return CompletableFuture.allOf(parts.toArray(CompletableFuture<?>[]::new))
                    .thenApply(v -> parts.stream().flatMap(p -> p.join().stream()).toList());
        });
    }

    /** Catalogo e schema in cui la connessione cerca i nomi non qualificati; vuoti se il driver non li dice. */
    private static CompletableFuture<SchemaRef> current(MetadataService md) {
        return md.read(c -> new SchemaRef(c.getCatalog(), c.getSchema())).exceptionally(e -> new SchemaRef(null, null));
    }

    /**
     * Lo schema da proporre: quello chiesto, quello corrente della connessione,
     * o il primo dell'elenco.
     *
     * @param wanted il nome dello schema chiesto, o {@code null}
     * @return {@code null} se l'elenco è vuoto
     */
    static SchemaRef choose(List<SchemaRef> refs, String wanted, SchemaRef current) {
        return refs.stream().filter(r -> wanted != null && wanted.equals(r.schema())).findFirst()
                .or(() -> refs.stream().filter(r -> (r.schema() == null || r.schema().equals(current.schema()))
                        && (r.catalog() == null || r.catalog().equals(current.catalog()))).findFirst())
                .orElse(refs.isEmpty() ? null : refs.getFirst());
    }

    // ------------------------------------------------------------------ esito

    private void clearResult() {
        result = null;
        objects = null;
        excluded.clear();
        lines.getItems().clear();
        lines.setVisible(false);
        compared = null;
        tree.setRoot(null);
        sourceDdl.clear();
        targetDdl.clear();
        scriptArea.clear();
        lockNotice.show(null, List.of(), null);
        showScriptTarget();
    }

    /** Dice quale database cambia lo script mostrato. */
    private void showScriptTarget() {
        scriptTarget.setText(compared == null ? "" : I18n.t("features.compare.scriptTarget",
                ScriptDestination.name(app, compared.targetProfile(), compared.targetSchema())));
        scriptTarget.setVisible(compared != null);
        scriptTarget.setManaged(compared != null);
    }

    private static String summaryOf(SchemaComparison.Result r) {
        return I18n.t("features.compare.summary", r.count(Change.ADDED), r.count(Change.REMOVED),
                r.count(Change.CHANGED), r.count(Change.SAME));
    }

    private void show(SchemaComparison.Result r) {
        result = r;
        String text = summaryOf(r);
        if (objects != null) {
            text += " · " + I18n.t("features.compare.objectsSummary", objects.count(Change.ADDED),
                    objects.count(Change.REMOVED), objects.count(Change.CHANGED), objects.count(Change.SAME));
            if (!objects.unreadable().isEmpty()) {
                text += " · " + I18n.t("features.compare.incomplete", objects.unreadable().size());
            }
        }
        summary.setText(text);
        fillTree(r);
        refreshScript();
        showScriptTarget();
    }

    private void fillTree(SchemaComparison.Result r) {
        TreeItem<DiffNode> root = new TreeItem<>(null);
        for (TableDifference t : r.tables()) {
            if (onlyDifferences.isSelected() && t.change() == Change.SAME) {
                continue;
            }
            TreeItem<DiffNode> item = new TreeItem<>(new DiffNode(t, null));
            for (ItemDifference d : t.items()) {
                item.getChildren().add(new TreeItem<>(new DiffNode(t, d)));
            }
            item.setExpanded(t.change() == Change.CHANGED);
            root.getChildren().add(item);
        }
        if (objects != null) {
            for (ObjectComparison.Difference d : objects.objects()) {
                if (!onlyDifferences.isSelected() || d.change() != Change.SAME) {
                    root.getChildren().add(new TreeItem<>(new DiffNode(null, null, d, null)));
                }
            }
            objects.unreadable().forEach(u -> root.getChildren()
                    .add(new TreeItem<>(new DiffNode(null, null, null, unreadableText(u)))));
        }
        tree.setRoot(root);
        sourceDdl.clear();
        targetDdl.clear();
    }

    private void refreshScript() {
        if (result == null || compared == null) {
            scriptArea.clear();
            lockNotice.show(null, List.of(), null);
            return;
        }
        String text = DdlScript.join(migrationStatements());
        ConnectionProfile target = compared.targetProfile();
        lockNotice.show(() -> app.sessions().connect(target), migrationStatements(),
                sql -> onOpenInEditor.accept(target, sql));
        // Senza istruzioni non vuol dire senza differenze: alcune lo script non le sa scrivere.
        String key = objects != null && !objects.unreadable().isEmpty() ? "features.compare.unreadableScript"
                : result.differences().isEmpty() && (objects == null || objects.differences().isEmpty())
                        ? "features.compare.noDifferences" : "features.compare.noStatements";
        scriptArea.setText(!text.isEmpty() ? text : "-- " + I18n.t(key) + "\n");
    }

    private void showDetail(TreeItem<DiffNode> item) {
        int token = ++detailToken;
        if (item == null || item.getValue() == null || compared == null) {
            sourceDdl.clear();
            targetDdl.clear();
            return;
        }
        DiffNode node = item.getValue();
        lines.setVisible(node.object() != null);
        if (node.object() != null) {
            var d = node.object();
            lines.getItems().setAll(LineDiff.compare(d.source() == null ? "" : d.source().text(),
                    d.target() == null ? "" : d.target().text()).rows());
            return;
        }
        TableDifference t = node.table();
        if (t == null) {
            sourceDdl.setText(node.text());
            targetDdl.clear();
            return;
        }
        loadDdl(token, compared.sourceProfile(), t.source(), sourceDdl);
        loadDdl(token, compared.targetProfile(), t.target(), targetDdl);
    }

    private void loadDdl(int token, ConnectionProfile profile, TableInfo info, TextArea area) {
        if (info == null) {
            area.setText("-- " + I18n.t("features.compare.missing") + "\n");
            return;
        }
        area.setText("-- …");
        Fx.on(metadata(profile).thenCompose(md -> md.ddl(info.table())), ddl -> {
            if (token == detailToken) {
                area.setText(ddl);
            }
        }, e -> {
            if (token == detailToken) {
                area.setText(SqlComment.text(Fx.message(e)) + "\n");
            }
        });
    }

    // ------------------------------------------------------------------ tipi interni

    /**
     * Uno schema da confrontare.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     */
    public record SchemaRef(String catalog, String schema) {
        /** Il nome da mostrare. */
        public String label() {
            if (schema == null) {
                return catalog == null ? I18n.t("features.compare.defaultSchema") : catalog;
            }
            return catalog == null ? schema : catalog + "." + schema;
        }
    }

    private record Compared(ConnectionProfile sourceProfile, SchemaRef sourceSchema, ConnectionProfile targetProfile,
            SchemaRef targetSchema) {}

    private record ObjectOutcome(SchemaComparison.Result tables, ObjectComparison.Result objects,
            deer.client.db.DatabasePlugin plugin) {}

    /** Un nodo dell'albero: una tabella, una sua differenza, un oggetto o qualcosa che non si è letto. */
    private record DiffNode(TableDifference table, ItemDifference item, ObjectComparison.Difference object,
            String text) {
        DiffNode(TableDifference table, ItemDifference item) {
            this(table, item, null, null);
        }

        Change change() {
            if (object != null) {
                return object.change();
            }
            if (table == null) {
                return Change.CHANGED;
            }
            return item == null ? table.change() : item.change();
        }
    }

    /** Disegna un nodo con il simbolo e il colore del tipo di differenza. */
    private static final class DiffCell extends TreeCell<DiffNode> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        private final java.util.Set<String> excluded;
        private final BiConsumer<ObjectComparison.Difference, Boolean> include;

        DiffCell(java.util.Set<String> excluded, BiConsumer<ObjectComparison.Difference, Boolean> include) {
            this.excluded = excluded;
            this.include = include;
        }

        private static final List<String> CLASSES = List.of("diff-added", "diff-removed", "diff-changed",
                "diff-same");

        @Override
        protected void updateItem(DiffNode node, boolean empty) {
            super.updateItem(node, empty);
            getStyleClass().removeAll(CLASSES);
            if (empty || node == null) {
                setText(null);
                setGraphic(null);
                setTooltip(null);
                return;
            }
            getStyleClass().add(styleOf(node.change()));
            if (node.object() != null) {
                var d = node.object();
                var icon = deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(d.kind()));
                if (d.change() == Change.SAME) {
                    setGraphic(icon);
                } else {
                    CheckBox box = A11y.name(new CheckBox(), I18n.t("features.compare.include") + " " + d.name());
                    box.setSelected(!excluded.contains(d.key()));
                    box.setOnAction(e -> include.accept(d, box.isSelected()));
                    setGraphic(new HBox(4, box, icon));
                }
                setText(symbol(d.change()) + " " + d.name());
                setTooltip(null);
            } else if (node.text() != null) {
                setGraphic(null);
                setText("! " + node.text());
                setTooltip(new javafx.scene.control.Tooltip(node.text()));
            } else if (node.item() == null) {
                TableDifference t = node.table();
                String count = t.items().isEmpty() ? "" : "  (" + t.items().size() + ")";
                setGraphic(deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.TABLE)));
                setText(symbol(t.change()) + " " + t.name() + count);
                setTooltip(null);
            } else {
                ItemDifference d = node.item();
                setGraphic(itemIcon(d.type()));
                setText(symbol(d.change()) + " " + d.name() + "   " + detail(d));
                setTooltip(new javafx.scene.control.Tooltip(I18n.t("features.compare.itemTooltip", d.source(),
                        d.target())));
            }
        }

        private static String detail(ItemDifference d) {
            return switch (d.change()) {
                case ADDED -> d.source();
                case REMOVED -> d.target();
                default -> d.target() + "  ⇒  " + d.source();
            };
        }
    }

    static String symbol(Change change) {
        return switch (change) {
            case ADDED -> "+";
            case REMOVED -> "−";
            case CHANGED -> "~";
            case SAME -> "=";
        };
    }

    static String styleOf(Change change) {
        return switch (change) {
            case ADDED -> "diff-added";
            case REMOVED -> "diff-removed";
            case CHANGED -> "diff-changed";
            case SAME -> "diff-same";
        };
    }

    private static javafx.scene.Node itemIcon(ItemType type) {
        return switch (type) {
            case COLUMN -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.COLUMN));
            case PRIMARY_KEY -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.PRIMARY_KEY));
            case INDEX -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.INDEX));
            case FOREIGN_KEY -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.FOREIGN_KEY));
            case COMMENT -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icon.EDIT);
            case STRUCTURE -> deer.client.app.ui.Icons.get(deer.client.app.ui.Icons.forKind(MetaKind.TABLE));
        };
    }

    /** La scelta di connessione e schema di un lato del confronto. */
    private final class Side {
        final String title;
        final ComboBox<ConnectionProfile> profile = new ComboBox<>();
        final ComboBox<SchemaRef> schema = new ComboBox<>();
        final Button refresh = deer.client.app.ui.Icons.only(new Button(), deer.client.app.ui.Icon.REFRESH,
                I18n.t("features.compare.refreshSchemas"));
        final Label status = new Label();
        String wantedSchema;
        SchemaRef currentSchema = new SchemaRef(null, null);

        Side(String title) {
            this.title = title;
            profile.setPromptText(I18n.t("features.compare.chooseConnection"));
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
            schema.setPromptText(I18n.t("features.compare.chooseSchema"));
            schema.setConverter(new StringConverter<>() {
                @Override
                public String toString(SchemaRef s) {
                    return s == null ? "" : s.label();
                }

                @Override
                public SchemaRef fromString(String s) {
                    return null;
                }
            });
            profile.setPrefWidth(240);
            schema.setPrefWidth(200);
            status.getStyleClass().add("muted");
            refresh.setDisable(true);
            refresh.setOnAction(e -> refreshSchemas());
            profile.valueProperty().addListener((o, a, b) -> {
                if (b != null) {
                    loadSchemas(b, null);
                } else {
                    schema.getItems().clear();
                    schema.setValue(null);
                    refresh.setDisable(true);
                    status.setText("");
                }
            });
        }

        void addTo(GridPane grid, int row) {
            Label label = new Label(title);
            label.getStyleClass().add("feature-subtitle");
            grid.addRow(row, label, profile, schema, refresh, status);
        }

        void select(ConnectionProfile p, String schemaName) {
            wantedSchema = schemaName;
            if (p.equals(profile.getValue())) {
                if (!refresh.isDisabled()) {
                    pick(schema.getValue());
                }
            } else {
                profile.setValue(p);
            }
        }

        /**
         * Mette nell'elenco le connessioni come sono salvate adesso. Vero se quella scelta non c'è più, o se
         * porta altrove: allora si toglie, o si rileggono i suoi schemi. Una connessione mai salvata resta.
         */
        boolean moved() {
            ConnectionProfile chosen = profile.getValue();
            if (chosen == null || !profile.getItems().contains(chosen)) {
                return false;
            }
            Optional<ConnectionProfile> now = app.connections().byId(chosen.id());
            if (now.filter(p -> ScriptDestination.samePlace(chosen, p)).isPresent()) {
                return false;
            }
            wantedSchema = schema.getValue() == null ? null : schema.getValue().schema();
            profile.getItems().setAll(app.sqlConnections());
            profile.setValue(now.orElse(null));
            return true;
        }

        /** Rilegge gli schemi dal database, come «Aggiorna» sulla connessione, e tiene quello scelto. */
        void refreshSchemas() {
            ConnectionProfile p = profile.getValue();
            if (p != null) {
                app.sessions().metadataCache(p.id()).invalidate();
                loadSchemas(p, schema.getValue());
            }
        }

        private void loadSchemas(ConnectionProfile p, SchemaRef keep) {
            schema.getItems().clear();
            schema.setValue(null);
            refresh.setDisable(true);
            status.setText(I18n.t("features.compare.reading"));
            record Loaded(List<SchemaRef> refs, SchemaRef current) {}
            Fx.on(metadata(p).thenCompose(md -> schemas(app.sessions().metadataCache(p.id()), md)
                    .thenCombine(current(md), Loaded::new)), loaded -> {
                if (!p.equals(profile.getValue())) {
                    return;
                }
                refresh.setDisable(false);
                status.setText("");
                currentSchema = loaded.current();
                schema.getItems().setAll(loaded.refs());
                pick(keep);
            }, e -> {
                if (p.equals(profile.getValue())) {
                    refresh.setDisable(false);
                    status.setText(Fx.message(e));
                }
            });
        }

        /** Sceglie lo schema chiesto, una volta sola; altrimenti {@code keep}, se c'è ancora, o quello da proporre. */
        private void pick(SchemaRef keep) {
            List<SchemaRef> refs = schema.getItems();
            boolean kept = keep != null && refs.contains(keep)
                    && refs.stream().noneMatch(r -> Objects.equals(wantedSchema, r.schema()) && wantedSchema != null);
            schema.setValue(kept ? keep : choose(refs, wantedSchema, currentSchema));
            wantedSchema = null;
        }
    }
}

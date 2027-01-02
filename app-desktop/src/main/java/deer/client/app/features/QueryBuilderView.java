package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.grid.ReferenceQueries;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.WholeButtons;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.builder.CatalogNames;
import deer.client.sqltools.builder.QueryDialect;
import deer.client.sqltools.builder.QueryModel;
import deer.client.sqltools.builder.QueryModel.Aggregate;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import deer.client.sqltools.builder.QueryParser;
import deer.client.sqltools.builder.QuerySql;
import deer.client.sqltools.builder.UnionParts;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.Dragboard;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Line;
import javafx.util.StringConverter;

/**
 * Il costruttore visuale di query di una connessione. Le tabelle si
 * trascinano dall'elenco a sinistra (o dal navigator) sul disegno; i join
 * nascono da soli dalle chiavi esterne tra le tabelle del disegno e si
 * aggiungono trascinando una colonna su una colonna di un'altra tabella; un
 * clic destro sulla linea ne cambia il tipo o la toglie. Si spuntano le
 * colonne, e sotto si scelgono aggregazioni ed etichette, condizioni,
 * ordinamento, {@code DISTINCT} e limite. L'SQL si scrive mentre si disegna,
 * con le virgolette, le stringhe e il limite del dialetto del database
 * ({@link QuerySql}), e «Apri nell'editor» lo porta in un editor SQL.
 *
 * <p>«Da SQL…» fa il contrario con {@link QueryParser}: una {@code SELECT}
 * semplice torna nel disegno; una che il costruttore non sa disegnare si
 * mostra in sola lettura, con il motivo.
 */
public final class QueryBuilderView extends BorderPane {
    /** Il formato del trascinamento di una tabella: {@code connessione \t catalogo \t schema \t nome}. */
    public static final DataFormat TABLE_FORMAT = dataFormat("application/x-deer-table");
    private static final DataFormat COLUMN_FORMAT = dataFormat("application/x-deer-query-column");
    private static final double NODE_WIDTH = 190;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final QueryDialect dialect;
    private final SqlFlavor flavor;
    private final Consumer<String> openInEditor;

    private QueryModel model = QueryModel.empty();
    private final Map<String, TableInfo> infos = new HashMap<>();
    private final Map<String, TableBox> boxes = new LinkedHashMap<>();
    private final Pane canvas = new Pane();
    private final Group lines = new Group();
    private final TextField filter = new TextField();
    private final ListView<MetaNode> tableList = new ListView<>();
    private final javafx.collections.ObservableList<MetaNode> allTables = FXCollections.observableArrayList();
    private final TextArea sql = FeatureSupport.codeArea();
    private final Label message = new Label();
    private final VBox columnRows = new VBox(4);
    private final VBox conditionRows = new VBox(4);
    private final VBox orderRows = new VBox(4);
    private final CheckBox distinct = new CheckBox("DISTINCT");
    private final Spinner<Integer> limit = new Spinner<>(0, Integer.MAX_VALUE, 0, 10);
    private boolean readOnlyText;
    private boolean updating;

    /**
     * @param openInEditor riceve l'SQL da aprire in un editor della connessione
     */
    public QueryBuilderView(AppContext app, ConnectionProfile profile, Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.plugin = app.plugins().byId(profile.driverId()).orElseThrow(() -> new IllegalStateException(
                I18n.t("builder.noPlugin", profile.driverId())));
        this.dialect = QueryDialect.of(plugin::quoteIdentifier, plugin::stringLiteral, plugin::limitRows);
        this.flavor = plugin.flavor();
        this.openInEditor = openInEditor;
        build();
        loadTables();
    }

    /** Il costruttore dentro una scheda chiudibile. */
    public Tab asTab() {
        Tab tab = new Tab(I18n.t("builder.title") + " · " + profile.name(), this);
        tab.setGraphic(Icons.get(Icon.TABLE));
        return tab;
    }

    /** Il modello disegnato. */
    public QueryModel model() {
        return model;
    }

    /** L'SQL mostrato. */
    public String sql() {
        return sql.getText();
    }

    /** Il messaggio sotto l'SQL (per esempio perché una query non si riapre). */
    public String message() {
        return message.getText();
    }

    // ------------------------------------------------------------------ costruzione

    private void build() {
        getStyleClass().add("query-builder");
        filter.setPromptText(I18n.t("builder.filter"));
        FilteredList<MetaNode> filtered = new FilteredList<>(allTables, n -> true);
        filter.textProperty().addListener((o, a, b) -> filtered.setPredicate(n -> b == null || b.isBlank()
                || n.qualifiedName().toLowerCase(Locale.ROOT).contains(b.strip().toLowerCase(Locale.ROOT))));
        tableList.setItems(filtered);
        tableList.setCellFactory(l -> new ListCell<>() {
            {
                setOnDragDetected(e -> {
                    if (getItem() != null) {
                        Dragboard db = startDragAndDrop(TransferMode.COPY);
                        ClipboardContent c = new ClipboardContent();
                        c.put(TABLE_FORMAT, encode(profile, getItem()));
                        c.putString(getItem().qualifiedName());
                        db.setContent(c);
                        e.consume();
                    }
                });
            }

            @Override
            protected void updateItem(MetaNode item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.qualifiedName());
                setGraphic(empty || item == null ? null : Icons.get(Icons.forKind(item.kind())));
            }
        });
        tableList.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && tableList.getSelectionModel().getSelectedItem() != null) {
                addTable(tableList.getSelectionModel().getSelectedItem(), null);
            }
        });
        tableList.setTooltip(new Tooltip(I18n.t("builder.dragHint")));
        javafx.scene.control.MenuItem edit = new javafx.scene.control.MenuItem(I18n.t("builder.openView"));
        javafx.scene.control.ContextMenu viewMenu = new javafx.scene.control.ContextMenu(edit);
        tableList.setContextMenu(viewMenu);
        viewMenu.setOnShowing(e -> {
            MetaNode chosen = tableList.getSelectionModel().getSelectedItem();
            edit.setDisable(chosen == null || chosen.kind() != MetaKind.VIEW);
        });
        edit.setOnAction(e -> openView(tableList.getSelectionModel().getSelectedItem()));
        Label tablesTitle = new Label(I18n.t("builder.tables"));
        tablesTitle.getStyleClass().add("feature-subtitle");
        tablesTitle.setWrapText(true);
        VBox left = new VBox(6, tablesTitle, filter, tableList);
        left.setPadding(new Insets(6));
        VBox.setVgrow(tableList, Priority.ALWAYS);

        canvas.getStyleClass().add("query-builder-canvas");
        canvas.getChildren().add(lines);
        canvas.setMinSize(600, 400);
        canvas.setOnDragOver(e -> {
            if (e.getDragboard().hasContent(TABLE_FORMAT)) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        canvas.setOnDragDropped(e -> {
            Object raw = e.getDragboard().getContent(TABLE_FORMAT);
            boolean ok = false;
            if (raw instanceof String s) {
                Optional<MetaNode> node = decode(profile, s);
                if (node.isPresent()) {
                    addTable(node.get(), new Point2D(e.getX(), e.getY()));
                    ok = true;
                } else {
                    message.setText(I18n.t("builder.otherConnection"));
                }
            }
            e.setDropCompleted(ok);
            e.consume();
        });
        Label empty = new Label(I18n.t("builder.emptyCanvas"));
        empty.getStyleClass().add("muted");
        empty.relocate(20, 20);
        empty.visibleProperty().bind(javafx.beans.binding.Bindings.size(canvas.getChildren()).lessThan(3));
        canvas.getChildren().add(empty);
        ScrollPane canvasScroll = new ScrollPane(canvas);
        canvasScroll.setFitToWidth(true);
        canvasScroll.setFitToHeight(true);

        distinct.selectedProperty().addListener((o, a, b) -> {
            if (!updating) {
                setModel(model.withDistinct(b));
            }
        });
        limit.setEditable(true);
        limit.setPrefWidth(110);
        limit.valueProperty().addListener((o, a, b) -> {
            if (!updating && b != null) {
                setModel(model.withLimit(b));
            }
        });
        Button addCondition = FeatureSupport.button(I18n.t("builder.addCondition"), null, this::addCondition);
        Button addOrder = FeatureSupport.button(I18n.t("builder.addOrder"), null, this::addOrder);
        TabPane parts = new TabPane(
                tab(I18n.t("builder.columns"), new VBox(6, columnRows)),
                tab(I18n.t("builder.conditions"), new VBox(6, conditionRows, addCondition)),
                tab(I18n.t("builder.order"), new VBox(6, orderRows, addOrder,
                        new HBox(8, distinct, new Label(I18n.t("builder.limit")), limit))));
        parts.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        Button open = Icons.with(FeatureSupport.button(I18n.t("features.designer.openInEditor"), null, () -> {
            if (!sql.getText().isBlank()) {
                openInEditor.accept(sql.getText());
            }
        }), Icon.EXTERNAL);
        Button fromSql = FeatureSupport.button(I18n.t("builder.fromSql"), I18n.t("builder.fromSqlTip"),
                this::askSql);
        Button copy = Icons.with(FeatureSupport.button(I18n.t("features.copy"), null,
                () -> FeatureSupport.copy(sql.getText())), Icon.COPY);
        Button clear = FeatureSupport.button(I18n.t("builder.clear"), null, this::clear);
        Button view = FeatureSupport.button(I18n.t("builder.view"), null, this::askView);
        Button change = FeatureSupport.button(I18n.t("builder.change"), null, this::askChange);
        javafx.scene.control.MenuButton unions = new javafx.scene.control.MenuButton("UNION");
        for (String operator : List.of("UNION", "UNION ALL")) {
            javafx.scene.control.MenuItem item = new javafx.scene.control.MenuItem(operator);
            item.setOnAction(e -> addPart(operator));
            unions.getItems().add(item);
        }
        javafx.scene.control.MenuItem drop = new javafx.scene.control.MenuItem(I18n.t("builder.removePart"));
        drop.setOnAction(e -> removePart());
        unions.getItems().add(drop);
        partChoice.setAccessibleText("UNION");
        partChoice.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> showPart(b.intValue()));
        showUnion();
        Label sqlTitle = new Label("SQL");
        sqlTitle.getStyleClass().add("feature-subtitle");
        FlowPane sqlButtons = WholeButtons.row(fromSql, clear, copy, unions, view, change, open);
        sqlButtons.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(sqlButtons, Priority.ALWAYS);
        WholeButtons.keep(List.of(sqlTitle));
        HBox sqlBar = new HBox(8, sqlTitle, partChoice, sqlButtons);
        sqlBar.setAlignment(Pos.CENTER_LEFT);
        sqlBar.getStyleClass().add("feature-toolbar");
        sqlBar.setPadding(new Insets(4, 6, 4, 6));
        message.setWrapText(true);
        message.getStyleClass().add("muted");
        VBox sqlBox = new VBox(4, sqlBar, sql, message);
        VBox.setVgrow(sql, Priority.ALWAYS);
        SplitPane bottom = new SplitPane(parts, sqlBox);
        bottom.setDividerPositions(0.55);
        SplitPane center = new SplitPane(canvasScroll, bottom);
        center.setOrientation(Orientation.VERTICAL);
        center.setDividerPositions(0.55);
        SplitPane main = new SplitPane(left, center);
        main.setDividerPositions(0.2);
        keepProportions(main);
        keepProportions(bottom);
        setCenter(main);
        refresh();
    }

    /**
     * Le due parti restano in proporzione quando la larghezza cambia, per
     * esempio aprendo il pannello AI: da sola la divisione toglie pixel a una e
     * può ridurla a una striscia.
     */
    private static void keepProportions(SplitPane split) {
        split.widthProperty().addListener((o, before, now) -> {
            if (before.doubleValue() > 0) {
                double position = split.getDividerPositions()[0];
                Platform.runLater(() -> split.setDividerPositions(position));
            }
        });
    }

    private static Tab tab(String title, VBox content) {
        content.setPadding(new Insets(6));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return new Tab(title, scroll);
    }

    private void loadTables() {
        Fx.on(metadata().thenCompose(md -> md.search("*", Set.of(MetaKind.TABLE, MetaKind.VIEW), 0)), nodes -> {
            allTables.setAll(nodes.stream().filter(n -> n.kind() == MetaKind.TABLE || n.kind() == MetaKind.VIEW)
                    .toList());
        }, e -> message.setText(Fx.message(e)));
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    // ------------------------------------------------------------------ tabelle

    /**
     * Aggiunge una tabella al disegno: ne legge colonne e chiavi esterne e
     * collega con un join le tabelle del disegno che si puntano.
     *
     * @param at dove metterla, o {@code null} per la prima posizione libera
     * @return quando la tabella è nel disegno
     */
    public CompletableFuture<Void> addTable(MetaNode node, Point2D at) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Fx.on(metadata().thenCompose(md -> md.tableInfo(node)), info -> {
            String alias = model.freeAlias(node.name());
            infos.put(alias, info);
            Table table = new Table(alias, node.schema(), node.name(),
                    info.columns().stream().map(c -> c.name()).toList());
            List<Join> joins = new ArrayList<>(model.joins());
            joins.addAll(foreignKeyJoins(alias, info));
            Point2D p = at != null ? at : new Point2D(20 + (boxes.size() % 4) * (NODE_WIDTH + 50),
                    20 + (boxes.size() / 4) * 260.0);
            readOnlyText = false;
            boxes.put(alias, new TableBox(table, p));
            setModel(model.withTable(table).withJoins(joins));
            done.complete(null);
        }, e -> {
            Fx.error(I18n.t("builder.title"), e);
            done.completeExceptionally(e);
        });
        return done;
    }

    /** I join della tabella nuova con quelle del disegno, dalle chiavi esterne nei due versi. */
    private List<Join> foreignKeyJoins(String alias, TableInfo info) {
        List<Join> out = new ArrayList<>();
        for (Table t : model.tables()) {
            TableInfo other = infos.get(t.alias());
            if (other == null) {
                continue;
            }
            for (ForeignKeyDef fk : info.foreignKeys()) {
                if (fk.refTable().equalsIgnoreCase(t.name()) && fk.target(info.table()).samePlace(other.table())) {
                    out.addAll(keyJoins(fk, alias, t.alias()));
                    break;
                }
            }
            for (ForeignKeyDef fk : other.foreignKeys()) {
                if (fk.refTable().equalsIgnoreCase(info.table().name())
                        && fk.target(other.table()).samePlace(info.table())
                        && out.stream().noneMatch(j -> j.touches(t.alias()))) {
                    out.addAll(keyJoins(fk, t.alias(), alias));
                    break;
                }
            }
        }
        return out;
    }

    /**
     * Il join di una chiave esterna. La colonna puntata sta a sinistra: SQLite confronta con la collazione di
     * quella, la stessa con cui controlla la chiave.
     */
    static List<Join> keyJoins(ForeignKeyDef fk, String from, String target) {
        List<Join> out = new ArrayList<>();
        for (int i = 0; i < Math.min(fk.columns().size(), fk.refColumns().size()); i++) {
            out.add(new Join(JoinType.INNER, target, fk.refColumns().get(i), from, fk.columns().get(i)));
        }
        return out;
    }

    private void removeTable(String alias) {
        TableBox box = boxes.remove(alias);
        if (box != null) {
            canvas.getChildren().remove(box);
        }
        infos.remove(alias);
        setModel(model.withoutTable(alias));
    }

    private void clear() {
        union = null;
        showUnion();
        clearDrawing();
    }

    private void clearDrawing() {
        for (TableBox b : boxes.values()) {
            canvas.getChildren().remove(b);
        }
        boxes.clear();
        infos.clear();
        readOnlyText = false;
        message.setText("");
        setModel(QueryModel.empty());
    }

    // ------------------------------------------------------------------ modello

    /** Cambia il modello e aggiorna disegno, pannelli e SQL. */
    public void setModel(QueryModel next) {
        model = next;
        refresh();
    }

    private void refresh() {
        updating = true;
        try {
            distinct.setSelected(model.distinct());
            limit.getValueFactory().setValue(Math.max(0, model.limit()));
            for (TableBox b : boxes.values()) {
                b.sync();
            }
            drawJoins();
            fillColumns();
            fillConditions();
            fillOrder();
            updateSql();
        } finally {
            updating = false;
        }
    }

    private void updateSql() {
        if (!readOnlyText) {
            sql.setEditable(false);
            String drawn = QuerySql.generate(model.withConditions(QueryModel.without(model.conditions(),
                    this::waitsForValue)), dialect, this::textColumn);
            sql.setText(union == null ? drawn : unionWith(drawn).join());
        }
    }

    private Optional<ColumnDef> column(Condition c) {
        TableInfo info = infos.get(c.alias());
        return info == null ? Optional.empty() : info.column(c.column());
    }

    private static boolean numeric(Aggregate a) {
        return a != Aggregate.NONE && a != Aggregate.MIN && a != Aggregate.MAX;
    }

    private boolean textColumn(Condition c) {
        return !numeric(c.aggregate()) && column(c).map(ReferenceQueries::isText).orElse(false);
    }

    private boolean waitsForValue(Condition c) {
        if (numeric(c.aggregate())) {
            return !c.operator().unary() && !c.expression() && c.value().isBlank();
        }
        return column(c).map(col -> waitsForValue(c, col)).orElse(false);
    }

    /**
     * Vero se la condizione non ha ancora un valore e la colonna non è di testo:
     * scritta come {@code = ''} il server la rifiuterebbe. Su una colonna di testo
     * la stringa vuota è un valore.
     */
    static boolean waitsForValue(Condition c, ColumnDef column) {
        return !c.operator().unary() && !c.expression() && c.value().isBlank() && !ReferenceQueries.isText(column);
    }

    private void drawJoins() {
        lines.getChildren().clear();
        for (Join j : model.joins()) {
            TableBox a = boxes.get(j.leftAlias());
            TableBox b = boxes.get(j.rightAlias());
            if (a == null || b == null) {
                continue;
            }
            Point2D pa = a.anchor(j.leftColumn(), b);
            Point2D pb = b.anchor(j.rightColumn(), a);
            Line line = new Line(pa.getX(), pa.getY(), pb.getX(), pb.getY());
            line.getStyleClass().addAll("query-join", "query-join-" + j.type().name().toLowerCase(Locale.ROOT));
            line.setStrokeWidth(2);
            Line hit = new Line(pa.getX(), pa.getY(), pb.getX(), pb.getY());
            hit.setStrokeWidth(10);
            hit.setOpacity(0);
            Label label = new Label(j.type().sql().replace(" JOIN", "").replace(" OUTER", ""));
            label.getStyleClass().add("query-join-label");
            label.relocate((pa.getX() + pb.getX()) / 2 - 18, (pa.getY() + pb.getY()) / 2 - 10);
            Tooltip.install(hit, new Tooltip(j.leftAlias() + "." + j.leftColumn() + " = " + j.rightAlias() + "."
                    + j.rightColumn()));
            ContextMenu menu = new ContextMenu();
            for (JoinType t : JoinType.values()) {
                MenuItem item = new MenuItem(t.sql());
                item.setOnAction(e -> setModel(model.withJoinType(j, t)));
                menu.getItems().add(item);
            }
            MenuItem remove = new MenuItem(I18n.t("builder.removeJoin"));
            remove.setOnAction(e -> setModel(model.withJoins(model.joins().stream().filter(x -> !x.equals(j))
                    .toList())));
            menu.getItems().add(remove);
            for (Node n : List.of(hit, label)) {
                n.setOnContextMenuRequested(e -> menu.show(n, e.getScreenX(), e.getScreenY()));
                n.setOnMouseClicked(e -> menu.show(n, e.getScreenX(), e.getScreenY()));
            }
            lines.getChildren().addAll(line, hit, label);
        }
        lines.toFront();
    }

    // ------------------------------------------------------------------ pannelli

    private void fillColumns() {
        columnRows.getChildren().clear();
        if (model.columns().isEmpty()) {
            columnRows.getChildren().add(muted(I18n.t("builder.allColumns")));
        }
        List<Column> cols = model.columns();
        for (int i = 0; i < cols.size(); i++) {
            int index = i;
            Column c = cols.get(i);
            Label name = new Label(c.aggregate() == Aggregate.COUNT_ROWS ? "*" : c.alias() + "." + c.column());
            name.setMinWidth(160);
            ComboBox<Aggregate> agg = aggregateChoice(c.aggregate());
            agg.valueProperty().addListener((o, a, b) -> replaceColumn(index,
                    new Column(c.alias(), c.column(), b, c.label())));
            TextField label = new TextField(c.label());
            label.setPromptText(I18n.t("builder.label"));
            label.setPrefColumnCount(10);
            label.setOnAction(e -> replaceColumn(index, new Column(c.alias(), c.column(), c.aggregate(),
                    label.getText())));
            label.focusedProperty().addListener((o, a, b) -> {
                if (!b && !label.getText().equals(c.label())) {
                    replaceColumn(index, new Column(c.alias(), c.column(), c.aggregate(), label.getText()));
                }
            });
            Button up = small("↑", () -> moveColumn(index, -1));
            Button down = small("↓", () -> moveColumn(index, 1));
            Button remove = small("−", () -> {
                List<Column> list = new ArrayList<>(model.columns());
                list.remove(index);
                setModel(model.withColumns(list));
            });
            HBox row = new HBox(6, name, agg, label, up, down, remove);
            row.setAlignment(Pos.CENTER_LEFT);
            columnRows.getChildren().add(row);
        }
        Button count = small(I18n.t("builder.addCount"), () -> {
            if (!model.tables().isEmpty()) {
                List<Column> list = new ArrayList<>(model.columns());
                list.add(new Column(model.tables().getFirst().alias(), "*", Aggregate.COUNT_ROWS, "n"));
                setModel(model.withColumns(list));
            }
        });
        columnRows.getChildren().add(count);
    }

    private void replaceColumn(int index, Column c) {
        if (updating) {
            return;
        }
        List<Column> list = new ArrayList<>(model.columns());
        list.set(index, c);
        setModel(model.withColumns(list));
    }

    private void moveColumn(int index, int step) {
        int to = index + step;
        if (to < 0 || to >= model.columns().size()) {
            return;
        }
        List<Column> list = new ArrayList<>(model.columns());
        list.add(to, list.remove(index));
        setModel(model.withColumns(list));
    }

    private void fillConditions() {
        conditionRows.getChildren().clear();
        List<Condition> list = model.conditions();
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            Condition c = list.get(i);
            ComboBox<ColumnName> column = columnChoice(new ColumnName(c.alias(), c.column(),
                    c.aggregate() == Aggregate.COUNT_ROWS));
            ComboBox<Aggregate> aggregate = aggregateChoice(c.aggregate());
            aggregate.setAccessibleText(I18n.t("builder.having"));
            aggregate.setTooltip(new Tooltip(I18n.t("builder.having")));
            ComboBox<String> link = new ComboBox<>(FXCollections.observableArrayList("AND", "OR"));
            link.setValue(c.or() ? "OR" : "AND");
            link.setAccessibleText(I18n.t("builder.link"));
            // La prima di ogni clausola non si lega a niente.
            boolean having = c.aggregate() != Aggregate.NONE;
            boolean leading = list.subList(0, i).stream()
                    .noneMatch(x -> (x.aggregate() != Aggregate.NONE) == having);
            Node head = leading ? new Label(having ? "HAVING" : "WHERE") : link;
            ComboBox<Integer> open = parentheses("(", c.open(), I18n.t("builder.openParenthesis"));
            ComboBox<Integer> close = parentheses(")", c.close(), I18n.t("builder.closeParenthesis"));
            ComboBox<Operator> op = new ComboBox<>(FXCollections.observableArrayList(Operator.values()));
            op.setConverter(new StringConverter<>() {
                @Override
                public String toString(Operator o) {
                    return o == null ? "" : o.sql();
                }

                @Override
                public Operator fromString(String s) {
                    return null;
                }
            });
            op.setValue(c.operator());
            TextField value = new TextField(c.value());
            value.setPromptText(I18n.t("builder.value"));
            value.setDisable(c.operator().unary());
            CheckBox expr = new CheckBox(I18n.t("builder.expression"));
            expr.setSelected(c.expression());
            expr.setTooltip(new Tooltip(I18n.t("builder.expressionTip")));
            CheckBox not = new CheckBox("NOT");
            not.setSelected(c.not() >= 0);
            not.setTooltip(new Tooltip(I18n.t("builder.notTip")));
            Runnable save = () -> {
                ColumnName selected = column.getValue();
                if (updating || selected == null) {
                    return;
                }
                List<Condition> next = new ArrayList<>(model.conditions());
                Aggregate function = selected.countRows() ? Aggregate.COUNT_ROWS
                        : aggregate.getValue() == Aggregate.COUNT_ROWS ? Aggregate.COUNT : aggregate.getValue();
                next.set(index, new Condition(selected.alias(), selected.column(), op.getValue(), value.getText(),
                        expr.isSelected() || op.getValue() == Operator.EXISTS
                                || op.getValue() == Operator.NOT_EXISTS, function, "OR".equals(link.getValue()), open.getValue(),
                        close.getValue(), !not.isSelected() ? -1 : Math.max(0, model.conditions().get(index).not())));
                setModel(model.withConditions(next));
            };
            column.valueProperty().addListener((o, a, b) -> save.run());
            op.valueProperty().addListener((o, a, b) -> save.run());
            expr.selectedProperty().addListener((o, a, b) -> save.run());
            aggregate.valueProperty().addListener((o, a, b) -> save.run());
            link.valueProperty().addListener((o, a, b) -> save.run());
            not.selectedProperty().addListener((o, a, b) -> save.run());
            open.valueProperty().addListener((o, a, b) -> save.run());
            close.valueProperty().addListener((o, a, b) -> save.run());
            Label noValue = muted(I18n.t("builder.noValue"));
            noValue.setVisible(waitsForValue(c));
            noValue.managedProperty().bind(noValue.visibleProperty());
            // L'SQL segue il testo mentre si scrive: le righe non si rifanno, il cursore resta.
            value.textProperty().addListener((o, a, b) -> {
                if (updating) {
                    return;
                }
                List<Condition> next = new ArrayList<>(model.conditions());
                Condition old = next.get(index);
                Condition typed = old.withValue(b, old.expression());
                next.set(index, typed);
                model = model.withConditions(next);
                noValue.setVisible(waitsForValue(typed));
                updateSql();
            });
            Button remove = small("−", () -> {
                Condition gone = model.conditions().get(index);
                setModel(model.withConditions(QueryModel.without(model.conditions(), x -> x == gone)));
            });
            Button subquery = small(I18n.t("builder.subquery"), () -> drawSubquery(index));
            subquery.setDisable(c.operator().unary());
            FlowPane row = WholeButtons.row(head, not, open, aggregate, column, op, value, expr, subquery, close,
                    remove);
            conditionRows.getChildren().addAll(row, noValue);
        }
    }

    /** La sottoquery di una condizione, disegnata in un costruttore suo; con OK il suo testo torna nel valore. */
    private void drawSubquery(int index) {
        Condition c = model.conditions().get(index);
        String text = c.value().strip();
        if (text.startsWith("(") && text.endsWith(")")) {
            text = text.substring(1, text.length() - 1).strip();
        }
        QueryBuilderView inner = new QueryBuilderView(app, profile, openInEditor);
        inner.allTables.setAll(allTables);
        if (text.regionMatches(true, 0, "SELECT", 0, 6)) {
            inner.loadSql(text);
        }
        var dialog = new javafx.scene.control.Dialog<javafx.scene.control.ButtonType>();
        FeatureSupport.style(dialog);
        dialog.setTitle(I18n.t("builder.subquery"));
        inner.setPrefSize(1000, 650);
        dialog.getDialogPane().setContent(inner);
        dialog.setResizable(true);
        dialog.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(null) != javafx.scene.control.ButtonType.OK || inner.sql().isBlank()) {
            return;
        }
        String drawn = inner.sql().strip().replaceFirst(";$", "");
        boolean bare = c.operator() == Operator.IN || c.operator() == Operator.NOT_IN
                || c.operator() == Operator.EXISTS || c.operator() == Operator.NOT_EXISTS;
        List<Condition> next = new ArrayList<>(model.conditions());
        next.set(index, c.withValue(bare ? drawn : "(" + drawn + ")", true));
        setModel(model.withConditions(next));
    }

    private static ComboBox<Integer> parentheses(String symbol, int value, String name) {
        ComboBox<Integer> box = new ComboBox<>(FXCollections.observableArrayList(0, 1, 2, 3));
        if (value > 3) {
            box.getItems().add(value);
        }
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer n) {
                return n == null || n == 0 ? "" : symbol.repeat(n);
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        box.setValue(value);
        box.setAccessibleText(name);
        box.setTooltip(new Tooltip(name));
        box.setPrefWidth(70);
        return box;
    }

    // ------------------------------------------------------------------ vista e modifiche

    private void askView() {
        if (sql.getText().isBlank()) {
            return;
        }
        javafx.scene.control.TextInputDialog d = new javafx.scene.control.TextInputDialog();
        d.initOwner(getScene() == null ? null : getScene().getWindow());
        d.setTitle(I18n.t("builder.view"));
        d.setHeaderText(I18n.t("builder.viewName"));
        if (editedView != null) {
            d.getEditor().setText(editedView.name());
        }
        String body = sql.getText();
        d.showAndWait().map(String::strip).filter(n -> !n.isEmpty()).ifPresent(
                name -> openInEditor.accept((editedView != null && name.equals(editedView.name())
                        ? plugin.replaceViewPrefix() + dialect.qualified(editedView.schema(), name)
                        : "CREATE VIEW " + dialect.qualified(null, name)) + " AS\n" + body));
    }

    private record Field(String column, boolean text, TextField value, CheckBox expression) {}

    private void askChange() {
        if (readOnlyText || model.tables().size() != 1) {
            message.setText(I18n.t("builder.changeOneTable"));
            return;
        }
        // Una condizione senza valore o sul totale, tolta in silenzio, allargherebbe le righe toccate.
        if (model.conditions().stream().anyMatch(c -> c.aggregate() != Aggregate.NONE || waitsForValue(c))) {
            message.setText(I18n.t("builder.changeIncomplete"));
            return;
        }
        QueryModel current = model;
        Table table = current.tables().getFirst();
        ComboBox<String> kind = new ComboBox<>(FXCollections.observableArrayList("INSERT", "UPDATE", "DELETE"));
        kind.setValue("UPDATE");
        kind.setAccessibleText(I18n.t("builder.change"));
        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(8);
        grid.setVgap(4);
        List<Field> fields = new ArrayList<>();
        for (String name : table.columnNames()) {
            TextField value = new TextField();
            value.setAccessibleText(name);
            CheckBox expression = new CheckBox(I18n.t("builder.expression"));
            grid.addRow(fields.size(), new Label(name), value, expression);
            fields.add(new Field(name, textColumn(new Condition(table.alias(), name, Operator.EQ, "", false)), value,
                    expression));
        }
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setPrefViewportHeight(260);
        scroll.setPrefViewportWidth(480);
        scroll.visibleProperty().bind(kind.valueProperty().isNotEqualTo("DELETE"));
        scroll.managedProperty().bind(scroll.visibleProperty());
        Label note = muted(I18n.t("builder.changeHint"));
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        d.initOwner(getScene() == null ? null : getScene().getWindow());
        d.setTitle(I18n.t("builder.change"));
        d.setResizable(true);
        d.getDialogPane().setContent(new VBox(8, kind, note, scroll));
        d.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        if (d.showAndWait().filter(b -> b == javafx.scene.control.ButtonType.OK).isEmpty()) {
            return;
        }
        List<QuerySql.Assignment> values = fields.stream().filter(f -> !f.value().getText().isEmpty())
                .map(f -> new QuerySql.Assignment(f.column(), f.value().getText(), f.expression().isSelected(),
                        f.text()))
                .toList();
        String type = kind.getValue();
        if (!type.equals("DELETE") && values.isEmpty()) {
            message.setText(I18n.t("builder.changeNoValues"));
            return;
        }
        if (type.equals("INSERT")) {
            confirmChange(QuerySql.insert(current, values, dialect), I18n.t("builder.changeInsert"));
            return;
        }
        String statement = type.equals("DELETE") ? QuerySql.delete(current, dialect, this::textColumn)
                : QuerySql.update(current, values, dialect, this::textColumn);
        String count = QuerySql.count(current, dialect, this::textColumn);
        Fx.on(metadata().thenCompose(md -> md.read((connection, plugin) -> {
            try (var st = connection.createStatement(); var rs = st.executeQuery(count)) {
                rs.next();
                return rs.getLong(1);
            }
        })), rows -> confirmChange(statement, I18n.t("builder.changeRows", rows)
                + (current.conditions().isEmpty() ? "\n" + I18n.t("builder.changeAll") : "")),
                e -> message.setText(Fx.message(e)));
    }

    /** Mostra righe e istruzione; la si apre nell'editor, dove valgono le conferme solite. */
    private void confirmChange(String statement, String rows) {
        TextArea area = new TextArea(statement);
        area.setEditable(false);
        area.setAccessibleText("SQL");
        area.setPrefRowCount(8);
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        d.initOwner(getScene() == null ? null : getScene().getWindow());
        d.setTitle(I18n.t("builder.change"));
        d.setHeaderText(rows);
        d.setResizable(true);
        d.getDialogPane().setContent(area);
        javafx.scene.control.ButtonType go = new javafx.scene.control.ButtonType(
                I18n.t("features.designer.openInEditor"), javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(go, javafx.scene.control.ButtonType.CANCEL);
        d.showAndWait().filter(b -> b == go).ifPresent(b -> openInEditor.accept(statement));
    }

    private void addCondition() {
        Optional<ColumnName> first = firstColumn();
        if (first.isEmpty()) {
            return;
        }
        ColumnName selected = first.get();
        List<Condition> next = new ArrayList<>(model.conditions());
        next.add(new Condition(selected.alias(), selected.column(), Operator.EQ, "", false));
        setModel(model.withConditions(next));
    }

    private void fillOrder() {
        orderRows.getChildren().clear();
        List<Order> list = model.orderBy();
        for (int i = 0; i < list.size(); i++) {
            int index = i;
            Order o = list.get(i);
            ComboBox<ColumnName> column = columnChoice(new ColumnName(o.alias(), o.column(),
                    o.aggregate() == Aggregate.COUNT_ROWS));
            ComboBox<Aggregate> agg = aggregateChoice(o.aggregate());
            CheckBox desc = new CheckBox("DESC");
            desc.setSelected(o.descending());
            Runnable save = () -> {
                ColumnName selected = column.getValue();
                if (updating || selected == null) {
                    return;
                }
                List<Order> next = new ArrayList<>(model.orderBy());
                if (selected.countRows()) {
                    next.set(index, new Order(o.alias(), o.column(), Aggregate.COUNT_ROWS, desc.isSelected()));
                } else {
                    Aggregate aggregate = agg.getValue() == Aggregate.COUNT_ROWS ? Aggregate.COUNT : agg.getValue();
                    next.set(index, new Order(selected.alias(), selected.column(), aggregate, desc.isSelected()));
                }
                setModel(model.withOrderBy(next));
            };
            column.valueProperty().addListener((x, a, b) -> save.run());
            agg.valueProperty().addListener((x, a, b) -> save.run());
            desc.selectedProperty().addListener((x, a, b) -> save.run());
            Button remove = small("−", () -> {
                List<Order> next = new ArrayList<>(model.orderBy());
                next.remove(index);
                setModel(model.withOrderBy(next));
            });
            HBox row = new HBox(6, column, agg, desc, remove);
            row.setAlignment(Pos.CENTER_LEFT);
            orderRows.getChildren().add(row);
        }
    }

    private void addOrder() {
        Optional<ColumnName> first = model.columns().stream().filter(c -> c.aggregate() != Aggregate.COUNT_ROWS)
                .map(c -> new ColumnName(c.alias(), c.column())).findFirst().or(this::firstColumn);
        if (first.isEmpty()) {
            return;
        }
        ColumnName selected = first.get();
        List<Order> next = new ArrayList<>(model.orderBy());
        next.add(new Order(selected.alias(), selected.column(), Aggregate.NONE, false));
        setModel(model.withOrderBy(next));
    }

    private record ColumnName(String alias, String column, boolean countRows) {
        ColumnName(String alias, String column) {
            this(alias, column, false);
        }
    }

    private Optional<ColumnName> firstColumn() {
        for (Table t : model.tables()) {
            if (!t.columnNames().isEmpty()) {
                return Optional.of(new ColumnName(t.alias(), t.columnNames().getFirst()));
            }
        }
        return Optional.empty();
    }

    /** Un elenco di tutte le colonne del disegno. Il testo mostrato non determina alias e colonna. */
    private ComboBox<ColumnName> columnChoice(ColumnName selected) {
        List<ColumnName> all = new ArrayList<>();
        for (Table t : model.tables()) {
            for (String c : t.columnNames()) {
                all.add(new ColumnName(t.alias(), c));
            }
        }
        if (!all.contains(selected)) {
            all.add(selected);
        }
        ComboBox<ColumnName> box = new ComboBox<>(FXCollections.observableArrayList(all));
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(ColumnName name) {
                if (name == null) {
                    return "";
                }
                if (name.countRows()) {
                    return "*";
                }
                if (name.alias().contains(".") || name.column().contains(".")) {
                    return dialect.quote(name.alias()) + "." + dialect.quote(name.column());
                }
                return name.alias() + "." + name.column();
            }

            @Override
            public ColumnName fromString(String text) {
                return null;
            }
        });
        box.setValue(selected);
        box.setPrefWidth(180);
        return box;
    }

    private static ComboBox<Aggregate> aggregateChoice(Aggregate selected) {
        ComboBox<Aggregate> box = new ComboBox<>(FXCollections.observableArrayList(Aggregate.values()));
        box.getItems().remove(Aggregate.COUNT_ROWS);
        box.setDisable(selected == Aggregate.COUNT_ROWS);
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(Aggregate a) {
                return a == null || a == Aggregate.NONE ? "—" : a == Aggregate.COUNT_DISTINCT ? "COUNT DISTINCT"
                        : a == Aggregate.COUNT_ROWS ? Aggregate.COUNT.name() : a.name();
            }

            @Override
            public Aggregate fromString(String s) {
                return null;
            }
        });
        box.setValue(selected);
        return box;
    }

    private static Button small(String text, Runnable action) {
        Button b = new Button(text);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        l.setWrapText(true);
        return l;
    }

    // ------------------------------------------------------------------ dall'SQL

    private void askSql() {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> d = new javafx.scene.control.Dialog<>();
        FeatureSupport.style(d);
        d.setTitle(I18n.t("builder.fromSql"));
        d.setHeaderText(I18n.t("builder.fromSqlHeader"));
        TextArea text = new TextArea();
        text.setPrefSize(600, 260);
        text.getStyleClass().add("feature-code");
        d.getDialogPane().setContent(text);
        d.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        d.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK).disableProperty().bind(
                javafx.beans.binding.Bindings.createBooleanBinding(() -> text.getText().isBlank(),
                        text.textProperty()));
        d.setOnShown(e -> javafx.application.Platform.runLater(text::requestFocus));
        d.showAndWait().filter(b -> b == javafx.scene.control.ButtonType.OK).ifPresent(b -> loadSql(text.getText()));
    }

    /**
     * Riapre una query nel disegno. Se il costruttore non la sa disegnare, la
     * mostra in sola lettura con il motivo.
     *
     * @return vero se la query è tornata nel disegno
     */
    public CompletableFuture<Boolean> loadSql(String text) {
        UnionParts parts = UnionParts.split(text, flavor);
        if (parts.queries().size() > 1) {
            // Il disegno si apre solo se ogni parte si disegna: il testo non perde nulla.
            for (String query : parts.queries()) {
                QueryParser.Result one = QueryParser.parse(query, flavor);
                if (one.model().isEmpty()) {
                    unsupported(text, one.problem(), one.detail());
                    return CompletableFuture.completedFuture(false);
                }
            }
            union = parts;
            part = 0;
            showUnion();
            return loadPart(parts.queries().getFirst());
        }
        union = null;
        showUnion();
        return loadPart(text);
    }

    private CompletableFuture<Boolean> loadPart(String text) {
        QueryParser.Result r = QueryParser.parse(text, flavor);
        if (r.model().isEmpty()) {
            unsupported(text, r.problem(), r.detail());
            return CompletableFuture.completedFuture(false);
        }
        QueryModel parsed = r.model().get();
        List<MetaNode> catalog = List.copyOf(allTables);
        if (parsed.tables().stream().allMatch(t -> catalogTable(t, catalog, null, flavor).isPresent())) {
            return load(text, parsed, catalog, null);
        }
        // Un nome che sta in più schemi: lo decide lo schema in cui la connessione cerca adesso.
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Fx.on(metadata().thenCompose(md -> md.read((connection, plugin) -> plugin.currentSchema(connection))),
                current -> load(text, parsed, catalog, current.orElse(null)).thenAccept(done::complete),
                e -> load(text, parsed, catalog, null).thenAccept(done::complete));
        return done;
    }

    private CompletableFuture<Boolean> load(String text, QueryModel parsed, List<MetaNode> catalog, String current) {
        List<MetaNode> nodes = new ArrayList<>();
        for (Table t : parsed.tables()) {
            Optional<MetaNode> node = catalogTable(t, catalog, current, flavor);
            if (node.isEmpty()) {
                unsupported(text, QueryParser.Problem.AMBIGUOUS_TABLE, t.name());
                return CompletableFuture.completedFuture(false);
            }
            nodes.add(node.get());
        }
        clearDrawing();
        List<CompletableFuture<TableInfo>> reads = new ArrayList<>();
        for (MetaNode node : nodes) {
            reads.add(metadata().thenCompose(md -> md.tableInfo(node)));
        }
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        Fx.on(CompletableFuture.allOf(reads.toArray(CompletableFuture<?>[]::new)), x -> {
            QueryModel m = parsed;
            for (int i = 0; i < parsed.tables().size(); i++) {
                Table t = parsed.tables().get(i);
                TableInfo info = reads.get(i).join();
                infos.put(t.alias(), info);
                Table filled = new Table(t.alias(), t.schema(), nodes.get(i).name(),
                        info.columns().stream().map(c -> c.name()).toList());
                m = m.replaceTable(filled);
                boxes.put(t.alias(), new TableBox(filled, new Point2D(20 + (i % 4) * (NODE_WIDTH + 50),
                        20 + (i / 4) * 260.0)));
            }
            Optional<QueryModel> resolved = CatalogNames.resolve(m, flavor);
            if (resolved.isEmpty()) {
                unsupported(text, QueryParser.Problem.OTHER, "");
                done.complete(false);
                return;
            }
            message.setText(I18n.t("builder.loaded"));
            QueryModel query = resolved.get();
            setModel(query.withConditions(query.conditions().stream()
                    .map(c -> textColumn(c) ? QueryParser.onTextColumn(c) : c).toList()));
            done.complete(true);
        }, e -> {
            readOnlyText = true;
            sql.setText(text.strip());
            message.setText(I18n.t("builder.unsupportedTables", Fx.message(e)));
            done.complete(false);
        });
        return done;
    }

    /** La query con più parti, {@code null} se è una sola; quella disegnata è {@link #part}. */
    private UnionParts union;
    private int part;
    private final ComboBox<String> partChoice = new ComboBox<>();

    private UnionParts unionWith(String drawn) {
        List<String> queries = new ArrayList<>(union.queries());
        queries.set(part, drawn);
        return new UnionParts(queries, union.operators());
    }

    private void showUnion() {
        boolean before = updating;
        updating = true;
        partChoice.getItems().clear();
        if (union != null) {
            for (int i = 0; i < union.queries().size(); i++) {
                partChoice.getItems().add((i + 1) + (i == 0 ? "" : " · " + union.operators().get(i - 1)));
            }
            partChoice.getSelectionModel().select(part);
        }
        partChoice.setVisible(union != null);
        partChoice.setManaged(union != null);
        updating = before;
    }

    /** Passa a un'altra parte, tenendo ciò che è disegnato in quella di adesso. */
    private void showPart(int next) {
        if (updating || union == null || next < 0 || next == part || readOnlyText) {
            return;
        }
        String drawn = QuerySql.generate(model.withConditions(QueryModel.without(model.conditions(),
                this::waitsForValue)), dialect, this::textColumn);
        union = unionWith(drawn);
        part = next;
        loadPart(union.queries().get(next));
    }

    /** Aggiunge una parte copiata da quella di adesso, da cambiare nel disegno. */
    private void addPart(String operator) {
        if (readOnlyText || model.tables().isEmpty()) {
            return;
        }
        String drawn = QuerySql.generate(model.withConditions(QueryModel.without(model.conditions(),
                this::waitsForValue)), dialect, this::textColumn);
        UnionParts now = union == null ? new UnionParts(List.of(drawn), List.of()) : unionWith(drawn);
        List<String> queries = new ArrayList<>(now.queries());
        List<String> operators = new ArrayList<>(now.operators());
        queries.add(drawn);
        operators.add(operator);
        union = new UnionParts(queries, operators);
        part = queries.size() - 1;
        showUnion();
        updateSql();
    }

    /** Toglie la parte disegnata adesso. */
    private void removePart() {
        if (union == null) {
            return;
        }
        List<String> queries = new ArrayList<>(union.queries());
        List<String> operators = new ArrayList<>(union.operators());
        queries.remove(part);
        operators.remove(Math.max(0, part - 1));
        String next = queries.get(0);
        union = queries.size() > 1 ? new UnionParts(queries, operators) : null;
        part = 0;
        showUnion();
        loadPart(next);
    }

    /** Apre nel disegno il testo di una vista esistente. */
    private void openView(MetaNode view) {
        Fx.on(metadata().thenCompose(md -> md.ddl(view)), ddl -> loadSql(UnionParts.viewBody(ddl, flavor))
                .thenAccept(drawn -> editedView = view), e -> Fx.error(I18n.t("builder.title"), e));
    }

    private MetaNode editedView;

    /** Mostra la query com'è, in sola lettura, con il motivo per cui non si disegna. */
    private void unsupported(String text, QueryParser.Problem problem, String detail) {
        clear();
        readOnlyText = true;
        sql.setText(text == null ? "" : text.strip());
        sql.setEditable(false);
        message.setText(I18n.t("builder.unsupported", problem(problem))
                + (detail.isBlank() ? "" : " («" + detail + "»)"));
    }

    /**
     * La tabella del catalogo che la query legge.
     *
     * @param current lo schema (o il database) in cui la connessione cerca i nomi scritti senza, o {@code null}
     * @return la tabella; quella scritta nella query se il catalogo non ce l'ha; vuoto se ce n'è più d'una e non
     *     si sa quale legge il server
     */
    static Optional<MetaNode> catalogTable(Table t, List<MetaNode> catalog, String current, SqlFlavor flavor) {
        List<MetaNode> same = catalog.stream().filter(n -> n.name().equalsIgnoreCase(t.name()) && inSchema(n, t))
                .toList();
        if (same.isEmpty()) {
            return Optional.of(new MetaNode(MetaKind.TABLE, t.name(), null, t.schema(), null, null, "", false));
        }
        List<MetaNode> here = t.schema() != null || current == null ? List.of()
                : same.stream().filter(n -> current.equals(place(n))).toList();
        List<MetaNode> candidates = here.isEmpty() ? same : here;
        Optional<String> name = CatalogNames.match(t.name(), candidates.stream().map(MetaNode::name).toList(), flavor);
        // Qui solo con altre maiuscole e altrove proprio così: il server può leggere l'una o l'altra.
        if (name.isEmpty() || !name.get().equals(t.name())
                && same.stream().anyMatch(n -> n.name().equals(t.name()))) {
            return Optional.empty();
        }
        List<MetaNode> found = candidates.stream().filter(n -> n.name().equals(name.get())).toList();
        return found.stream().map(QueryBuilderView::place).distinct().count() > 1 ? Optional.empty()
                : Optional.of(found.getFirst());
    }

    /** Dove sta la tabella: lo schema, o il database per i motori senza schemi. */
    private static String place(MetaNode node) {
        return Objects.toString(node.schema() == null ? node.catalog() : node.schema(), "");
    }

    private static boolean inSchema(MetaNode node, Table t) {
        return t.schema() == null || t.schema().equalsIgnoreCase(node.schema());
    }

    private static String problem(QueryParser.Problem p) {
        return switch (p) {
            case EMPTY -> I18n.t("builder.problem.empty");
            case NOT_SELECT -> I18n.t("builder.problem.notSelect");
            case SYNTAX -> I18n.t("builder.problem.syntax");
            case SUBQUERY -> I18n.t("builder.problem.subquery");
            case SET_OPERATION -> I18n.t("builder.problem.setOperation");
            case COMPLEX_CONDITION -> I18n.t("builder.problem.complexCondition");
            case HAVING -> I18n.t("builder.problem.having");
            case EXPRESSION -> I18n.t("builder.problem.expression");
            case AMBIGUOUS_COLUMN -> I18n.t("builder.problem.ambiguous");
            case AMBIGUOUS_TABLE -> I18n.t("builder.problem.ambiguousTable");
            case UNKNOWN_TABLE -> I18n.t("builder.problem.unknownTable");
            case JOIN_CONDITION -> I18n.t("builder.problem.join");
            case CROSS_JOIN -> I18n.t("builder.problem.crossJoin");
            case GROUP_BY -> I18n.t("builder.problem.groupBy");
            case LIMIT -> I18n.t("builder.problem.limit");
            case OTHER -> I18n.t("builder.problem.other");
        };
    }

    // ------------------------------------------------------------------ trascinamento

    /** Il contenuto del trascinamento di una tabella. */
    public static String encode(ConnectionProfile profile, MetaNode node) {
        return String.join("\t", profile.id(), Objects.toString(node.catalog(), ""), Objects.toString(node.schema(),
                ""), node.name(), node.kind().name());
    }

    /** La tabella trascinata, se viene da questa connessione. */
    static Optional<MetaNode> decode(ConnectionProfile profile, String text) {
        String[] p = text.split("\t", -1);
        if (p.length < 5 || !p[0].equals(profile.id())) {
            return Optional.empty();
        }
        MetaKind kind;
        try {
            kind = MetaKind.valueOf(p[4]);
        } catch (IllegalArgumentException e) {
            kind = MetaKind.TABLE;
        }
        return Optional.of(new MetaNode(kind, p[3], p[1].isEmpty() ? null : p[1], p[2].isEmpty() ? null : p[2],
                null, null, "", false));
    }

    private static DataFormat dataFormat(String id) {
        DataFormat f = DataFormat.lookupMimeType(id);
        return f != null ? f : new DataFormat(id);
    }

    // ------------------------------------------------------------------ nodo tabella

    /** Una tabella nel disegno: titolo che si trascina, una casella per colonna. */
    private final class TableBox extends VBox {
        private final String alias;
        private final Map<String, CheckBox> checks = new LinkedHashMap<>();
        private double dragX;
        private double dragY;

        TableBox(Table table, Point2D at) {
            this.alias = table.alias();
            getStyleClass().add("query-table");
            setPrefWidth(NODE_WIDTH);
            setMaxWidth(NODE_WIDTH);
            Label title = new Label(table.name() + (table.alias().equals(table.name()) ? "" : "  " + table.alias()));
            title.getStyleClass().add("query-table-title");
            title.setMaxWidth(Double.MAX_VALUE);
            Button close = new Button("×");
            close.getStyleClass().add("query-table-close");
            close.setOnAction(e -> removeTable(alias));
            HBox head = new HBox(4, title, close);
            HBox.setHgrow(title, Priority.ALWAYS);
            head.setAlignment(Pos.CENTER_LEFT);
            head.setOnMousePressed(e -> {
                dragX = e.getSceneX() - getLayoutX();
                dragY = e.getSceneY() - getLayoutY();
                toFront();
                lines.toFront();
            });
            head.setOnMouseDragged(e -> {
                relocate(Math.max(0, e.getSceneX() - dragX), Math.max(0, e.getSceneY() - dragY));
                drawJoins();
            });
            getChildren().add(head);
            CheckBox all = new CheckBox(I18n.t("builder.allOf"));
            all.getStyleClass().add("muted");
            all.setOnAction(e -> {
                List<Column> list = new ArrayList<>(model.columns().stream().filter(c -> !c.alias().equals(alias)
                        || c.aggregate() != Aggregate.NONE).toList());
                if (all.isSelected()) {
                    for (String c : table.columnNames()) {
                        list.add(Column.of(alias, c));
                    }
                }
                setModel(model.withColumns(list));
            });
            getChildren().add(all);
            for (String c : table.columnNames()) {
                CheckBox check = new CheckBox(c);
                // Un nome come cliente_id: il trattino basso non è una scorciatoia.
                check.setMnemonicParsing(false);
                check.getStyleClass().add("query-column");
                check.setOnAction(e -> toggleColumn(c, check.isSelected()));
                // Una colonna trascinata su una colonna di un'altra tabella è un join.
                check.setOnDragDetected(e -> {
                    Dragboard db = check.startDragAndDrop(TransferMode.LINK);
                    ClipboardContent content = new ClipboardContent();
                    content.put(COLUMN_FORMAT, alias + "\t" + c);
                    db.setContent(content);
                    e.consume();
                });
                check.setOnDragOver(e -> {
                    Object raw = e.getDragboard().getContent(COLUMN_FORMAT);
                    if (raw instanceof String s && !s.startsWith(alias + "\t")) {
                        e.acceptTransferModes(TransferMode.LINK);
                    }
                    e.consume();
                });
                check.setOnDragDropped(e -> {
                    Object raw = e.getDragboard().getContent(COLUMN_FORMAT);
                    if (raw instanceof String s) {
                        String[] from = s.split("\t", 2);
                        addJoin(from[0], from[1], alias, c);
                        e.setDropCompleted(true);
                    }
                    e.consume();
                });
                checks.put(c, check);
                getChildren().add(check);
            }
            relocate(at.getX(), at.getY());
            canvas.getChildren().add(this);
            layoutXProperty().addListener((o, a, b) -> drawJoins());
            layoutYProperty().addListener((o, a, b) -> drawJoins());
        }

        @Override
        protected void layoutChildren() {
            super.layoutChildren();
            // Le colonne hanno il loro posto solo adesso: prima le linee dei join partivano dall'angolo.
            drawJoins();
        }

        void sync() {
            for (var e : checks.entrySet()) {
                e.getValue().setSelected(model.columns().stream().anyMatch(c -> c.alias().equals(alias)
                        && c.column().equals(e.getKey()) && c.aggregate() == Aggregate.NONE));
            }
        }

        /** Il punto da cui esce la linea di un join: il lato della colonna verso l'altra tabella. */
        Point2D anchor(String column, TableBox other) {
            CheckBox c = checks.get(column);
            double y = c == null ? getLayoutY() + 14 : getLayoutY() + c.getBoundsInParent().getMinY()
                    + c.getBoundsInParent().getHeight() / 2;
            boolean right = other.getLayoutX() > getLayoutX();
            return new Point2D(getLayoutX() + (right ? NODE_WIDTH : 0), y);
        }

        private void toggleColumn(String column, boolean on) {
            List<Column> list = new ArrayList<>(model.columns());
            if (on) {
                list.add(Column.of(alias, column));
            } else {
                list.removeIf(c -> c.alias().equals(alias) && c.column().equals(column)
                        && c.aggregate() == Aggregate.NONE);
            }
            setModel(model.withColumns(list));
        }
    }

    /** Aggiunge un join tra due colonne, se non c'è già. */
    public void addJoin(String leftAlias, String leftColumn, String rightAlias, String rightColumn) {
        if (leftAlias.equals(rightAlias)) {
            return;
        }
        Join j = new Join(JoinType.INNER, leftAlias, leftColumn, rightAlias, rightColumn);
        if (model.joins().stream().anyMatch(x -> x.equals(j) || x.leftAlias().equals(rightAlias)
                && x.leftColumn().equals(rightColumn) && x.rightAlias().equals(leftAlias)
                && x.rightColumn().equals(leftColumn))) {
            return;
        }
        List<Join> joins = new ArrayList<>(model.joins());
        joins.add(j);
        setModel(model.withJoins(joins));
    }
}

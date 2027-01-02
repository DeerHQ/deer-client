package deer.client.app.admin;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.db.admin.UnusedIndexes;
import deer.client.engine.MetadataService;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * L'analisi degli indici di uno schema, o di una sola tabella: indici doppi
 * e coperti da un altro, chiavi esterne senza indice (dai metadati, per ogni
 * motore) e indici mai usati (dalle statistiche, dove il motore le tiene).
 * Ogni riga ha l'istruzione proposta; niente parte da solo: gli script si
 * aprono nell'editor o si eseguono dopo l'anteprima e la conferma.
 */
public final class IndexAnalysisPane extends VBox {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Consumer<String> openInEditor;
    private final ComboBox<MetaNode> container = new ComboBox<>();
    private final TableView<IndexFinding> table = A11y.name(new TableView<>(), I18n.t("admin.indexes.title"));
    private final TableView<List<String>> usage = A11y.name(new TableView<>(), I18n.t("admin.indexes.usage"));
    private final Label status = new Label();
    private final Label help = new Label();
    private MetaNode onlyTable;
    private CompletableFuture<List<IndexFinding>> last = CompletableFuture.completedFuture(List.of());

    public IndexAnalysisPane(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Consumer<String> openInEditor) {
        super(8);
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.openInEditor = openInEditor;
        setPadding(new Insets(10));
        container.setConverter(new StringConverter<>() {
            @Override
            public String toString(MetaNode n) {
                return n == null ? "" : n.name();
            }

            @Override
            public MetaNode fromString(String s) {
                return null;
            }
        });
        Button analyze = new Button(I18n.t("admin.indexes.analyze"));
        analyze.setDefaultButton(true);
        analyze.setOnAction(e -> analyze());
        Button open = new Button(I18n.t("admin.indexes.openScripts"));
        open.setOnAction(e -> {
            String script = script();
            if (!script.isBlank()) {
                openInEditor.accept(script);
            }
        });
        Button run = new Button(I18n.t("admin.indexes.runScripts"));
        run.setOnAction(e -> runScripts());
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setPlaceholder(new Label(I18n.t("admin.indexes.empty")));
        column(I18n.t("admin.indexes.kind"), f -> kindLabel(f.kind()), 150);
        column(I18n.t("admin.indexes.table"), f -> f.table().name(), 140);
        column(I18n.t("admin.indexes.index"), IndexFinding::index, 170);
        column(I18n.t("admin.indexes.columns"), IndexAnalysisPane::columns, 130);
        column(I18n.t("admin.indexes.reason"), IndexAnalysisPane::reason, 320);
        column(I18n.t("admin.indexes.script"), IndexFinding::script, 360);
        status.getStyleClass().add("muted");
        help.getStyleClass().add("muted");
        help.setWrapText(true);
        plugin.admin().unusedIndexes().map(i -> ExplanationTexts.text(i.help()))
                .ifPresentOrElse(help::setText,
                () -> help.setText(I18n.t("admin.indexes.noUsageStats", PluginNames.of(plugin))));
        HBox top = new HBox(8, new Label(I18n.t("admin.grants.schema")), container, analyze, open, run);
        column(usage, I18n.t("admin.indexes.table"), r -> r.get(0), 160);
        column(usage, I18n.t("admin.indexes.index"), r -> r.get(1), 200);
        column(usage, I18n.t("admin.indexes.usage.seeks"), r -> r.get(2), 100);
        column(usage, I18n.t("admin.indexes.usage.scans"), r -> r.get(3), 100);
        column(usage, I18n.t("admin.indexes.usage.lookups"), r -> r.get(4), 150);
        column(usage, I18n.t("admin.indexes.usage.updates"), r -> r.get(5), 120);
        column(usage, I18n.t("admin.indexes.usage.since"), r -> r.get(6), 200);
        TabPane tabs = new TabPane(tab(I18n.t("admin.indexes.problems"), table));
        plugin.admin().indexUsage().ifPresent(u -> {
            Label what = new Label(ExplanationTexts.text(u.help()));
            what.setWrapText(true);
            what.getStyleClass().add("muted");
            VBox box = new VBox(6, usage, what);
            VBox.setVgrow(usage, Priority.ALWAYS);
            tabs.getTabs().add(tab(I18n.t("admin.indexes.usage"), box));
        });
        getChildren().addAll(top, tabs, status, help);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        Fx.on(metadata().thenCompose(md -> app.sessions().metadataCache(profile.id()).roots(md)), list -> {
            List<MetaNode> out = list.stream().filter(n -> n.kind() == MetaKind.SCHEMA || n.kind() == MetaKind.CATALOG)
                    .toList();
            if (out.isEmpty()) {
                out = List.of(new MetaNode(MetaKind.CATALOG, profile.name(), null, null, null, null, "", false));
            }
            container.getItems().setAll(out);
            if (container.getValue() == null) {
                container.getSelectionModel().selectFirst();
            }
        }, e -> status.setText(Fx.message(e)));
    }

    /** Sceglie uno schema (o catalogo) per nome, e se c'è una tabella sola da analizzare. */
    public void select(String schemaOrCatalog, MetaNode onlyTable) {
        this.onlyTable = onlyTable;
        Runnable pick = () -> container.getItems().stream().filter(n -> Objects.equals(n.name(), schemaOrCatalog))
                .findFirst().ifPresent(container::setValue);
        pick.run();
        container.getItems().addListener((javafx.collections.ListChangeListener<MetaNode>) c -> pick.run());
    }

    /** Vero quando gli schemi sono letti e uno è scelto. */
    public boolean ready() {
        return container.getValue() != null;
    }

    /** I problemi trovati dall'ultima analisi, per le prove. */
    public CompletableFuture<List<IndexFinding>> lastAnalysis() {
        return last;
    }

    /** Analizza lo schema scelto (o la tabella sola) in background. */
    public CompletableFuture<List<IndexFinding>> analyze() {
        MetaNode c = container.getValue();
        if (c == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        String catalog = c.catalog();
        String schema = c.kind() == MetaKind.SCHEMA ? c.schema() : null;
        status.setText(I18n.t("admin.indexes.running"));
        table.getItems().clear();
        CompletableFuture<List<IndexFinding>> work = metadata().thenCompose(md -> {
            CompletableFuture<List<MetaNode>> tables = onlyTable != null
                    ? CompletableFuture.completedFuture(List.of(onlyTable))
                    // Letto dal database, non dalla cache: l'analisi legge poi ogni tabella con
                    // tableInfo, e una tabella tolta o aggiunta da un altro client darebbe un esito falso.
                    : md.children(MetaNode.folder(MetaKind.TABLE, "", catalog, schema, null))
                            .thenApply(l -> l.stream().filter(n -> n.kind() == MetaKind.TABLE).toList());
            return tables.thenCompose(list -> {
                CompletableFuture<List<TableInfo>> chain = CompletableFuture.completedFuture(new ArrayList<>());
                for (MetaNode t : list) {
                    chain = chain.thenCompose(acc -> md.tableInfo(t).thenApply(info -> {
                        acc.add(info);
                        return acc;
                    }));
                }
                return chain;
            }).thenCompose(infos -> {
                List<IndexFinding> found = IndexAnalysis.analyze(plugin, infos);
                return unused(md, catalog, schema).handle((u, err) -> {
                    if (err != null) {
                        Fx.later(() -> help.setText(I18n.t("admin.indexes.usageFailed", Fx.message(err))
                                + "\n" + plugin.admin().unusedIndexes()
                                        .map(i -> ExplanationTexts.text(i.help())).orElse("")));
                    }
                    return err != null ? found : IndexAnalysis.withUnused(infos, found, u);
                });
            });
        });
        last = work;
        readUsage(c.schema() != null ? c.schema() : catalog);
        Fx.on(work, found -> {
            table.getItems().setAll(found);
            status.setText(found.isEmpty() ? I18n.t("admin.indexes.none") : I18n.t("admin.indexes.found",
                    found.size()));
        }, e -> status.setText(Fx.message(e)));
        return work;
    }

    /** Riempie la scheda dell'uso, dove il motore lo conta. */
    private void readUsage(String scope) {
        usage.getItems().clear();
        plugin.admin().indexUsage().ifPresent(q -> Fx.on(metadata().thenCompose(md -> md.read(conn -> {
            List<List<String>> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(q.sql())) {
                ps.setString(1, scope);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (onlyTable != null && !onlyTable.name().equals(rs.getString(1))) {
                            continue;
                        }
                        List<String> row = new ArrayList<>();
                        for (int i = 1; i <= 7; i++) {
                            String v = rs.getString(i);
                            row.add(v != null ? v : i == 7 ? I18n.t("admin.indexes.usage.neverReset") : "—");
                        }
                        out.add(row);
                    }
                }
            }
            return out;
        })), usage.getItems()::setAll, e -> help.setText(I18n.t("admin.indexes.usageFailed", Fx.message(e)))));
    }

    private static Tab tab(String title, javafx.scene.Node content) {
        Tab t = new Tab(title, content);
        t.setClosable(false);
        return t;
    }

    private static void column(TableView<List<String>> view, String title,
            java.util.function.Function<List<String>, String> value, double width) {
        TableColumn<List<String>, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        view.getColumns().add(c);
    }

    /** Gli indici mai usati dello schema, dalla query del dialetto; vuoto se il motore non la ha. */
    private CompletableFuture<List<IndexFinding>> unused(MetadataService md, String catalog, String schema) {
        Optional<UnusedIndexes> q = plugin.admin().unusedIndexes();
        if (q.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        String container = schema != null ? schema : catalog;
        return md.read(conn -> {
            List<IndexFinding> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(q.get().sql())) {
                ps.setString(1, container);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String tableName = rs.getString(1);
                        if (onlyTable != null && !onlyTable.name().equals(tableName)) {
                            continue;
                        }
                        MetaNode t = new MetaNode(MetaKind.TABLE, tableName, catalog, schema, null, null, "", false);
                        String size = rs.getString(4);
                        String since = rs.getString(5);
                        String detail = rs.getString(3) + (size == null || size.isBlank() ? "" : " · " + size)
                                + " · " + (since == null ? I18n.t("admin.indexes.usage.neverReset")
                                        : I18n.t("admin.indexes.since", since));
                        out.add(IndexAnalysis.unused(plugin, t, rs.getString(2), detail));
                    }
                }
            }
            return out;
        });
    }

    private String script() {
        List<IndexFinding> chosen = table.getSelectionModel().getSelectedItems().isEmpty() ? table.getItems()
                : table.getSelectionModel().getSelectedItems();
        return String.join("\n", chosen.stream().map(IndexFinding::script).toList()) + (chosen.isEmpty() ? "" : "\n");
    }

    private void runScripts() {
        List<IndexFinding> chosen = List.copyOf(table.getSelectionModel().getSelectedItems().isEmpty()
                ? table.getItems() : table.getSelectionModel().getSelectedItems());
        if (chosen.isEmpty()) {
            return;
        }
        List<String> sql = chosen.stream().map(IndexFinding::script).toList();
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(I18n.t("admin.indexes.runTitle", profile.name()),
                I18n.t("admin.indexes.runHeader"), sql), openInEditor, this::analyze);
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenApply(s -> {
            try {
                return s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
    }

    private void column(String title, java.util.function.Function<IndexFinding, String> value, double width) {
        TableColumn<IndexFinding, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        table.getColumns().add(c);
    }

    static String kindLabel(IndexFinding.Kind kind) {
        return switch (kind) {
            case DUPLICATE -> I18n.t("admin.indexes.duplicate");
            case OVERLAPPING -> I18n.t("admin.indexes.overlapping");
            case FOREIGN_KEY_WITHOUT_INDEX -> I18n.t("admin.indexes.fkWithoutIndex");
            case UNUSED -> I18n.t("admin.indexes.unused");
        };
    }

    /** Le colonne dell'indice e, se ne comprende solo una parte, la condizione delle righe. */
    static String columns(IndexFinding f) {
        return String.join(", ", f.columns()) + (f.condition().isEmpty() ? "" : " WHERE " + f.condition());
    }

    static String reason(IndexFinding f) {
        return switch (f.kind()) {
            case DUPLICATE -> I18n.t("admin.indexes.duplicateReason", f.related());
            case OVERLAPPING -> I18n.t("admin.indexes.overlappingReason", f.related());
            case FOREIGN_KEY_WITHOUT_INDEX -> I18n.t("admin.indexes.fkReason", f.detail());
            case UNUSED -> I18n.t("admin.indexes.unusedReason", f.detail());
        };
    }
}

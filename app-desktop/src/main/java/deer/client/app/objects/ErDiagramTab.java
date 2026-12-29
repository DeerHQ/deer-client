package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.ErChangeSet;
import deer.client.app.save.WriteBehind;
import deer.client.app.widgets.ErColumn;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErDiagramView;
import deer.client.app.widgets.ErLink;
import deer.client.app.widgets.ErModel;
import deer.client.app.widgets.ErTable;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Point2D;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;

/**
 * Il diagramma ER di uno schema: le tabelle con le loro colonne e i
 * collegamenti delle chiavi esterne, letti con una sola passata sui metadati.
 * Il doppio clic su una tabella la apre nel suo editor. Le tabelle spostate
 * a mano, le note e la notazione si salvano per schema con {@link ErLayoutStore}.
 */
public final class ErDiagramTab extends Tab {
    private final ConnectionProfile profile;
    private final String catalog;
    private final String schema;
    private final AppContext app;
    private final Consumer<MetaNode> onOpenTable;
    private final String name;
    private ErEditMode editor;
    /** La lettura più recente: le risposte di quelle di prima si scartano. */
    private int generation;
    /** A che punto erano i metadati della connessione all'ultima lettura. */
    private MetadataMark read;

    /**
     * @param schema lo schema, o {@code null} per un database senza schemi
     * @param onOpenTable apre una tabella del diagramma
     */
    public ErDiagramTab(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<MetaNode> onOpenTable) {
        this.profile = profile;
        this.catalog = catalog;
        this.schema = schema;
        String name = schema == null || schema.isEmpty() ? profile.name() : schema;
        setText("ER " + name);
        setGraphic(deer.client.app.ui.Icons.get(deer.client.app.ui.Icon.ER));
        setTooltip(new javafx.scene.control.Tooltip(profile.name() + " · " + name));
        this.app = app;
        this.onOpenTable = onOpenTable;
        this.name = name;
        load();
    }

    /** Che cosa serve per disegnare: lo schema letto e i due file, letti fuori dal thread JavaFX. */
    private record Read(Schema schema, VirtualKeyStore keys, ErLayoutStore layouts) {}

    /** Le tabelle da disegnare, e le stesse come servono a chi le modifica. */
    private record Schema(List<TableInfo> tables, List<TableInfo> editable, boolean caseSensitive) {}

    /** Quando si richiama la scheda, rilegge lo schema se i suoi metadati sono stati invalidati. */
    public void refreshIfStale() {
        if (read != null && !read.passed()) {
            return;
        }
        if (editor != null && editor.changes().isDirty()
                && !Fx.confirm(I18n.t("nav.refresh"), I18n.t("er.edit.discardConfirm"))) {
            return;
        }
        load();
    }

    /** Legge lo schema e mostra il diagramma; dopo un DDL applicato si richiama per rileggerlo. */
    private void load() {
        read = MetadataMark.now(app, profile.id());
        editor = null;
        setContent(new Label(I18n.t("nav.loading")));
        int wanted = ++generation;
        // In locali: chi aspetta il file non deve tenere viva una scheda chiusa.
        String catalogName = catalog;
        String schemaName = schema;
        CompletableFuture<Schema> model = app.sessions().connect(profile).thenCompose(s -> {
            try {
                MetadataService md = s.metadata();
                return md.schemaModel(catalogName, schemaName).thenCompose(tables -> md.tablesToEdit(tables)
                        .thenApply(editable -> new Schema(tables, editable, s.plugin().namesDifferByCase())));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        CompletableFuture<VirtualKeyStore> keys = VirtualKeyFiles.loading(app.writes(),
                app.platform().directories().data());
        CompletableFuture<ErLayoutStore> layouts = ErLayoutStore.loading(app.writes(),
                app.platform().directories().config());
        CompletableFuture<Read> all = model.thenCompose(schemaRead -> keys.thenCombine(layouts,
                (k, l) -> new Read(schemaRead, k, l)));
        Fx.onWhileAlive(all, this, (tab, read) -> {
            if (tab.generation == wanted) {
                tab.show(read);
            }
        }, (tab, e) -> {
            if (tab.generation == wanted) {
                tab.read = null;
                Label error = new Label("✗ " + Fx.message(e));
                error.setWrapText(true);
                tab.setContent(error);
            }
        });
    }

    private void show(Read read) {
        // Le chiavi esterne virtuali della connessione si disegnano con le vere, tratteggiate.
        List<TableInfo> infos = VirtualKeyStore.withVirtualKeys(read.schema().tables(),
                read.keys().keys(profile.id()), read.schema().caseSensitive());
        ErDiagramPane pane = new ErDiagramPane(app.fileWork());
        pane.setExportName("er-" + name);
        Map<String, MetaNode> nodes = new HashMap<>();
        ErModel model = toModel(infos, nodes);
        pane.setModel(model);
        pane.setOnOpenTable(t -> {
            MetaNode n = nodes.get(t.id());
            if (n != null) {
                onOpenTable.accept(n);
            }
        });
        restoreLayout(read.layouts(), pane);
        // La modifica dello schema lavora sul catalogo vero: le chiavi virtuali non diventano DDL.
        ErChangeSet changes = new ErChangeSet(read.schema().editable(),
                model.links().stream().filter(ErLink::virtual).toList());
        editor = new ErEditMode(app, profile, catalog, schema, pane, changes, this::load);
        setContent(pane);
        if (infos.isEmpty()) {
            Fx.info(getText(), I18n.t("er.empty"));
        }
    }

    /** La modalità di modifica del diagramma, quando lo schema è letto. */
    public java.util.Optional<ErEditMode> editMode() {
        return java.util.Optional.ofNullable(editor);
    }

    public ConnectionProfile profile() {
        return profile;
    }

    public String key() {
        return profile.id() + "|ER|" + catalog + "|" + schema;
    }

    /**
     * Applica la disposizione salvata per lo schema, se c'è, e da lì in poi
     * salva spostamenti, note e notazione. Il layout automatico richiesto
     * dall'utente dimentica le posizioni salvate e tiene note e notazione.
     */
    private void restoreLayout(ErLayoutStore store, ErDiagramPane pane) {
        ErDiagramView view = pane.getView();
        String layoutKey = ErLayoutStore.key(profile.id(), catalog, schema);
        store.layout(layoutKey).ifPresent(l -> {
            Map<String, Point2D> positions = new HashMap<>();
            l.tables().forEach((id, p) -> positions.put(id, new Point2D(p.x(), p.y())));
            view.applyLayout(positions, l.notes());
            pane.notationChoice().setValue(l.notation());
        });
        WriteBehind writes = app.writes();
        CompletableFuture<?>[] last = new CompletableFuture<?>[1];
        Runnable saveLayout = () -> {
            CompletableFuture<?> saved = store.saveLater(writes, layoutKey, layoutOf(view));
            // Le modifiche in attesa si uniscono in una scrittura: un errore si mostra una volta.
            if (saved != last[0]) {
                last[0] = saved;
                Fx.on(saved, done -> { }, e -> Fx.error(I18n.t("er.layoutSaveFailed"), e));
            }
        };
        view.setOnLayoutChanged(saveLayout);
        pane.notationChoice().valueProperty().addListener((o, before, after) -> saveLayout.run());
    }

    /** La disposizione da salvare: notazione, note e posizioni delle tabelle spostate. */
    static ErLayoutStore.Layout layoutOf(ErDiagramView view) {
        Map<String, ErLayoutStore.Point> tables = new java.util.LinkedHashMap<>();
        if (view.isManualLayout()) {
            view.getPositions().forEach((id, p) -> tables.put(id, new ErLayoutStore.Point(p.getX(), p.getY())));
        }
        return new ErLayoutStore.Layout(tables, view.getNotes(), view.getNotation());
    }

    public static String key(ConnectionProfile profile, String catalog, String schema) {
        return profile.id() + "|ER|" + catalog + "|" + schema;
    }

    /** Il modello del diagramma dalle tabelle lette; {@code nodes} riceve il nodo di ogni tabella. */
    public static ErModel toModel(List<TableInfo> infos, Map<String, MetaNode> nodes) {
        List<ErTable> tables = new ArrayList<>();
        List<ErLink> links = new ArrayList<>();
        String home = infos.isEmpty() ? null : infos.getFirst().table().catalog();
        for (TableInfo info : infos) {
            MetaNode t = info.table();
            String id = id(home, t);
            nodes.put(id, t);
            Set<String> pk = new HashSet<>(info.primaryKey());
            Set<String> fk = new HashSet<>();
            info.foreignKeys().forEach(f -> fk.addAll(f.columns()));
            List<ErColumn> cols = new ArrayList<>();
            for (ColumnDef c : info.columns()) {
                cols.add(new ErColumn(c.name(), c.typeName().toLowerCase(java.util.Locale.ROOT), pk.contains(c.name()),
                        fk.contains(c.name()), c.nullable()));
            }
            String title = t.kind() == MetaKind.VIEW || t.kind() == MetaKind.MATERIALIZED_VIEW ? t.name() + " ◰"
                    : t.name();
            tables.add(new ErTable(id, title, place(home, t), cols));
            for (ForeignKeyDef f : info.foreignKeys()) {
                links.add(ErLink.foreignKey(id, f.columns(), id(home, f.target(t)), f.refColumns(), f.name(),
                        deer.client.analysis.keys.VirtualKey.isVirtual(f.name()), pk));
            }
        }
        return new ErModel(tables, links);
    }

    private static String id(String home, MetaNode table) {
        String place = place(home, table);
        return (place == null ? "" : place) + "." + table.name();
    }

    /** Lo schema o, nei motori che non ne hanno, il catalogo quando non è {@code home}, quello del diagramma. */
    private static String place(String home, MetaNode table) {
        boolean elsewhere = (table.schema() == null || table.schema().isEmpty()) && table.catalog() != null
                && !table.catalog().equalsIgnoreCase(home);
        return elsewhere ? table.catalog() : table.schema();
    }
}

package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.db.DatabasePlugin;
import deer.client.db.DependencyDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.GrantDef;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.db.TriggerDef;
import deer.client.engine.MetadataService;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;

/**
 * Le pagine dell'editor degli oggetti lette dai metadati: Riferimenti,
 * Trigger, Dipendenze, Permessi, Statistiche e Diagramma. Ognuna si costruisce
 * quando si apre la prima volta; finché i dati non arrivano mostra
 * «Caricamento…», e un errore resta nella pagina.
 */
final class ObjectPages {
    private ObjectPages() {}

    /** Mette il contenuto nella pagina quando il futuro finisce, o l'errore. */
    static <T> void fill(javafx.scene.control.Tab tab, CompletableFuture<T> future, Function<T, Node> view) {
        tab.setContent(message(I18n.t("nav.loading")));
        Fx.on(future, v -> tab.setContent(view.apply(v)), e -> tab.setContent(message("✗ " + Fx.message(e))));
    }

    static Label message(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setPadding(new Insets(10));
        l.getStyleClass().add("object-page-message");
        return l;
    }

    // ------------------------------------------------------- riferimenti

    static Node references(List<ReferenceDef> refs, boolean supported, Consumer<ReferenceDef> open) {
        if (!supported) {
            return message(I18n.t("objects.noReferenceSupport"));
        }
        TableView<ReferenceDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(refs)),
                I18n.t("access.referencesTable"));
        table.getColumns().add(col(I18n.t("objects.refTable"), r -> r.schema() == null || r.schema().isEmpty()
                ? r.table() : r.schema() + "." + r.table(), 220));
        table.getColumns().add(col(I18n.t("object.name"), r -> r.key().name(), 180));
        table.getColumns().add(col(I18n.t("object.columns"), r -> String.join(", ", r.key().columns()), 180));
        table.getColumns().add(col(I18n.t("objects.refColumns"), r -> String.join(", ", r.key().refColumns()), 180));
        table.getColumns().add(col("ON UPDATE", r -> r.key().onUpdate(), 100));
        table.getColumns().add(col("ON DELETE", r -> r.key().onDelete(), 100));
        table.setPlaceholder(new Label(I18n.t("objects.noReferences")));
        table.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        table.setRowFactory(t -> {
            javafx.scene.control.TableRow<ReferenceDef> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty() && open != null) {
                    open.accept(row.getItem());
                }
            });
            return row;
        });
        A11y.onEnter(table, () -> {
            if (open != null && table.getSelectionModel().getSelectedItem() != null) {
                open.accept(table.getSelectionModel().getSelectedItem());
            }
        });
        return table;
    }

    // ----------------------------------------------------------- trigger

    static Node triggers(List<TriggerDef> triggers, DatabasePlugin plugin, boolean supported) {
        if (!supported) {
            return message(I18n.t("objects.noTriggerSupport"));
        }
        TableView<TriggerDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(triggers)),
                I18n.t("access.triggersTable"));
        table.getColumns().add(col(I18n.t("object.name"), TriggerDef::name, 220));
        table.getColumns().add(col(I18n.t("objects.timing"), TriggerDef::timing, 120));
        table.getColumns().add(col(I18n.t("objects.event"), TriggerDef::event, 160));
        table.setPlaceholder(new Label(I18n.t("objects.noTriggers")));
        CodeArea source = readOnlyCode();
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> show(source, b == null ? ""
                : b.source(), plugin));
        if (!triggers.isEmpty()) {
            table.getSelectionModel().selectFirst();
        }
        SplitPane split = new SplitPane(table, new VirtualizedScrollPane<>(source));
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.4);
        return split;
    }

    // -------------------------------------------------------- dipendenze

    static Node dependencies(List<DependencyDef> deps, boolean supported, Consumer<DependencyDef> open,
            Runnable map) {
        if (!supported) {
            return message(I18n.t("objects.noDependencySupport"));
        }
        TableView<DependencyDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(deps)),
                I18n.t("access.dependenciesTable"));
        table.getColumns().add(col(I18n.t("objects.direction"), d -> d.usedBy() ? I18n.t("objects.usedBy")
                : I18n.t("objects.uses"), 120));
        table.getColumns().add(col(I18n.t("kind.schema"), d -> d.schema() == null ? "" : d.schema(), 140));
        table.getColumns().add(col(I18n.t("object.name"), DependencyDef::name, 220));
        table.getColumns().add(col(I18n.t("object.type"), DependencyDef::type, 140));
        table.setPlaceholder(new Label(I18n.t("objects.noDependencies")));
        table.setRowFactory(t -> {
            javafx.scene.control.TableRow<DependencyDef> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty() && open != null) {
                    open.accept(row.getItem());
                }
            });
            return row;
        });
        A11y.onEnter(table, () -> {
            if (open != null && table.getSelectionModel().getSelectedItem() != null) {
                open.accept(table.getSelectionModel().getSelectedItem());
            }
        });
        javafx.scene.control.Button callMap = new javafx.scene.control.Button(I18n.t("insight.calls"));
        callMap.setOnAction(e -> map.run());
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(6, callMap, table);
        javafx.scene.layout.VBox.setVgrow(table, javafx.scene.layout.Priority.ALWAYS);
        return box;
    }

    // ---------------------------------------------------------- permessi

    static Node grants(List<GrantDef> grants) {
        TableView<GrantDef> table = A11y.name(new TableView<>(FXCollections.observableArrayList(grants)),
                I18n.t("access.grantsTable"));
        table.getColumns().add(col(I18n.t("objects.grantee"), GrantDef::grantee, 200));
        table.getColumns().add(col(I18n.t("objects.privilege"), GrantDef::privilege, 160));
        table.getColumns().add(col(I18n.t("objects.grantor"), GrantDef::grantor, 180));
        table.getColumns().add(col(I18n.t("objects.grantable"), g -> g.grantable() ? "✓" : "", 110));
        table.setPlaceholder(new Label(I18n.t("objects.noGrants")));
        return table;
    }

    // ------------------------------------------------------- statistiche

    /** I numeri della pagina Statistiche. */
    record Stats(long rows, Optional<Long> bytes, TableInfo info) {}

    static CompletableFuture<Stats> stats(MetadataService md, MetaNode node, TableInfo info) {
        return md.rowCount(node).thenCombine(md.tableSize(node).exceptionally(e -> Optional.empty()),
                (rows, bytes) -> new Stats(rows, bytes, info));
    }

    static Node stats(Stats s) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("object-stats");
        grid.setHgap(16);
        grid.setVgap(8);
        grid.setPadding(new Insets(12));
        int row = 0;
        row = stat(grid, row, I18n.t("objects.statRows"), String.format(I18n.locale(), "%,d", s.rows()));
        row = stat(grid, row, I18n.t("objects.statSize"), s.bytes().map(ObjectPages::formatBytes)
                .orElse(I18n.t("objects.notAvailable")));
        if (s.info() != null) {
            row = stat(grid, row, I18n.t("object.columns"), String.valueOf(s.info().columns().size()));
            row = stat(grid, row, I18n.t("object.indexes"), String.valueOf(s.info().indexes().size()));
            stat(grid, row, I18n.t("object.foreignKeys"), String.valueOf(s.info().foreignKeys().size()));
        }
        return new VBox(grid);
    }

    private static int stat(GridPane grid, int row, String label, String value) {
        Label l = new Label(label);
        l.getStyleClass().add("object-form-label");
        Label v = new Label(value);
        v.getStyleClass().add("object-stat-value");
        grid.add(l, 0, row);
        grid.add(v, 1, row);
        return row + 1;
    }

    /** Byte in forma leggibile: {@code 512 B}, {@code 1.5 KB}, {@code 2.0 MB}… con base 1024. */
    static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB", "PB"};
        double v = bytes;
        int i = -1;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024;
            i++;
        }
        return new DecimalFormat("0.0", DecimalFormatSymbols.getInstance(I18n.locale())).format(v) + " " + units[i];
    }

    // ---------------------------------------------------------- diagramma

    /**
     * Le tabelle del diagramma di una tabella: lei, quelle a cui punta e
     * quelle che la puntano, con colonne e chiavi vere e virtuali.
     */
    static CompletableFuture<List<TableInfo>> neighbourhood(MetadataService md, MetaNode table,
            List<VirtualKey> keys, boolean caseSensitive) {
        return md.tableInfo(table).thenCombine(md.references(table), (info, refs) -> {
            TableInfo centre = VirtualKeyStore.withVirtualKeys(info, keys, caseSensitive);
            Map<String, MetaNode> others = new LinkedHashMap<>();
            for (ForeignKeyDef fk : centre.foreignKeys()) {
                MetaNode n = fk.target(table);
                others.putIfAbsent(place(n), n);
            }
            for (ReferenceDef r : VirtualKeyStore.withVirtualReferences(refs,
                    table.schema(), table.name(), keys, caseSensitive)) {
                MetaNode n = table.otherTable(r.schema(), r.table());
                others.putIfAbsent(place(n), n);
            }
            others.remove(place(table));
            return new Neighbours(centre, List.copyOf(others.values()));
        }).thenCompose(nb -> {
            List<CompletableFuture<TableInfo>> parts = new ArrayList<>();
            for (MetaNode n : nb.others()) {
                parts.add(md.tableInfo(n).exceptionally(e -> null));
            }
            return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).thenApply(v -> {
                List<TableInfo> out = new ArrayList<>();
                out.add(nb.info());
                parts.stream().map(CompletableFuture::join).filter(i -> i != null && !i.columns().isEmpty())
                        .map(i -> VirtualKeyStore.withVirtualKeys(i, keys, caseSensitive))
                        .forEach(out::add);
                return out;
            });
        });
    }

    private static String place(MetaNode table) {
        return table.catalog() + "." + table.schema() + "." + table.name();
    }

    private record Neighbours(TableInfo info, List<MetaNode> others) {}

    static Node diagram(deer.client.app.save.FileWork files, List<TableInfo> infos, String exportName,
            Consumer<MetaNode> open) {
        ErDiagramPane pane = new ErDiagramPane(files);
        pane.setExportName(exportName);
        Map<String, MetaNode> nodes = new HashMap<>();
        pane.setModel(ErDiagramTab.toModel(infos, nodes));
        if (!infos.isEmpty()) {
            TableInfo first = infos.getFirst();
            String id = (first.table().schema() == null ? "" : first.table().schema()) + "." + first.table().name();
            pane.getView().select(id);
        }
        pane.setOnOpenTable(t -> {
            MetaNode n = nodes.get(t.id());
            if (n != null && open != null) {
                open.accept(n);
            }
        });
        return pane;
    }

    // -------------------------------------------------------------- aiuti

    static CodeArea readOnlyCode() {
        CodeArea area = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sourceCode"));
        area.setEditable(false);
        area.getStyleClass().add("sql-editor");
        return area;
    }

    static void show(CodeArea area, String text, DatabasePlugin plugin) {
        area.replaceText(text == null ? "" : text);
        if (!area.getText().isEmpty()) {
            area.setStyleSpans(0, SqlHighlighter.highlight(area.getText(), plugin.flavor()));
        }
        area.moveTo(0);
    }

    static <T> TableColumn<T, String> col(String title, Function<T, String> value, double width) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}

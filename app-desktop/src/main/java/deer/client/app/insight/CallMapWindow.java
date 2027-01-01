package deer.client.app.insight;

import deer.client.analysis.calls.CallMap;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import deer.client.sql.DynamicSql;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * La mappa delle chiamate e dei dati di un oggetto: un albero che legge un
 * livello alla volta, quando si apre un ramo, in uno dei due versi. Un oggetto
 * già presente sopra di sé chiude il ciclo e non si apre di nuovo.
 */
public final class CallMapWindow {
    /** I figli di un livello dei quali si legge il sorgente per cercare SQL dinamico. */
    private static final int MAX_SOURCES = 200;

    /** Un oggetto dell'albero; {@code node} nullo è la riga «lettura in corso» o un errore. */
    private static final class Item extends TreeItem<String> {
        final MetaNode node;
        final boolean cycle;
        boolean dynamic;
        boolean requested;

        Item(MetaNode node, boolean cycle, String text) {
            super(text);
            this.node = node;
            this.cycle = cycle;
        }
    }

    private final AppContext app;
    private final InsightHost host;
    private final DatabaseSession session;
    private final MetaNode start;
    private final TreeView<String> tree = new TreeView<>();
    private final Label status = new Label();
    private final RadioButton uses = new RadioButton(I18n.t("calls.uses"));
    private final RadioButton usedBy = new RadioButton(I18n.t("calls.usedBy"));
    /** Cambia con «Annulla», col verso e con «Aggiorna»: le letture di prima non si mostrano più. */
    private int generation;
    private int pending;
    private Stage stage;

    private CallMapWindow(AppContext app, InsightHost host, DatabaseSession session, MetaNode start) {
        this.app = app;
        this.host = host;
        this.session = session;
        this.start = start;
    }

    /**
     * Apre la mappa di un oggetto.
     *
     * @param host chi apre gli oggetti con un doppio clic, o {@code null}
     */
    public static CompletableFuture<CallMapWindow> show(AppContext app, InsightHost host, ConnectionProfile profile,
            MetaNode node) {
        CompletableFuture<CallMapWindow> out = new CompletableFuture<>();
        Fx.on(app.sessions().connect(profile), s -> {
            CallMapWindow w = new CallMapWindow(app, host, s, node);
            w.build(profile);
            out.complete(w);
        }, e -> {
            Fx.error(I18n.t("calls.title", node.qualifiedName()), e);
            out.completeExceptionally(e);
        });
        return out;
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    /** Il testo sotto l'albero, per le prove. */
    String status() {
        return status.getText();
    }

    private void build(ConnectionProfile profile) {
        ToggleGroup direction = new ToggleGroup();
        uses.setToggleGroup(direction);
        usedBy.setToggleGroup(direction);
        uses.setSelected(true);
        direction.selectedToggleProperty().addListener((o, a, b) -> reload());
        Button open = Icons.with(new Button(I18n.t("calls.open")), Icon.SQL_EDITOR);
        open.setDisable(host == null);
        open.setOnAction(e -> openSelected());
        Button hide = new Button(I18n.t("calls.hide"));
        hide.setOnAction(e -> hideSelected());
        Button reload = Icons.with(new Button(I18n.t("nav.refresh")), Icon.REFRESH);
        reload.setOnAction(e -> reload());
        Button cancel = new Button(I18n.t("calls.cancel"));
        cancel.setOnAction(e -> cancel());
        Button export = new Button(I18n.t("calls.export"));
        export.setOnAction(e -> export());
        FlowPane bar = new FlowPane(8, 8, uses, usedBy, open, hide, reload, cancel, export);
        Label note = new Label(I18n.t("calls.note"));
        note.setWrapText(true);
        VBox head = new VBox(6, bar, note);
        head.setPadding(new Insets(0, 0, 8, 0));
        A11y.name(tree, I18n.t("calls.tree"));
        tree.setCellFactory(t -> new TreeCell<>() {
            @Override
            protected void updateItem(String text, boolean empty) {
                super.updateItem(text, empty);
                setText(empty ? null : text);
                setGraphic(!empty && getTreeItem() instanceof Item i && i.node != null
                        ? Icons.get(Icons.forKind(i.node.kind())) : null);
            }
        });
        tree.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                openSelected();
            }
        });
        tree.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected();
                e.consume();
            } else if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                hideSelected();
                e.consume();
            }
        });
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setWrapText(true);
        BorderPane root = new BorderPane(tree, head, null, status, null);
        BorderPane.setMargin(status, new Insets(8, 0, 0, 0));
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(I18n.t("calls.title", start.qualifiedName()), root, 820, 620);
        stage.setOnHidden(e -> generation++);
        reload();
    }

    private void reload() {
        generation++;
        pending = 0;
        tree.setRoot(null);
        boolean routine = switch (start.kind()) {
            case PROCEDURE, FUNCTION, PACKAGE, TRIGGER -> true;
            default -> false;
        };
        if (session.plugin().dependenciesQuery().isEmpty()) {
            status.setText(I18n.t("objects.noDependencySupport"));
            return;
        }
        if (routine && !session.plugin().readsRoutineDependencies()) {
            status.setText(I18n.t("calls.noRoutines"));
            return;
        }
        status.setText("");
        Item root = item(start, false);
        tree.setRoot(root);
        root.setExpanded(true);
        markDynamic(List.of(root), 0, generation);
    }

    private Item item(MetaNode node, boolean cycle) {
        Item item = new Item(node, cycle, "");
        label(item);
        if (!cycle && node.kind() != MetaKind.OTHER) {
            item.getChildren().add(new Item(null, false, I18n.t("nav.loading")));
            item.expandedProperty().addListener((o, a, open) -> {
                if (open && !item.requested) {
                    load(item);
                }
            });
        }
        return item;
    }

    private void label(Item item) {
        String text = item.node.qualifiedName();
        if (item.cycle) {
            text += " · " + I18n.t("calls.cycle");
        }
        if (item.dynamic) {
            text += " · " + I18n.t("calls.dynamic");
        }
        item.setValue(text);
    }

    private void load(Item item) {
        item.requested = true;
        int asked = generation;
        boolean users = usedBy.isSelected();
        pending++;
        status.setText(I18n.t("nav.loading"));
        Fx.on(metadata().thenCompose(md -> md.dependencies(item.node)), dependencies -> {
            if (asked != generation) {
                return;
            }
            Set<String> above = new HashSet<>();
            for (TreeItem<String> t = item; t instanceof Item i; t = t.getParent()) {
                above.add(CallMap.key(i.node));
            }
            List<Item> children = CallMap.neighbours(item.node, dependencies, users).stream()
                    .map(n -> item(n, above.contains(CallMap.key(n)))).toList();
            item.getChildren().setAll(children);
            done(children.isEmpty() ? I18n.t("calls.empty", item.node.qualifiedName()) : "");
            markDynamic(children, 0, asked);
        }, e -> {
            if (asked != generation) {
                return;
            }
            item.getChildren().clear();
            item.requested = false;
            done(Fx.message(e));
        });
    }

    private void done(String message) {
        pending--;
        status.setText(pending > 0 ? I18n.t("nav.loading") : message);
    }

    /** Legge i sorgenti uno dopo l'altro: «Annulla» ferma la catena. */
    private void markDynamic(List<Item> items, int from, int asked) {
        if (asked != generation || from >= Math.min(items.size(), MAX_SOURCES)) {
            return;
        }
        Item item = items.get(from);
        MetaKind kind = item.node.kind();
        if (kind != MetaKind.PROCEDURE && kind != MetaKind.FUNCTION && kind != MetaKind.TRIGGER
                && kind != MetaKind.PACKAGE) {
            markDynamic(items, from + 1, asked);
            return;
        }
        Fx.on(metadata().thenCompose(md -> md.source(item.node)), source -> {
            if (asked == generation && DynamicSql.uses(source, session.plugin().flavor())) {
                item.dynamic = true;
                label(item);
            }
            markDynamic(items, from + 1, asked);
        }, e -> markDynamic(items, from + 1, asked));
    }

    private CompletableFuture<MetadataService> metadata() {
        try {
            MetadataService md = session.metadata();
            md.setShowSystemObjects(app.settings().showSystemObjects());
            return CompletableFuture.completedFuture(md);
        } catch (deer.client.db.DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private void cancel() {
        if (pending == 0) {
            return;
        }
        generation++;
        pending = 0;
        collapsePending(tree.getRoot());
        status.setText(I18n.t("calls.cancelled"));
    }

    /** I rami che aspettavano si richiudono: riaprendoli si rileggono. */
    private static void collapsePending(TreeItem<String> item) {
        if (item instanceof Item i && i.requested && i.getChildren().size() == 1
                && i.getChildren().getFirst() instanceof Item child && child.node == null) {
            i.requested = false;
            i.setExpanded(false);
            return;
        }
        if (item != null) {
            item.getChildren().forEach(CallMapWindow::collapsePending);
        }
    }

    private void openSelected() {
        if (host != null && tree.getSelectionModel().getSelectedItem() instanceof Item i && i.node != null
                && i.node.kind() != MetaKind.OTHER) {
            host.openObject(session.profile(), i.node);
        }
    }

    private void hideSelected() {
        TreeItem<String> selected = tree.getSelectionModel().getSelectedItem();
        if (selected != null && selected.getParent() != null) {
            selected.getParent().getChildren().remove(selected);
        }
    }

    /** I rami aperti, rientrati di due spazi per livello. */
    private static void write(StringBuilder out, TreeItem<String> item, int depth) {
        out.append("  ".repeat(depth)).append(item.getValue()).append('\n');
        if (item.isExpanded()) {
            item.getChildren().forEach(c -> write(out, c, depth + 1));
        }
    }

    private void export() {
        if (tree.getRoot() == null) {
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName(start.name().replaceAll("[^\\p{L}\\p{N}_-]", "_") + ".txt");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file == null) {
            return;
        }
        StringBuilder text = new StringBuilder(I18n.t(usedBy.isSelected() ? "calls.usedBy" : "calls.uses"))
                .append('\n');
        write(text, tree.getRoot(), 0);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> status.setText(I18n.t("calls.exported", file.getName())),
                e -> Fx.error(I18n.t("calls.export"), e));
    }
}

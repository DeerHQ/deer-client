package deer.client.app.insight;

import deer.client.analysis.dashboard.Dashboard;
import deer.client.analysis.dashboard.DashboardStore;
import deer.client.analysis.dashboard.DashboardTemplates;
import deer.client.analysis.dashboard.Tile;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Insets;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * Le dashboard personali: una griglia di tessere, ognuna con la sua query di
 * sola lettura e il suo modo di mostrarla. In modifica le tessere si
 * spostano trascinando il titolo e si ridimensionano dall'angolo in basso a
 * destra (o con le frecce: Alt sposta, Maiuscole ridimensiona). Si salvano
 * come JSON nella configurazione, si importano e si esportano.
 *
 * <p>La cartella delle dashboard si legge e si scrive in sottofondo, un'azione
 * alla volta nell'ordine dei clic. Una risposta arrivata dopo che
 * l'utente ha fatto altro non cambia ciò che la finestra mostra.
 */
public final class DashboardWindow {
    /** Altezza di una riga della griglia. */
    static final double ROW_HEIGHT = 190;
    static final double GAP = 8;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DashboardStore store;
    private final Pane grid = new Pane();
    private final ComboBox<String> chooser = A11y.name(new ComboBox<>(), I18n.t("dash.choose"));
    private final ToggleButton editing = new ToggleButton(I18n.t("dash.editMode"));
    private final Spinner<Integer> columns = A11y.name(new Spinner<>(1, 12, 4), I18n.t("dash.columns"));
    private final Label status = new Label();
    private final List<TileView> views = new ArrayList<>();
    /** Vero finché non c'è una dashboard da mostrare: non c'è niente da modificare, salvare o eliminare. */
    private final BooleanProperty empty = new SimpleBooleanProperty(true);
    private Dashboard dashboard;
    private boolean dirty;
    /** Il primo salvataggio della dashboard mostrata, se non viene dall'archivio. */
    private Creation creation;
    /** La dashboard che si sta scrivendo, o null: chiudendo adesso non si perde. */
    private Dashboard saving;
    /** L'ultima cosa fatta dall'utente: la risposta a una precedente non si mostra. */
    private long asked;
    /** La dashboard scelta e non ancora letta, o null. */
    private String wanted;
    /** Vero mentre la finestra aggiorna l'elenco: non è una scelta dell'utente. */
    private boolean syncing;
    private boolean closed;
    private Stage stage;
    private TileView selected;

    private DashboardWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
        this.store = new DashboardStore(app.platform().directories().config());
    }

    /**
     * Apre le dashboard.
     *
     * @param profile la connessione proposta per le tessere nuove e i modelli, o {@code null}
     */
    public static DashboardWindow show(AppContext app, ConnectionProfile profile) {
        DashboardWindow already = OpenWindows.find(DashboardWindow.class, profile).orElse(null);
        if (already != null) {
            return already;
        }
        DashboardWindow w = new DashboardWindow(app, profile);
        w.open();
        OpenWindows.opened(w.stage, w, profile);
        return w;
    }

    Stage stage() {
        return stage;
    }

    List<TileView> views() {
        return List.copyOf(views);
    }

    Dashboard dashboard() {
        return dashboard;
    }

    private void open() {
        chooser.setPrefWidth(260);
        chooser.setOnAction(e -> choose(chooser.getValue()));
        Button add = new Button(I18n.t("dash.addTile"));
        add.setOnAction(e -> addTile());
        add.disableProperty().bind(editing.selectedProperty().not());
        Button newOne = new Button(I18n.t("dash.new"));
        newOne.setOnAction(e -> newDashboard());
        MenuButton templates = new MenuButton(I18n.t("dash.templates"));
        MenuItem server = new MenuItem(I18n.t("dash.template.server"));
        server.setOnAction(e -> template(true));
        MenuItem tables = new MenuItem(I18n.t("dash.template.tables"));
        tables.setOnAction(e -> template(false));
        templates.getItems().addAll(server, tables);
        templates.setDisable(profile == null);
        Button save = new Button(I18n.t("an.save"));
        save.setOnAction(e -> save());
        save.disableProperty().bind(empty);
        Button delete = new Button(I18n.t("an.delete"));
        delete.setOnAction(e -> delete());
        delete.disableProperty().bind(empty);
        Button importButton = new Button(I18n.t("dash.import"));
        importButton.setOnAction(e -> importFile());
        Button export = new Button(I18n.t("dash.export"));
        export.setOnAction(e -> exportFile());
        export.disableProperty().bind(empty);
        Button refresh = new Button(I18n.t("an.refresh"));
        refresh.setOnAction(e -> views.forEach(TileView::refresh));
        columns.setPrefWidth(70);
        columns.disableProperty().bind(empty);
        editing.disableProperty().bind(empty);
        columns.valueProperty().addListener((o, a, b) -> {
            if (dashboard != null && b != dashboard.columns()) {
                changed(new Dashboard(Dashboard.FORMAT, dashboard.name(), b, dashboard.tiles()));
                layout();
            }
        });
        editing.selectedProperty().addListener((o, a, b) -> {
            grid.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("editing"), b);
            status.setText(I18n.t(b ? "dash.editHint" : "dash.viewHint"));
        });
        ToolBar bar = new ToolBar(chooser, newOne, templates, save, delete, new Separator(), editing, add,
                deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.columns"), columns), columns, new Separator(), refresh,
                importButton, export);
        grid.getStyleClass().add("dashboard-grid");
        grid.widthProperty().addListener((o, a, b) -> layout());
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        status.getStyleClass().addAll("tool-status", "status-message");
        BorderPane root = new BorderPane(scroll, bar, null, status, null);
        BorderPane.setMargin(status, new Insets(4, 8, 4, 8));
        stage = AnalysisStyles.window(I18n.t("dash.title"), root, 1200, 800);
        stage.setOnHidden(e -> {
            closed = true;
            views.forEach(TileView::stop);
        });
        stage.setOnCloseRequest(e -> {
            if (dirty && dashboard != saving && !Fx.confirm(I18n.t("dash.title"), I18n.t("dash.unsaved"))) {
                e.consume();
            }
        });
        status.setText(I18n.t("dash.reading"));
        long mine = ++asked;
        Fx.onWhileAlive(turn(store::all), this, (w, all) -> w.opened(mine, all), (w, e) -> {
            if (mine == w.asked) {
                w.status.setText(AutomationTexts.fileError(e));
            }
        });
    }

    /** Un'azione sulla cartella, dopo quelle già chieste. Non deve catturare la finestra. */
    private <T> CompletableFuture<T> turn(FileTurns.Step<T> step) {
        return FileTurns.submit(app.writes(), store.folder(), step);
    }

    private void opened(long mine, List<Dashboard> all) {
        if (closed) {
            return;
        }
        names(all);
        if (mine != asked) {
            return;
        }
        if (!all.isEmpty()) {
            load(all.getFirst());
        } else if (profile != null) {
            template(true);
            // Proposta da qui, non scelta: chiudendo non c'è niente da perdere.
            dirty = false;
            if (dashboard == null) {
                status.setText("");
            }
        } else {
            loadNew(Dashboard.of(I18n.t("dash.defaultName"), 4, List.of()));
            editing.setSelected(true);
        }
    }

    /** L'elenco dei nomi, con quello mostrato o appena scelto anche se non è salvato. */
    private void names(List<Dashboard> all) {
        List<String> names = new ArrayList<>(all.stream().map(Dashboard::name).toList());
        String shown = wanted != null ? wanted : dashboard == null ? null : dashboard.name();
        if (shown != null && !names.contains(shown)) {
            names.add(shown);
        }
        syncing = true;
        try {
            chooser.getItems().setAll(names);
            chooser.setValue(shown);
        } finally {
            syncing = false;
        }
    }

    /** Apre la dashboard scelta nell'elenco quando è letta; intanto resta quella di prima. */
    private void choose(String name) {
        if (syncing || name == null || name.equals(wanted)) {
            return;
        }
        if (dashboard != null && name.equals(dashboard.name())) {
            keep();
            return;
        }
        long mine = ++asked;
        wanted = name;
        status.setText(I18n.t("dash.opening", name));
        DashboardStore files = store;
        Fx.onWhileAlive(turn(() -> files.byName(name)), this, (w, found) -> {
            if (!w.closed && mine == w.asked) {
                found.ifPresentOrElse(w::load, w::keep);
            }
        }, (w, e) -> {
            if (!w.closed && mine == w.asked) {
                w.keep();
                Fx.error(I18n.t("dash.title"), AutomationTexts.fileError(e));
            }
        });
    }

    /** L'utente resta sulla dashboard mostrata: quella scelta e non ancora arrivata non si apre più. */
    private void keep() {
        asked++;
        if (wanted == null) {
            return;
        }
        wanted = null;
        show(dashboard == null ? null : dashboard.name());
        status.setText(dashboard == null ? "" : I18n.t("dash.loaded", dashboard.name(), dashboard.tiles().size()));
    }

    private void show(String name) {
        syncing = true;
        try {
            if (name != null && !chooser.getItems().contains(name)) {
                chooser.getItems().add(name);
            }
            chooser.setValue(name);
        } finally {
            syncing = false;
        }
    }

    /** Una modifica dell'utente alla dashboard mostrata. */
    private void changed(Dashboard next) {
        keep();
        dashboard = next;
        dirty = true;
    }

    /** Mostra una dashboard, fermando le tessere di quella prima. */
    void load(Dashboard d) {
        views.forEach(TileView::stop);
        views.clear();
        grid.getChildren().clear();
        asked++;
        wanted = null;
        dashboard = d;
        creation = null;
        empty.set(false);
        dirty = false;
        columns.getValueFactory().setValue(d.columns());
        for (Tile t : d.tiles()) {
            TileView v = view(t);
            views.add(v);
            grid.getChildren().add(v);
            v.start();
        }
        show(d.name());
        status.setText(I18n.t("dash.loaded", d.name(), d.tiles().size()));
        layout();
    }

    private void loadNew(Dashboard d) {
        load(d);
        creation = new Creation();
    }

    private TileView view(Tile t) {
        TileView v = new TileView(app, t);
        Region handle = new Region();
        handle.getStyleClass().add("tile-resize");
        handle.setPrefSize(12, 12);
        handle.setMaxSize(12, 12);
        handle.visibleProperty().bind(editing.selectedProperty());
        handle.setManaged(false);
        v.getChildren().add(handle);
        v.layoutBoundsProperty().addListener((o, a, b) -> handle.relocate(b.getWidth() - 12, b.getHeight() - 12));
        double[] origin = new double[4];
        v.titleLabel().setOnMousePressed(e -> {
            if (editing.isSelected()) {
                // Durante il trascinamento non deve arrivare un'altra dashboard.
                keep();
                origin[0] = e.getSceneX();
                origin[1] = e.getSceneY();
                origin[2] = v.getLayoutX();
                origin[3] = v.getLayoutY();
                select(v);
            }
        });
        v.titleLabel().setOnMouseDragged(e -> {
            if (editing.isSelected()) {
                v.relocate(origin[2] + e.getSceneX() - origin[0], origin[3] + e.getSceneY() - origin[1]);
                v.toFront();
            }
        });
        v.titleLabel().setOnMouseReleased(e -> {
            if (editing.isSelected()) {
                Tile cur = current(v);
                place(v, cur.at(Math.max(0, (int) Math.round(v.getLayoutX() / cellWidth())),
                        Math.max(0, (int) Math.round(v.getLayoutY() / ROW_HEIGHT)), cur.columnSpan(), cur.rowSpan()));
            }
        });
        handle.setCursor(Cursor.SE_RESIZE);
        handle.setOnMousePressed(e -> {
            keep();
            e.consume();
        });
        handle.setOnMouseDragged(e -> {
            double w = Math.max(80, e.getSceneX() - v.localToScene(0, 0).getX());
            double h = Math.max(80, e.getSceneY() - v.localToScene(0, 0).getY());
            v.resize(w, h);
            e.consume();
        });
        handle.setOnMouseReleased(e -> {
            Tile cur = current(v);
            int cs = Math.max(1, (int) Math.round((v.getWidth() + GAP) / cellWidth()));
            int rs = Math.max(1, (int) Math.round((v.getHeight() + GAP) / ROW_HEIGHT));
            place(v, cur.at(cur.column(), cur.row(), cs, rs));
            e.consume();
        });
        v.setOnMouseClicked(e -> {
            if (editing.isSelected()) {
                select(v);
                if (e.getClickCount() == 2) {
                    editTile(v);
                }
            }
        });
        v.setOnKeyPressed(e -> {
            if (!editing.isSelected()) {
                return;
            }
            Tile cur = current(v);
            int dx = e.getCode() == KeyCode.LEFT ? -1 : e.getCode() == KeyCode.RIGHT ? 1 : 0;
            int dy = e.getCode() == KeyCode.UP ? -1 : e.getCode() == KeyCode.DOWN ? 1 : 0;
            if ((dx != 0 || dy != 0) && e.isAltDown()) {
                place(v, cur.at(Math.max(0, cur.column() + dx), Math.max(0, cur.row() + dy), cur.columnSpan(),
                        cur.rowSpan()));
                e.consume();
            } else if ((dx != 0 || dy != 0) && e.isShiftDown()) {
                place(v, cur.at(cur.column(), cur.row(), Math.max(1, cur.columnSpan() + dx),
                        Math.max(1, cur.rowSpan() + dy)));
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                editTile(v);
                e.consume();
            } else if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                removeTile(v);
                e.consume();
            }
        });
        javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();
        MenuItem edit = new MenuItem(I18n.t("an.edit"));
        edit.setOnAction(e -> editTile(v));
        MenuItem remove = new MenuItem(I18n.t("dash.removeTile"));
        remove.setOnAction(e -> removeTile(v));
        MenuItem refresh = new MenuItem(I18n.t("an.refresh"));
        refresh.setOnAction(e -> v.refresh());
        menu.getItems().addAll(refresh, edit, remove);
        v.setOnContextMenuRequested(e -> menu.show(v, e.getScreenX(), e.getScreenY()));
        return v;
    }

    private Tile current(TileView v) {
        return dashboard.tiles().stream().filter(t -> t.id().equals(v.tile().id())).findFirst().orElse(v.tile());
    }

    private void select(TileView v) {
        if (selected != null) {
            selected.getStyleClass().remove("tile-selected");
        }
        selected = v;
        v.getStyleClass().add("tile-selected");
        v.requestFocus();
    }

    /** Sposta o ridimensiona una tessera senza rileggerne i dati. */
    private void place(TileView v, Tile moved) {
        int maxColumn = Math.max(1, dashboard.columns());
        int cs = Math.min(moved.columnSpan(), maxColumn);
        int column = Math.min(moved.column(), maxColumn - cs);
        Tile fitted = moved.at(column, moved.row(), cs, moved.rowSpan());
        changed(dashboard.with(fitted));
        layout();
    }

    private double cellWidth() {
        return Math.max(120, grid.getWidth()) / Math.max(1, dashboard == null ? 4 : dashboard.columns());
    }

    private void layout() {
        if (dashboard == null) {
            return;
        }
        double cw = cellWidth();
        double bottom = 0;
        for (TileView v : views) {
            Tile t = current(v);
            double x = t.column() * cw + GAP / 2;
            double y = t.row() * ROW_HEIGHT + GAP / 2;
            double w = Math.min(t.columnSpan(), dashboard.columns()) * cw - GAP;
            double h = t.rowSpan() * ROW_HEIGHT - GAP;
            v.resizeRelocate(x, y, w, h);
            v.setPrefSize(w, h);
            bottom = Math.max(bottom, y + h);
        }
        grid.setMinHeight(bottom + GAP);
        grid.setPrefHeight(bottom + GAP);
    }

    private void addTile() {
        // Prima del dialogo: mentre è aperto non deve arrivare un'altra dashboard.
        keep();
        TileDialog.edit(app, null, profile == null ? null : profile.id(), dashboard.nextFreeRow()).ifPresent(t -> {
            changed(dashboard.with(t));
            TileView v = view(t);
            views.add(v);
            grid.getChildren().add(v);
            v.start();
            layout();
        });
    }

    private void editTile(TileView v) {
        keep();
        TileDialog.edit(app, current(v), null, 0).ifPresent(t -> {
            v.stop();
            views.remove(v);
            grid.getChildren().remove(v);
            changed(dashboard.with(t));
            TileView next = view(t);
            views.add(next);
            grid.getChildren().add(next);
            next.start();
            layout();
        });
    }

    private void removeTile(TileView v) {
        v.stop();
        views.remove(v);
        grid.getChildren().remove(v);
        changed(dashboard.without(v.tile().id()));
        layout();
    }

    private void newDashboard() {
        keep();
        askName(I18n.t("dash.defaultName")).ifPresent(name -> {
            long mine = ++asked;
            DashboardStore files = store;
            var checked = FileTurns.read(app.writes(), files.folder(), () -> {
                files.requireNewName(name);
                return Dashboard.of(name, 4, List.of());
            });
            Fx.onWhileAlive(checked, this, (w, next) -> {
                if (!w.closed && mine == w.asked) {
                    w.loadNew(next);
                    w.dirty = true;
                    w.editing.setSelected(true);
                }
            }, (w, e) -> {
                if (!w.closed && mine == w.asked) {
                    Fx.error(I18n.t("dash.title"), AutomationTexts.fileError(e));
                }
            });
        });
    }

    /** Carica uno dei due modelli sulla connessione della finestra. */
    void template(boolean server) {
        if (profile == null) {
            return;
        }
        Optional<DatabasePlugin> plugin = app.plugins().byId(profile.driverId());
        if (plugin.isEmpty()) {
            Fx.info(I18n.t("dash.title"), I18n.t("dash.noPlugin"));
            return;
        }
        Dashboard d = server ? DashboardTemplates.server(plugin.get(), profile.id(), profile.name(),
                AutomationTexts::template)
                : DashboardTemplates.tables(plugin.get(), profile.id(), profile.name(),
                        AutomationTexts::template);
        loadNew(d);
        dirty = true;
        if (d.tiles().isEmpty()) {
            status.setText(I18n.t("dash.templateEmpty", PluginNames.of(plugin.get())));
        }
    }

    private void save() {
        if (dashboard == null) {
            return;
        }
        Dashboard saved = dashboard;
        saving = saved;
        DashboardStore files = store;
        Creation firstSave = creation;
        status.setText(I18n.t("dash.saving", saved.name()));
        CompletableFuture<Optional<List<Dashboard>>> done = turn(() -> {
            if (firstSave != null && !firstSave.saved) {
                files.create(saved);
                firstSave.saved = true;
            } else {
                files.save(saved);
            }
            try {
                return Optional.of(files.all());
            } catch (IOException e) {
                // Salvata è salvata: resta l'elenco di prima.
                return Optional.empty();
            }
        });
        Fx.onWhileAlive(done, this, (w, all) -> {
            w.written(saved);
            if (w.closed) {
                return;
            }
            // Una modifica fatta intanto non è nel file.
            if (w.dashboard == saved) {
                w.dirty = false;
            }
            all.ifPresent(w::names);
            w.status.setText(I18n.t("dash.saved", saved.name()));
        }, (w, e) -> {
            w.written(saved);
            w.status.setText("");
        });
        failed(done);
    }

    /** La scrittura è finita, bene o male; se intanto se n'è chiesta un'altra si aspetta quella. */
    private void written(Dashboard saved) {
        if (saving == saved) {
            saving = null;
        }
    }

    private void delete() {
        // Prima della domanda: mentre è aperta non deve arrivare un'altra dashboard.
        keep();
        if (dashboard == null || !Fx.confirm(I18n.t("an.delete"), I18n.t("dash.deleteConfirm", dashboard.name()))) {
            return;
        }
        String name = dashboard.name();
        DashboardStore files = store;
        Creation firstSave = creation;
        long mine = ++asked;
        status.setText(I18n.t("dash.deleting", name));
        CompletableFuture<List<Dashboard>> done = turn(() -> {
            if (firstSave == null || firstSave.saved) {
                files.delete(name);
            }
            return files.all();
        });
        Fx.onWhileAlive(done, this, (w, all) -> {
            if (w.closed) {
                return;
            }
            if (mine == w.asked) {
                if (all.isEmpty()) {
                    w.loadNew(Dashboard.of(I18n.t("dash.defaultName"), 4, List.of()));
                } else {
                    w.load(all.getFirst());
                }
            }
            w.names(all);
        }, (w, e) -> w.status.setText(""));
        failed(done);
    }

    /** Un errore si mostra anche se intanto la finestra si è chiusa. */
    private static void failed(CompletableFuture<?> done) {
        Fx.on(done, ok -> { }, e -> Fx.error(I18n.t("dash.title"), AutomationTexts.fileError(e)));
    }

    private void importFile() {
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File f = FileDialogs.open(FileDialogs.Kind.IMPORT, fc, stage);
        if (f == null) {
            return;
        }
        String title = I18n.t("dash.import");
        var read = app.fileWork().run(title, f.toPath(), null, () -> DashboardStore.read(f.toPath()));
        Fx.on(read, d -> { }, e -> Fx.error(title, AutomationTexts.fileError(e)));
        Fx.onWhileAlive(read, this, (w, d) -> {
            w.loadNew(d);
            w.dirty = true;
            w.status.setText(I18n.t("dash.imported", d.name()));
        }, (w, e) -> { });
    }

    private void exportFile() {
        keep();
        if (dashboard == null) {
            return;
        }
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        fc.setInitialFileName(dashboard.name().replaceAll("[^\\p{L}\\p{N} ._-]", "_") + ".json");
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, fc, stage);
        if (f == null) {
            return;
        }
        String title = I18n.t("dash.export");
        Dashboard shown = dashboard;
        var written = app.fileWork().run(title, f.toPath(), null, () -> {
            DashboardStore.export(shown, f.toPath());
            return f.getName();
        });
        Fx.on(written, name -> { }, e -> Fx.error(title, AutomationTexts.fileError(e)));
        Fx.onWhileAlive(written, this, (w, name) -> w.status.setText(I18n.t("dash.exported", name)), (w, e) -> { });
    }

    private Optional<String> askName(String proposal) {
        TextInputDialog d = new TextInputDialog(proposal);
        d.setTitle(I18n.t("dash.new"));
        d.setHeaderText(null);
        d.setContentText(I18n.t("dash.name"));
        if (Fx.owner() != null) {
            d.initOwner(Fx.owner());
        }
        return d.showAndWait().map(String::strip).filter(s -> !s.isEmpty());
    }

    /** Appartiene a una sola bozza; il valore si legge e scrive nella coda della cartella. */
    private static final class Creation {
        private boolean saved;
    }
}

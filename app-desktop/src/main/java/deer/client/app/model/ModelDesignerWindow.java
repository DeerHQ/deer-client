package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.ModelCheck;
import deer.client.analysis.model.ModelFile;
import deer.client.analysis.model.ModelReverse;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.DocumentSaving;
import deer.client.app.save.FileTurns;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErDiagramView;
import deer.client.app.widgets.ErTable;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.WindowEvent;

/**
 * Il progettista del modello logico (ADR 0024): si disegna prima del
 * database, sul diagramma ER di sempre. Entità, attributi con tipi astratti,
 * chiavi, indici, relazioni con la cardinalità e note; annulla e ripeti per
 * ogni modifica; il modello si salva in un file {@code .deermodel} adatto a
 * Git. Da qui si scrive il DDL per ogni motore (con l'anteprima e
 * l'esecuzione confermata), si confronta il modello con un database con lo
 * script di allineamento, si ricava un modello da uno schema che esiste, e
 * il diagramma si esporta in PNG, SVG e PDF.
 */
public final class ModelDesignerWindow {
    private final AppContext app;
    private final ErDiagramPane pane;
    private final ModelHistory history = new ModelHistory();
    private final Label status = new Label();
    private final Button undo = new Button(I18n.t("model.undo"));
    private final Button redo = new Button(I18n.t("model.redo"));
    private final Button edit = new Button(I18n.t("model.entity.editButton"));
    private final Button delete = new Button(I18n.t("model.entity.delete"));
    private DataModel model = DataModel.empty(I18n.t("model.untitled"));
    /** Le finestre di confronto aperte su questo modello. */
    private final List<ModelCompareWindow> comparisons = new ArrayList<>();
    /** Le anteprime del DDL aperte su questo modello. */
    private final List<ModelDdlWindow> previews = new ArrayList<>();
    private Path file;
    private String savedJson;
    /** L'ultimo salvataggio chiesto e il modello che porta. */
    private CompletableFuture<Boolean> lastSave;
    private String lastSaveJson;
    private Stage stage;
    private final DocumentSaving<DataModel> saving;
    /** Cresce a ogni apertura chiesta e a ogni modello sostituito: una lettura superata si scarta. */
    private long loads;

    private ModelDesignerWindow(AppContext app) {
        this.app = app;
        this.pane = new ErDiagramPane(app.fileWork());
        this.saving = new DocumentSaving<>(app.writes(), javafx.application.Platform::runLater, ModelFile::write);
    }

    /** Apre il progettista con un modello vuoto. */
    public static ModelDesignerWindow show(AppContext app) {
        ModelDesignerWindow w = new ModelDesignerWindow(app);
        w.open();
        return w;
    }

    private void open() {
        Button create = button(I18n.t("model.new"), I18n.t("model.newTip"), this::newModel);
        Button openFile = button(I18n.t("model.open"), I18n.t("model.openTip"), this::chooseAndLoad);
        Button save = button(I18n.t("model.save"), I18n.t("model.saveTip"), () -> save(false));
        Button saveAs = button(I18n.t("model.saveAs"), I18n.t("model.saveAsTip"), () -> save(true));
        Button entity = Icons.with(button(I18n.t("model.entity.add"), I18n.t("model.entity.addTip"),
                () -> editEntity(null)), Icon.TABLE);
        edit.setTooltip(new Tooltip(I18n.t("model.entity.editTip")));
        edit.setOnAction(e -> editSelected());
        delete.setTooltip(new Tooltip(I18n.t("model.entity.deleteTip")));
        delete.setOnAction(e -> deleteSelected());
        Button relation = button(I18n.t("model.rel.add"), I18n.t("model.rel.addTip"), this::addRelationship);
        Button relations = button(I18n.t("model.rels.button"), I18n.t("model.rels.tip"), this::editRelationships);
        undo.setTooltip(new Tooltip(I18n.t("model.undoTip")));
        undo.setOnAction(e -> undo());
        redo.setTooltip(new Tooltip(I18n.t("model.redoTip")));
        redo.setOnAction(e -> redo());
        Button ddl = Icons.with(button(I18n.t("model.ddl"), I18n.t("model.ddlTip"), this::openDdl), Icon.EXPORT);
        Button compare = Icons.with(button(I18n.t("model.compare"), I18n.t("model.compareTip"), this::openCompare),
                Icon.DIFF);
        Button reverse = button(I18n.t("model.reverse"), I18n.t("model.reverseTip"), this::chooseReverse);
        ToolBar bar = new ToolBar(create, openFile, save, saveAs, new Separator(), entity, edit, delete, relation,
                relations, new Separator(), undo, redo, new Separator(), ddl, compare, reverse);
        deer.client.app.ui.WholeButtons.keep(bar.getItems());
        bar.getStyleClass().add("model-toolbar");

        ErDiagramView view = pane.getView();
        pane.setExportName("modello");
        pane.setOnOpenTable(t -> editEntity(model.entity(t.id()).orElse(null)));
        view.setOnLayoutChanged(this::layoutChanged);
        view.selectedTableProperty().addListener((o, a, b) -> updateButtons());
        status.getStyleClass().addAll("tool-status", "status-message");
        BorderPane root = new BorderPane(pane, bar, null, status, null);
        root.setPadding(new Insets(0, 0, 4, 0));
        stage = AnalysisStyles.window(I18n.t("model.title", model.name()), root, 1200, 780);
        stage.getScene().getAccelerators().put(new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN),
                this::undo);
        stage.getScene().getAccelerators().put(new KeyCodeCombination(KeyCode.Z, KeyCombination.SHORTCUT_DOWN,
                KeyCombination.SHIFT_DOWN), this::redo);
        stage.getScene().getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN),
                () -> save(false));
        stage.setOnCloseRequest(e -> {
            if (!mayClose()) {
                e.consume();
            }
        });
        savedJson = ModelFile.toJson(model);
        refresh();
    }

    /** Vero se la finestra può chiudersi: senza modifiche, o dopo aver chiesto. */
    private boolean mayClose() {
        if (lastSave != null && !lastSave.isDone() && ModelFile.toJson(model()).equals(lastSaveJson)) {
            // Il salvataggio chiesto ha già tutto: si aspetta quello, non si chiede se scartare.
            var done = lastSave;
            boolean left = Fx.waitOrLeave(done, stage, I18n.t("model.title", model.name()),
                    I18n.t("model.close.saving", model.name()));
            return left || done.getNow(false) && !dirty();
        }
        return !dirty() || Fx.confirm(I18n.t("model.title", model.name()), I18n.t("model.discardConfirm"));
    }

    // ------------------------------------------------------------------ stato

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Il diagramma con la sua barra. */
    public ErDiagramPane pane() {
        return pane;
    }

    /** Il modello com'è adesso, con le posizioni e le note del diagramma. */
    public DataModel model() {
        ErDiagramView view = pane.getView();
        return ModelDiagram.withLayout(model, view.getPositions(), view.getNotes());
    }

    /** Il file del modello, se è stato salvato o aperto. */
    public Optional<Path> file() {
        return Optional.ofNullable(file);
    }

    /**
     * Vero se il modello ha modifiche che non sono nel file e che nessun salvataggio in
     * attesa ci sta portando.
     */
    public boolean dirty() {
        return differs(ModelFile.toJson(model()), savedJson, lastSave, lastSaveJson);
    }

    /**
     * Il confronto di {@link #dirty()}: finché un salvataggio è in attesa vale ciò che
     * finirà nel file, non ciò che c'è adesso.
     */
    static boolean differs(String current, String saved, CompletableFuture<?> lastSave, String lastSaved) {
        return !current.equals(lastSave != null && !lastSave.isDone() ? lastSaved : saved);
    }

    /**
     * Vero se sostituendo il modello si può perdere qualcosa: anche ciò che un
     * salvataggio non ha ancora scritto, perché può fallire.
     */
    private boolean atRisk() {
        return dirty() || !ModelFile.toJson(model()).equals(savedJson);
    }

    /**
     * Applica una modifica al modello e la registra nell'annulla. Una
     * modifica che lascia il modello uguale non conta.
     */
    public void change(UnaryOperator<DataModel> edit) {
        DataModel before = model();
        DataModel after = edit.apply(before);
        if (after == null || after.equals(before)) {
            return;
        }
        history.record(before);
        model = placeNew(before, after);
        refresh();
    }

    /** Annulla l'ultima modifica; falso se non c'è niente da annullare. */
    public boolean undo() {
        if (!history.canUndo()) {
            return false;
        }
        model = history.undo(model());
        refresh();
        return true;
    }

    /** Ripete l'ultima modifica annullata; falso se non c'è. */
    public boolean redo() {
        if (!history.canRedo()) {
            return false;
        }
        model = history.redo(model());
        refresh();
        return true;
    }

    /** Sostituisce il modello e dimentica l'annulla, per un modello nuovo, aperto o ricavato. */
    public void replace(DataModel next, Path from, boolean saved) {
        history.clear();
        loads++;
        saving.forget();
        lastSave = null;
        model = next;
        file = from;
        refresh();
        savedJson = saved ? ModelFile.toJson(model()) : null;
        updateStatus();
    }

    /** Le entità nuove senza posizione vanno a destra delle altre, se le altre ne hanno una. */
    private static DataModel placeNew(DataModel before, DataModel after) {
        Map<String, Point2D> placed = ModelDiagram.positions(before);
        if (placed.isEmpty()) {
            return after;
        }
        double right = placed.values().stream().mapToDouble(Point2D::getX).max().orElse(0);
        double top = placed.values().stream().mapToDouble(Point2D::getY).min().orElse(0);
        double[] x = {right};
        return after.mapEntities(e -> {
            if (e.x() != null && e.y() != null) {
                return e;
            }
            x[0] += 320;
            return e.at(x[0], top);
        });
    }

    private void refresh() {
        ErDiagramView view = pane.getView();
        var notation = view.getNotation();
        String selected = view.getSelectedTable() == null ? null : view.getSelectedTable().id();
        pane.setModel(ModelDiagram.toEr(model));
        view.setNotation(notation);
        view.applyLayout(ModelDiagram.positions(model), ModelDiagram.notes(model));
        if (selected != null && model.entity(selected).isPresent()) {
            view.select(model.entity(selected).get().name());
        }
        updateButtons();
        updateStatus();
        // Uno script scritto dal modello di prima non si esegue più.
        List.copyOf(comparisons).forEach(ModelCompareWindow::modelChanged);
        List.copyOf(previews).forEach(ModelDdlWindow::modelChanged);
    }

    /** Una tabella spostata non si annulla; una nota aggiunta, cambiata o tolta sì. */
    private void layoutChanged() {
        ErDiagramView view = pane.getView();
        DataModel next = ModelDiagram.withLayout(model, view.getPositions(), view.getNotes());
        if (!next.notes().equals(model.notes())) {
            history.record(model);
        }
        model = next;
        updateButtons();
        updateStatus();
    }

    private void updateButtons() {
        undo.setDisable(!history.canUndo());
        redo.setDisable(!history.canRedo());
        boolean none = pane.getView().getSelectedTable() == null;
        edit.setDisable(none);
        delete.setDisable(none);
    }

    private void updateStatus() {
        if (stage == null) {
            return;
        }
        boolean dirty = savedJson == null || dirty();
        stage.setTitle(I18n.t("model.title", model.name()) + (dirty ? " *" : ""));
        List<String> problems = problems(model);
        String where = file == null ? I18n.t("model.notSaved") : file.toString();
        status.setText(I18n.t("model.status", model.entities().size(), model.relationships().size(),
                model.notes().size(), where) + (problems.isEmpty() ? ""
                : "  ·  " + I18n.t("model.problems", problems.size(), problems.getFirst())));
    }

    // ------------------------------------------------------------------ azioni

    private void newModel() {
        if (atRisk() && !Fx.confirm(I18n.t("model.new"), I18n.t("model.discardConfirm"))) {
            return;
        }
        // Vuoto, non c'è niente da perdere: non si segna come modificato.
        replace(DataModel.empty(I18n.t("model.untitled")), null, true);
    }

    private void editEntity(Entity entity) {
        ModelDialogs.entity(stage, model(), entity).ifPresent(next -> change(m -> next));
    }

    private void editSelected() {
        ErTable t = pane.getView().getSelectedTable();
        if (t != null) {
            editEntity(model.entity(t.id()).orElse(null));
        }
    }

    private void deleteSelected() {
        ErTable t = pane.getView().getSelectedTable();
        if (t != null) {
            change(m -> m.withoutEntity(t.id()));
        }
    }

    private void addRelationship() {
        ErTable t = pane.getView().getSelectedTable();
        ModelDialogs.relationship(stage, model(), null, t == null ? null : t.id()).ifPresent(next -> change(m -> next));
    }

    private void editRelationships() {
        ModelDialogs.relationships(stage, model()).ifPresent(next -> change(m -> next));
    }

    /** Apre l'anteprima del DDL. */
    public ModelDdlWindow openDdl() {
        if (!checked()) {
            return null;
        }
        ModelDdlWindow window = ModelDdlWindow.show(app, this::model);
        previews.add(window);
        window.stage().addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> previews.remove(window));
        return window;
    }

    /** Apre il confronto con un database. */
    public ModelCompareWindow openCompare() {
        if (!checked()) {
            return null;
        }
        ModelCompareWindow window = ModelCompareWindow.show(app, this::model);
        comparisons.add(window);
        window.stage().addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> comparisons.remove(window));
        return window;
    }

    /** I problemi del modello nella lingua dell'interfaccia, uno per riga. */
    static List<String> problems(DataModel model) {
        return ModelCheck.issues(model).stream().map(ExplanationTexts::text).toList();
    }

    private boolean checked() {
        List<String> problems = problems(model);
        if (problems.isEmpty() && !model.entities().isEmpty()) {
            return true;
        }
        Fx.error(I18n.t("model.title", model.name()), problems.isEmpty() ? I18n.t("model.empty")
                : String.join("\n", problems));
        return false;
    }

    // ------------------------------------------------------------------ file

    private FileChooser chooser(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("model.files"),
                "*." + ModelFile.EXTENSION));
        if (file != null && file.getParent() != null) {
            chooser.setInitialDirectory(file.getParent().toFile());
        }
        return chooser;
    }

    private void chooseAndLoad() {
        if (atRisk() && !Fx.confirm(I18n.t("model.open"), I18n.t("model.discardConfirm"))) {
            return;
        }
        File f = FileDialogs.open(FileDialogs.Kind.OTHER, chooser(I18n.t("model.open")), stage);
        if (f != null) {
            load(f.toPath());
        }
    }

    /**
     * Apre un file {@code .deermodel}, letto fuori dal thread JavaFX. Vale
     * l'ultima richiesta; se intanto il modello è stato modificato, prima di
     * sostituirlo si chiede di nuovo.
     *
     * @return finisce sul thread JavaFX: vero se il modello è stato aperto
     */
    public CompletableFuture<Boolean> load(Path path) {
        long asked = ++loads;
        String before = ModelFile.toJson(model());
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        // La finestra chiusa non resta in memoria ad aspettare il disco.
        Fx.onWhileAlive(FileTurns.submit(app.writes(), path, () -> ModelFile.read(path)), this, (window, read) -> {
            if (asked != window.loads || !window.stage.isShowing()
                    || !before.equals(ModelFile.toJson(window.model())) && window.atRisk()
                            && !Fx.confirm(I18n.t("model.open"), I18n.t("model.discardConfirm"))) {
                done.complete(false);
                return;
            }
            window.replace(read, path, true);
            done.complete(true);
        }, (window, e) -> {
            if (asked == window.loads) {
                Fx.error(I18n.t("model.open"), e);
            }
            done.complete(false);
        });
        return done;
    }

    private void save(boolean choose) {
        Path target = saving.pending().orElse(file);
        if (choose || target == null) {
            FileChooser chooser = chooser(I18n.t("model.saveAs"));
            String base = model.name().isBlank() ? "modello" : model.name().replaceAll("[\\\\/:*?\"<>|]", "_");
            chooser.setInitialFileName(base + "." + ModelFile.EXTENSION);
            File f = FileDialogs.save(FileDialogs.Kind.OTHER, chooser, stage);
            if (f == null) {
                return;
            }
            target = f.getName().endsWith("." + ModelFile.EXTENSION) ? f.toPath()
                    : f.toPath().resolveSibling(f.getName() + "." + ModelFile.EXTENSION);
        }
        save(target);
    }

    /**
     * Salva il modello nel file, in forma canonica: il modello si legge adesso, il
     * file si scrive fuori dal thread JavaFX.
     *
     * @return finisce sul thread JavaFX: vero se il file è stato scritto
     */
    public CompletableFuture<Boolean> save(Path path) {
        List<String> problems = problems(model);
        if (!problems.isEmpty()) {
            Fx.error(I18n.t("model.save"), String.join("\n", problems));
            return CompletableFuture.completedFuture(false);
        }
        DataModel current = model();
        model = current;
        // La scrittura non deve tenere viva la finestra chiusa; il suo errore si dice comunque.
        var window = new java.lang.ref.WeakReference<>(this);
        lastSaveJson = ModelFile.toJson(current);
        lastSave = saving.save(path, current, (written, saved) -> {
            ModelDesignerWindow open = window.get();
            if (open != null) {
                open.file = written;
                open.savedJson = ModelFile.toJson(saved);
                open.updateStatus();
            }
        }, e -> Fx.error(I18n.t("model.save"), e));
        // Fallito, il modello torna da salvare anche nella barra di stato.
        lastSave.thenRun(() -> {
            ModelDesignerWindow open = window.get();
            if (open != null) {
                open.updateStatus();
            }
        });
        return lastSave;
    }

    // ------------------------------------------------------------------ dal database

    private void chooseReverse() {
        ModelTarget target = new ModelTarget(app);
        var dialog = ModelDialogs.dialog(stage, I18n.t("model.reverseTitle"));
        Label hint = new Label(I18n.t("model.reverseHint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");
        VBox box = new VBox(10, target.node(), hint);
        box.setPadding(new Insets(8));
        box.setPrefWidth(640);
        dialog.getDialogPane().setContent(box);
        Optional<ButtonType> b = dialog.showAndWait();
        if (b.isEmpty() || b.get() != ButtonType.OK || target.profile.getValue() == null) {
            return;
        }
        if (atRisk() && !Fx.confirm(I18n.t("model.reverseTitle"), I18n.t("model.discardConfirm"))) {
            return;
        }
        Fx.on(reverse(target.profile.getValue(), target.schemaRef()), r -> {
            if (!r.notes().isEmpty()) {
                Fx.info(I18n.t("model.reverseTitle"), I18n.t("model.reverseWarnings", r.notes().size()) + "\n\n"
                        + r.notes().stream().map(ExplanationTexts::text)
                                .collect(java.util.stream.Collectors.joining("\n")));
            }
        }, e -> Fx.error(I18n.t("model.reverseTitle"), e));
    }

    /**
     * Ricava il modello dallo schema e lo mette nel progettista, al posto di
     * quello che c'era (senza chiedere: lo chiede chi chiama).
     */
    public CompletableFuture<ModelReverse.Result> reverse(ConnectionProfile profile, SchemaRef ref) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElse(null);
        if (plugin == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("model.noPlugin",
                    profile.driverId())));
        }
        String name = ref.schema() != null ? ref.schema() : ref.catalog() != null ? ref.catalog() : profile.name();
        CompletableFuture<ModelReverse.Result> out = new CompletableFuture<>();
        Fx.on(ModelTarget.tables(app, profile, ref), tables -> {
            ModelReverse.Result r = ModelReverse.fromTables(name, tables, plugin);
            replace(r.model(), null, false);
            pane.getView().relayout();
            out.complete(r);
        }, out::completeExceptionally);
        return out;
    }

    private static Button button(String text, String tip, Runnable action) {
        Button b = new Button(text);
        b.setTooltip(new Tooltip(tip));
        b.setOnAction(e -> action.run());
        return b;
    }
}

package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.ItemDifference;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.ScriptDestination;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Il confronto tra il modello e uno schema di una connessione
 * ({@link ModelCompare}): l'elenco delle differenze, tabella per tabella, e
 * lo script che allinea il database al modello. Lo script si esegue solo
 * dalla finestra delle azioni SQL, dopo la conferma; dopo l'esecuzione il
 * confronto si ripete.
 */
public final class ModelCompareWindow {
    private final AppContext app;
    private final Supplier<DataModel> model;
    private final ModelTarget target;
    private final CheckBox drops = new CheckBox(I18n.t("model.compare.drops"));
    private final Label summary = new Label();
    private final ListView<String> differences = new ListView<>();
    private final TextArea script = new TextArea();
    private final Button compare = new Button(I18n.t("model.compare.run"));
    private final Button apply = new Button(I18n.t("model.compare.apply"));
    private final Label scriptTarget = new Label();
    private ModelCompare.Comparison last;
    /** La connessione e lo schema dell'ultimo esito: lo script vale solo lì. */
    private ConnectionProfile lastProfile;
    private SchemaRef lastSchema;
    /** Il numero dell'ultimo confronto: l'esito di uno più vecchio, o di scelte cambiate, si scarta. */
    private int request;
    private boolean reading;
    /** Vero se c'era un esito, o stava arrivando, e il modello o una scelta sono cambiati. */
    private boolean outdated;
    private Stage stage;

    private ModelCompareWindow(AppContext app, Supplier<DataModel> model) {
        this.app = app;
        this.model = model;
        this.target = new ModelTarget(app);
    }

    static ModelCompareWindow show(AppContext app, Supplier<DataModel> model) {
        ModelCompareWindow w = new ModelCompareWindow(app, model);
        w.open();
        return w;
    }

    private void open() {
        A11y.name(differences, I18n.t("model.compare.differences"));
        A11y.name(script, I18n.t("model.compare.script"));
        differences.setPlaceholder(new Label(I18n.t("model.compare.none")));
        script.setEditable(false);
        script.getStyleClass().addAll("output", "feature-code");
        compare.setOnAction(e -> Fx.on(compare(), c -> { }, err -> {
            if (!Fx.cancelled(err)) {
                Fx.error(I18n.t("model.compare.title"), err);
            }
        }));
        compare.disableProperty().bind(target.incomplete());
        apply.setDisable(true);
        apply.setOnAction(e -> apply());
        // Lo script vale per le scelte e il modello con cui è stato scritto.
        target.profile.valueProperty().addListener((o, a, b) -> discard());
        target.schema.valueProperty().addListener((o, a, b) -> discard());
        drops.selectedProperty().addListener((o, a, b) -> {
            boolean again = last != null || reading;
            discard();
            if (again && !compare.isDisabled()) {
                compare.fire();
            }
        });
        summary.getStyleClass().add("feature-subtitle");
        summary.setText(I18n.t("model.compare.choose"));
        HBox top = new HBox(8, target.node(), drops, compare);
        top.setAlignment(Pos.CENTER_LEFT);
        Label scriptTitle = new Label(I18n.t("model.compare.script"));
        scriptTitle.getStyleClass().add("feature-subtitle");
        scriptTarget.setId("script-target");
        scriptTarget.setWrapText(true);
        scriptTarget.setMinHeight(Region.USE_PREF_SIZE);
        VBox right = new VBox(6, scriptTitle, scriptTarget, script, apply);
        showScriptTarget();
        VBox.setVgrow(script, javafx.scene.layout.Priority.ALWAYS);
        SplitPane split = new SplitPane(differences, right);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.42);
        BorderPane root = new BorderPane(split, new VBox(8, top, summary), null, null, null);
        BorderPane.setMargin(split, new Insets(8, 0, 0, 0));
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(I18n.t("model.compare.title"), root, 1080, 640);
        stage.getScene().setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Sceglie la connessione del confronto. */
    public void choose(ConnectionProfile profile) {
        target.choose(profile);
    }

    /** Vero quando lo schema della connessione scelta è stato letto. */
    boolean schemaReady() {
        return target.schema.getValue() != null;
    }

    /** La scelta di connessione e schema. */
    ModelTarget target() {
        return target;
    }

    /** L'ultimo esito; {@code null} se non c'è, o se il modello o una scelta sono cambiati da allora. */
    public ModelCompare.Comparison last() {
        return last;
    }

    /** Il modello è cambiato: lo script scritto da quello di prima non vale più. */
    void modelChanged() {
        discard();
    }

    /** Toglie l'esito e lo script, e scarta quello di un confronto ancora in corso. */
    private void discard() {
        outdated |= last != null || reading;
        request++;
        reading = false;
        last = null;
        lastProfile = null;
        lastSchema = null;
        differences.getItems().clear();
        script.clear();
        apply.setDisable(true);
        summary.setText(I18n.t(outdated ? "model.compare.changed" : "model.compare.choose"));
        showScriptTarget();
    }

    /** Dice quale database cambia lo script mostrato. */
    private void showScriptTarget() {
        scriptTarget.setText(last == null ? "" : I18n.t("features.compare.scriptTarget",
                ScriptDestination.name(app, lastProfile, lastSchema)));
        scriptTarget.setVisible(last != null);
        scriptTarget.setManaged(last != null);
    }

    /**
     * Legge lo schema scelto e lo confronta con il modello. Va chiamato dal thread JavaFX.
     *
     * @return l'esito; annullato se nel frattempo il modello o una scelta cambiano
     */
    public CompletableFuture<ModelCompare.Comparison> compare() {
        ConnectionProfile p = target.profile.getValue();
        DatabasePlugin plugin = target.plugin().orElse(null);
        if (p == null || plugin == null || target.schema.getValue() == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("model.compare.choose")));
        }
        SchemaRef ref = target.schemaRef();
        DataModel m = model.get();
        boolean withDrops = drops.isSelected();
        discard();
        outdated = false;
        int mine = request;
        reading = true;
        summary.setText(I18n.t("model.target.reading"));
        CompletableFuture<ModelCompare.Comparison> out = new CompletableFuture<>();
        var comparison = ModelTarget.metadata(app, p).thenCompose(md -> ModelTarget
                .tables(md, ref, plugin.modelsColumnGeneration())
                .thenCombine(md.viewColumnUsage(ref.schema()), (tables, views) ->
                        ModelCompare.compare(m, tables, plugin, ref.catalog(), ref.schema(), withDrops, views)));
        Fx.on(comparison, c -> {
            if (mine != request) {
                out.cancel(false);
                return;
            }
            reading = false;
            try {
                lastProfile = p;
                lastSchema = ref;
                show(c);
                out.complete(c);
            } catch (RuntimeException e) {
                summary.setText(Fx.message(e));
                out.completeExceptionally(e);
            }
        }, e -> {
            if (mine != request) {
                out.cancel(false);
                return;
            }
            reading = false;
            summary.setText(Fx.message(e));
            out.completeExceptionally(e);
        });
        return out;
    }

    private void show(ModelCompare.Comparison c) {
        last = c;
        var r = c.result();
        summary.setText(c.isEmpty() ? I18n.t("model.compare.same", r.count(Change.SAME))
                : I18n.t("model.compare.summary", r.count(Change.ADDED), r.count(Change.REMOVED),
                        r.count(Change.CHANGED), r.count(Change.SAME)));
        List<String> lines = new ArrayList<>();
        for (TableDifference t : r.differences()) {
            lines.add(symbol(t.change()) + " " + t.name());
            for (ItemDifference d : t.items()) {
                lines.add("      " + symbol(d.change()) + " " + d.name() + (d.source().isEmpty() ? ""
                        : "  " + I18n.t("model.compare.model", d.source())) + (d.target().isEmpty() ? ""
                        : "  " + I18n.t("model.compare.database", d.target())));
            }
        }
        c.typeLimits().forEach(limit -> lines.add("⚠ " + ExplanationTexts.text(limit)));
        differences.getItems().setAll(lines);
        script.setText(c.script());
        apply.setDisable(c.script().isBlank());
        showScriptTarget();
    }

    private static String symbol(Change c) {
        return switch (c) {
            case ADDED -> "+";
            case REMOVED -> "−";
            case CHANGED -> "~";
            case SAME -> "=";
        };
    }

    /** Mostra lo script ed eseguilo sulla connessione che è stata confrontata, non su un'altra. */
    void apply() {
        if (last == null || last.script().isBlank()) {
            return;
        }
        Optional<ConnectionProfile> destination = ScriptDestination.find(app, I18n.t("model.compare.title"),
                lastProfile);
        if (destination.isEmpty()) {
            target.reload();
            discard();
            return;
        }
        ConnectionProfile p = destination.get();
        Optional<String> rejection = app.plugins().byId(p.driverId())
                .flatMap(plugin -> ModelDdlWindow.rejection(last.rejected(), plugin));
        if (rejection.isPresent()) {
            Fx.error(I18n.t("model.compare.apply"), rejection.get());
            return;
        }
        SqlActionDialog.show(app, p, SqlActionDialog.Request.of(I18n.t("model.compare.apply"),
                I18n.t("model.ddl.runHeader", p.name()), last.script()), null, () -> compare.fire());
    }
}

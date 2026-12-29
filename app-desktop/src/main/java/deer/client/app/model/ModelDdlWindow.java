package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelSchema;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.SqlComment;
import java.io.File;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * L'anteprima del DDL del modello per un motore scelto, con i tipi del
 * motore: si legge, si copia, si salva in un file. Per eseguirlo si sceglie
 * una connessione: il DDL si riscrive per il suo motore e il suo schema e
 * passa dalla finestra delle azioni SQL, che lo mostra ancora e chiede la
 * conferma nominando la connessione. Niente si esegue da solo.
 */
public final class ModelDdlWindow {
    private final AppContext app;
    private final Supplier<DataModel> model;
    private final ComboBox<DatabasePlugin> engine = new ComboBox<>();
    private final TextField schema = new TextField();
    private final TextArea preview = new TextArea();
    /** Che cosa del modello il motore rifiuta, non può creare o può rifiutare: nascosta se crea tutto. */
    private final Label limits = new Label();
    private final ModelTarget target;
    private final Button run = new Button(I18n.t("model.ddl.run"));
    private Stage stage;

    private ModelDdlWindow(AppContext app, Supplier<DataModel> model) {
        this.app = app;
        this.model = model;
        this.target = new ModelTarget(app);
    }

    static ModelDdlWindow show(AppContext app, Supplier<DataModel> model) {
        ModelDdlWindow w = new ModelDdlWindow(app, model);
        w.open();
        return w;
    }

    private void open() {
        A11y.name(engine, I18n.t("model.ddl.engine"));
        A11y.name(schema, I18n.t("model.ddl.schema"));
        A11y.name(preview, I18n.t("model.ddl.preview"));
        engine.getItems().setAll(app.plugins().all().stream()
                .sorted(Comparator.comparing(PluginNames::of, String.CASE_INSENSITIVE_ORDER)).toList());
        engine.setConverter(ModelDialogs.converter(PluginNames::of));
        // Il motore proposto è quello della prima connessione salvata.
        engine.setValue(app.connections().all().stream().findFirst()
                .flatMap(c -> app.plugins().byId(c.driverId()))
                .orElse(engine.getItems().isEmpty() ? null : engine.getItems().getFirst()));
        schema.setPromptText(I18n.t("model.ddl.schemaPrompt"));
        schema.setPrefColumnCount(12);
        preview.setEditable(false);
        preview.getStyleClass().addAll("output", "feature-code");
        preview.setWrapText(false);
        VBox.setVgrow(preview, Priority.ALWAYS);
        engine.valueProperty().addListener((o, a, b) -> render());
        schema.textProperty().addListener((o, a, b) -> render());
        target.profile.valueProperty().addListener((o, a, b) -> follow());
        target.schema.valueProperty().addListener((o, a, b) -> follow());
        Button copy = new Button(I18n.t("model.ddl.copy"));
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(preview.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button saveSql = new Button(I18n.t("model.ddl.saveSql"));
        saveSql.setOnAction(e -> saveSql());
        run.setOnAction(e -> execute(null));
        run.disableProperty().bind(target.incomplete());
        HBox top = new HBox(8, ModelDialogs.label(I18n.t("model.ddl.engine"), engine), engine,
                ModelDialogs.label(I18n.t("model.ddl.schema"), schema), schema, copy, saveSql);
        top.setAlignment(Pos.CENTER_LEFT);
        Label runTitle = new Label(I18n.t("model.ddl.runTitle"));
        runTitle.getStyleClass().add("feature-subtitle");
        HBox bottom = new HBox(8, target.node(), run);
        bottom.setAlignment(Pos.CENTER_LEFT);
        limits.getStyleClass().add("feature-problems");
        limits.setWrapText(true);
        limits.setMinHeight(Region.USE_PREF_SIZE);
        limits.managedProperty().bind(limits.visibleProperty());
        VBox root = new VBox(10, top, limits, preview, runTitle, bottom);
        root.setPadding(new Insets(10));
        stage = AnalysisStyles.window(I18n.t("model.ddl.title", model.get().name()), root, 980, 640);
        stage.getScene().setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
        render();
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Sceglie il motore per l'anteprima. */
    public void setEngine(String pluginId) {
        engine.getItems().stream().filter(p -> p.id().equals(pluginId)).findFirst().ifPresent(engine::setValue);
    }

    /** Il DDL mostrato. */
    public String ddl() {
        return preview.getText();
    }

    /** L'avviso su ciò che il motore non può creare; vuoto se crea tutto. */
    String limits() {
        return limits.isVisible() ? limits.getText() : "";
    }

    /** La scelta della connessione dove eseguire. */
    ModelTarget target() {
        return target;
    }

    /** Con una connessione scelta, l'anteprima segue il suo motore e il suo schema. */
    private void follow() {
        target.plugin().ifPresent(engine::setValue);
        SchemaRef ref = target.schemaRef();
        schema.setText(ref.schema() == null ? "" : ref.schema());
    }

    private void render() {
        DatabasePlugin p = engine.getValue();
        limits.setVisible(false);
        if (p == null) {
            preview.setText("");
            return;
        }
        try {
            preview.setText(ModelSchema.ddl(model.get(), p, null, schema.getText().strip()));
            int missing = ModelSchema.limits(model.get(), p).size();
            limits.setText(Stream.of(rejection(ModelSchema.rejected(model.get(), p), p).stream(),
                    missing == 0 ? Stream.<String>of()
                            : Stream.of(I18n.t("model.ddl.limits", PluginNames.of(p), missing)),
                    p.createTableCaveat().stream().map(ExplanationTexts::text)).flatMap(s -> s)
                    .collect(Collectors.joining("\n")));
            limits.setVisible(!limits.getText().isEmpty());
        } catch (RuntimeException e) {
            preview.setText(SqlComment.text(Fx.message(e)));
        }
    }

    /** Le righe dell'elenco nella domanda: il resto si legge nello script. */
    private static final int SHOWN_LIMITS = 12;

    /** Le parti da cambiare prima di eseguire, una per riga; vuoto se il motore non rifiuta niente. */
    static Optional<String> rejection(List<Explanation> rejected, DatabasePlugin plugin) {
        return rejected.isEmpty() ? Optional.empty()
                : Optional.of(I18n.t("model.ddl.rejected", PluginNames.of(plugin), list(rejected)));
    }

    private static String list(List<Explanation> parts) {
        String list = parts.stream().limit(SHOWN_LIMITS).map(x -> "• " + ExplanationTexts.text(x))
                .collect(Collectors.joining("\n"));
        return parts.size() <= SHOWN_LIMITS ? list
                : list + "\n" + I18n.t("model.ddl.limitsMore", parts.size() - SHOWN_LIMITS);
    }

    /** Il modello è cambiato: l'anteprima e gli avvisi si riscrivono. */
    void modelChanged() {
        render();
    }

    /** Vero se il motore crea tutto il modello, o se l'utente accetta di crearlo senza ciò che manca. */
    boolean accepts(DatabasePlugin plugin) {
        List<Explanation> missing = ModelSchema.limits(model.get(), plugin);
        if (missing.isEmpty()) {
            return true;
        }
        String ask = I18n.t("model.ddl.limitsAsk", PluginNames.of(plugin), list(missing));
        return Fx.confirm(I18n.t("model.ddl.runTitle"), plugin.createTableCaveat()
                .map(c -> ask + "\n\n" + ExplanationTexts.text(c)).orElse(ask));
    }

    /**
     * Esegue il DDL sulla connessione scelta passando dalla finestra delle
     * azioni SQL, che chiede la conferma. Se il motore non può creare tutto
     * il modello lo chiede prima, vincolo per vincolo; se ne rifiuta una parte
     * dice quale e non esegue niente.
     *
     * @param done chiamato dopo un'esecuzione riuscita, o {@code null}
     */
    void execute(Runnable done) {
        ConnectionProfile p = target.profile.getValue();
        DatabasePlugin plugin = target.plugin().orElse(null);
        if (p == null || plugin == null || target.schema.getValue() == null) {
            return;
        }
        Optional<String> rejection;
        try {
            rejection = rejection(ModelSchema.rejected(model.get(), plugin), plugin);
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("model.ddl.runTitle"), e);
            return;
        }
        if (rejection.isPresent()) {
            Fx.error(I18n.t("model.ddl.runTitle"), rejection.get());
            return;
        }
        if (!accepts(plugin)) {
            return;
        }
        SchemaRef ref = target.schemaRef();
        String sql = ModelSchema.ddl(model.get(), plugin, ref.catalog(), ref.schema());
        SqlActionDialog.show(app, p, SqlActionDialog.Request.of(I18n.t("model.ddl.runTitle"),
                I18n.t("model.ddl.runHeader", p.name()), sql), null, done);
    }

    private void saveSql() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("model.ddl.saveSql"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("model.ddl.sqlFiles"), "*.sql"));
        DatabasePlugin p = engine.getValue();
        chooser.setInitialFileName((model.get().name().isBlank() ? "modello" : model.get().name())
                .replaceAll("[\\\\/:*?\"<>|]", "_") + (p == null ? "" : "-" + p.id()) + ".sql");
        File f = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (f == null) {
            return;
        }
        app.fileWork().write(I18n.t("model.ddl.saveSql"), f.toPath(), preview.getText(), () -> { });
    }
}

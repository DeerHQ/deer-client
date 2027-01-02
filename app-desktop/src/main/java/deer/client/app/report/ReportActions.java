package deer.client.app.report;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.print.PrintDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlFlavor;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.stage.FileChooser;

/**
 * Report e moduli: si disegnano, si salvano in un file e si eseguono sulla
 * connessione di chi li apre. Aprirli non esegue nulla.
 */
public final class ReportActions {
    private ReportActions() {}

    /** Apre il disegno di un report o di un modulo, partendo dalla query dell'editor. */
    public static void create(String query) {
        ReportDesigner.show(ReportDefinition.of("", query, List.of(), List.of()));
    }

    /** Apre nel disegno una definizione salvata. */
    public static void edit(AppContext app) {
        File file = choose(false, "JSON", "*.json");
        if (file != null) {
            load(app, file.toPath(), ReportDesigner::show);
        }
    }

    /** Chiede i parametri, legge i dati e mostra l'anteprima da cui si salva o si stampa. */
    public static void run(AppContext app, ConnectionProfile profile) {
        open(app, profile, (definition, file) -> {
            SqlFlavor flavor = flavor(app, profile);
            FormInputs inputs = new FormInputs(definition, definition.parameterNames(flavor), (sql, combo) ->
                    Fx.on(app.sessions().connect(profile)
                            .thenCompose(s -> new ReportRunner(s, profile, flavor).query(sql, Map.of())),
                            r -> combo.getItems().setAll(r.rows().stream().map(row -> row.getFirst()).toList()),
                            e -> Fx.error(I18n.t("report.title"), e)));
            Map<String, String> values = Map.of();
            if (!definition.parameterNames(flavor).isEmpty()) {
                Dialog<ButtonType> dialog = new Dialog<>();
                dialog.setTitle(I18n.t("report.title"));
                dialog.getDialogPane().setContent(inputs.pane);
                dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
                if (Fx.mainWindow() != null) {
                    dialog.initOwner(Fx.mainWindow());
                }
                if (dialog.showAndWait().filter(x -> x == ButtonType.OK).isEmpty()) {
                    return;
                }
                if (inputs.problem().isPresent()) {
                    Fx.error(I18n.t("report.title"), inputs.problem().get());
                    return;
                }
                values = inputs.values();
            }
            generate(app, profile, definition, values);
        });
    }

    /** I dati si leggono con una finestrella che permette di annullare. */
    private static void generate(AppContext app, ConnectionProfile profile, ReportDefinition definition,
            Map<String, String> values) {
        SqlFlavor flavor = flavor(app, profile);
        String total = I18n.t("report.total");
        AtomicReference<ReportRunner> runner = new AtomicReference<>();
        boolean[] cancelled = {false};
        Dialog<ButtonType> waiting = new Dialog<>();
        waiting.setTitle(I18n.t("report.title"));
        waiting.getDialogPane().setContent(new Label(I18n.t("report.running")));
        waiting.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        if (Fx.mainWindow() != null) {
            waiting.initOwner(Fx.mainWindow());
        }
        boolean[] finished = {false};
        waiting.setOnHidden(e -> {
            if (!finished[0]) {
                cancelled[0] = true;
                if (runner.get() != null) {
                    runner.get().cancel();
                }
            }
        });
        waiting.show();
        CompletableFuture<List<ReportData.Part>> reading = app.sessions().connect(profile).thenCompose(s -> {
            runner.set(new ReportRunner(s, profile, flavor));
            return runner.get().parts(definition, values, total);
        });
        Fx.on(reading, parts -> {
            finished[0] = true;
            waiting.close();
            if (!cancelled[0]) {
                preview(app, profile, definition, values, parts);
            }
        }, e -> {
            finished[0] = true;
            waiting.close();
            if (!cancelled[0]) {
                Fx.error(I18n.t("report.title"), e);
            }
        });
    }

    private static void preview(AppContext app, ConnectionProfile profile, ReportDefinition definition, Map<String, String> values,
            List<ReportData.Part> parts) {
        var texts = ReportOutput.texts(definition, values);
        String page = I18n.t("print.page");
        Button other = new Button(I18n.t("report.saveOther"));
        other.setOnAction(e -> {
            File file = choose(true, "HTML, Excel", "*.html", "*.xlsx");
            if (file != null) {
                Fx.on(CompletableFuture.runAsync(() -> {
                    try {
                        ReportOutput.write(file.toPath(), texts, parts, page);
                    } catch (IOException x) {
                        throw new UncheckedIOException(x);
                    }
                }, app.background()), done -> Fx.info(I18n.t("report.title"), I18n.t("print.saved", file.getName())),
                        x -> Fx.error(I18n.t("report.title"), x));
            }
        });
        // L'anteprima salva e stampa: la conferma viene prima.
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
            return;
        }
        PrintDialog.show(app.background(), List.of(), false,
                options -> ReportOutput.pdf(texts, parts, page, options), List.of(other,
                        deer.client.app.admin.ProtectedRead.badge(() -> new ConnectionProfile[] {profile})));
    }

    /** La finestra di solo uso. */
    public static void form(AppContext app, ConnectionProfile profile) {
        open(app, profile, (definition, file) -> FormWindow.show(app, profile, definition, file,
                flavor(app, profile)));
    }

    /** La finestra di solo uso di un file dato all'avvio. */
    public static void form(AppContext app, ConnectionProfile profile, Path file) {
        load(app, file, definition -> FormWindow.show(app, profile, definition, file, flavor(app, profile)));
    }

    private static void load(AppContext app, Path file, java.util.function.Consumer<ReportDefinition> then) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return ReportDefinition.read(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), then::accept, e -> Fx.error(I18n.t("report.title"), e));
    }

    private static void open(AppContext app, ConnectionProfile profile,
            java.util.function.BiConsumer<ReportDefinition, Path> then) {
        File file = choose(false, "JSON", "*.json");
        if (file != null) {
            load(app, file.toPath(), definition -> then.accept(definition, file.toPath()));
        }
    }

    private static SqlFlavor flavor(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId()).orElseThrow().flavor();
    }

    private static File choose(boolean save, String name, String... patterns) {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(name, patterns));
        return save ? FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.mainWindow())
                : FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, Fx.mainWindow());
    }
}

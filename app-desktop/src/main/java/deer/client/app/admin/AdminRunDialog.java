package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.objects.ShownValue;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import deer.client.db.SqlComment;
import deer.client.db.admin.AdminStatement;
import deer.client.engine.AdminExecutor;
import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.beans.Observable;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;

/**
 * La finestra di ogni azione dell'amministrazione: un modulo facoltativo,
 * l'anteprima dell'SQL che si aggiorna mentre si scrive, «Esegui» che chiede
 * conferma nominando la connessione e l'ambiente, l'esecuzione in background
 * su una connessione propria ({@link AdminExecutor}) con l'output del server
 * che arriva riga per riga, e «Interrompi».
 *
 * <p>Le istruzioni con un segreto (la password di un utente) si mostrano con
 * la maschera: nell'anteprima, nella conferma, nell'output e negli errori.
 * Per loro «Apri nell'editor SQL» non c'è, perché porterebbe il segreto in un
 * testo che si salva e finisce nella cronologia.
 */
public final class AdminRunDialog {

    /**
     * Una richiesta.
     *
     * @param title titolo della finestra
     * @param header testo sopra il modulo
     * @param form il modulo, o {@code null}
     * @param statements le istruzioni, ricalcolate quando cambia una delle dipendenze; un
     *     {@link IllegalArgumentException} diventa un commento nell'anteprima
     * @param dependencies i valori del modulo da cui dipendono le istruzioni
     */
    public record Request(String title, String header, Node form, Supplier<List<AdminStatement>> statements,
            List<Observable> dependencies, Extras extras) {
        /** Copia le dipendenze. */
        public Request {
            dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
        }

        /** Una richiesta senza aggiunte. */
        public Request(String title, String header, Node form, Supplier<List<AdminStatement>> statements,
                List<Observable> dependencies) {
            this(title, header, form, statements, dependencies, Extras.NONE);
        }

        /** Una richiesta senza modulo, con l'SQL già scritto e senza segreti. */
        public static Request of(String title, String header, List<String> sql) {
            List<AdminStatement> list = AdminStatement.of(sql);
            return new Request(title, header, null, () -> list, List.of());
        }
    }

    /**
     * Ciò che alcune finestre aggiungono.
     *
     * @param warning un avviso che chiede una seconda conferma, propria; vuoto senza
     * @param runnable falso spegne «Esegui»: l'anteprima si può solo leggere o salvare
     * @param progress la riga di avanzamento, chiesta ogni pochi secondi durante l'esecuzione, o {@code null}
     * @param interruptible vero se chiudere l'applicazione interrompe l'esecuzione
     * @param check un controllo sul database prima di eseguire: il suo avviso, se non vuoto, si aggiunge alla
     *     conferma; {@code null} senza
     */
    public record Extras(Supplier<String> warning, java.util.function.BooleanSupplier runnable,
            Supplier<CompletableFuture<String>> progress, boolean interruptible,
            Supplier<CompletableFuture<String>> check) {
        /** Senza controllo. */
        public Extras(Supplier<String> warning, java.util.function.BooleanSupplier runnable,
                Supplier<CompletableFuture<String>> progress, boolean interruptible) {
            this(warning, runnable, progress, interruptible, null);
        }

        /** Nessuna aggiunta. */
        public static final Extras NONE = new Extras(() -> "", () -> true, null, false);
    }

    /** Le esecuzioni in corso che la chiusura dell'applicazione interromperebbe. */
    private static final java.util.Set<AdminRunDialog> INTERRUPTIBLE = new java.util.HashSet<>();

    /** Vero se chiudere l'applicazione interromperebbe un'operazione. */
    public static boolean interruptibleRunning() {
        return !INTERRUPTIBLE.isEmpty();
    }

    /** Segna un programma avviato da questa finestra, che la chiusura dell'applicazione fermerebbe. */
    public void holdInterruptible(boolean running) {
        if (running) {
            INTERRUPTIBLE.add(this);
        } else {
            INTERRUPTIBLE.remove(this);
        }
    }

    private void confirm(List<AdminStatement> list, String found) {
        String text = String.join("\n", list.stream().map(AdminStatement::shown).toList());
        String ahead = found.isEmpty() ? "" : found + "\n\n";
        if (Fx.confirm(request.title(), ahead + deer.client.app.objects.SqlActionDialog.confirmRun(app, profile)
                + "\n\n" + text)) {
            String warning = request.extras().warning().get();
            if (warning.isEmpty() || Fx.confirm(request.title(), warning)) {
                execute(list);
            }
        }
    }

    /** Le istruzioni calcolate dal modulo, o il perché non ci sono. */
    private record Computed(List<AdminStatement> statements, String problem) {}

    private static AdminRunDialog last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Request request;
    private final Runnable done;
    private final ShownValue<Computed> shown;
    private final Stage stage;
    private final CodeArea preview = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sqlPreview"));
    private final TextArea output = new TextArea();
    private final Label status = new Label();
    private final Button run = new Button(I18n.t("objects.run"));
    private final Button stop = new Button(I18n.t("admin.run.stop"));
    private final Button editor = new Button(I18n.t("object.openInEditor"));
    private final SqlFlavor flavor;
    private final CompletableFuture<Integer> finished = new CompletableFuture<>();
    private volatile AdminExecutor running;
    private boolean started;

    private AdminRunDialog(AppContext app, ConnectionProfile profile, Request request, Consumer<String> openInEditor,
            Runnable done) {
        this.app = app;
        this.profile = profile;
        this.request = request;
        this.done = done;
        this.flavor = app.plugins().byId(profile.driverId()).map(p -> p.flavor()).orElse(SqlFlavor.STANDARD);
        preview.setEditable(false);
        preview.getStyleClass().addAll("sql-editor", "object-sql-preview");
        VirtualizedScrollPane<CodeArea> previewScroll = new VirtualizedScrollPane<>(preview);
        output.setEditable(false);
        output.getStyleClass().addAll("output", "mono");
        A11y.name(output, I18n.t("admin.run.output"));
        output.setPromptText(I18n.t("admin.run.outputEmpty"));
        Label previewLabel = new Label(I18n.t("objects.sqlPreview"));
        previewLabel.getStyleClass().add("object-form-title");
        Label outputLabel = new Label(I18n.t("admin.run.output"));
        outputLabel.getStyleClass().add("object-form-title");
        VBox top = new VBox(6, previewLabel, previewScroll);
        VBox.setVgrow(previewScroll, Priority.ALWAYS);
        VBox bottom = new VBox(6, outputLabel, output);
        VBox.setVgrow(output, Priority.ALWAYS);
        SplitPane split = new SplitPane(top, bottom);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.55);
        VBox.setVgrow(split, Priority.ALWAYS);

        stop.setDisable(true);
        stop.setOnAction(e -> {
            AdminExecutor x = running;
            if (x != null) {
                x.cancel();
                status.setText(I18n.t("admin.run.stopping"));
            }
        });
        Button close = new Button(I18n.t("admin.run.close"));
        close.setCancelButton(true);
        close.setOnAction(e -> stageHide());
        run.setDefaultButton(true);
        run.setOnAction(e -> {
            List<AdminStatement> list = shownStatements();
            if (list.isEmpty() || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
                return;
            }
            var check = request.extras().check();
            if (check == null) {
                confirm(list, "");
                return;
            }
            run.setDisable(true);
            status.setText(I18n.t("rls.checking"));
            Fx.on(check.get(), found -> {
                run.setDisable(false);
                status.setText(found);
                confirm(list, found);
            }, error -> {
                run.setDisable(false);
                status.setText(Fx.message(error));
            });
        });
        editor.setOnAction(e -> {
            if (openInEditor != null) {
                openInEditor.accept(String.join("\n", shownStatements().stream().map(AdminStatement::sql).toList()) + "\n");
            }
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, editor, spacer, stop, run, close);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        if (openInEditor == null) {
            buttons.getChildren().remove(editor);
        }
        if (profile.readOnly()) {
            buttons.getChildren().remove(run);
            status.setText(I18n.t("objects.readOnlyConnection"));
        }
        status.getStyleClass().add("muted");
        status.setWrapText(true);

        VBox root = new VBox(10);
        root.setPadding(new Insets(12));
        if (request.header() != null && !request.header().isBlank()) {
            Label header = new Label(request.header());
            header.setWrapText(true);
            header.getStyleClass().add("object-form-title");
            root.getChildren().add(header);
        }
        if (request.form() != null) {
            root.getChildren().add(request.form());
        }
        root.getChildren().addAll(split, status, buttons);
        this.shown = new ShownValue<>(this::compute, request.dependencies(), this::showPreview);
        this.stage = AdminWindows.open(request.title(), root, 780, 620);
        stage.setOnHidden(e -> {
            AdminExecutor x = running;
            if (x != null) {
                x.cancel();
            }
        });
    }

    /**
     * Apre la finestra.
     *
     * @param openInEditor apre l'SQL in un editor della connessione, o {@code null}
     * @param done chiamato sul thread JavaFX dopo un'esecuzione riuscita, o {@code null}
     */
    public static AdminRunDialog show(AppContext app, ConnectionProfile profile, Request request,
            Consumer<String> openInEditor, Runnable done) {
        last = new AdminRunDialog(app, profile, request, openInEditor, done);
        return last;
    }

    /** L'ultima finestra aperta, per le prove. */
    public static AdminRunDialog last() {
        return last;
    }

    /** Il testo dell'anteprima. */
    public String previewText() {
        return preview.getText();
    }

    /** L'output dell'esecuzione. */
    public String outputText() {
        return output.getText();
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Completo quando l'esecuzione finisce: con il numero di istruzioni riuscite, o con l'errore. */
    public CompletableFuture<Integer> finished() {
        return finished;
    }

    /** Ricalcola l'anteprima, per esempio dopo aver cambiato il modulo da codice. */
    public void refresh() {
        shown.refresh();
    }

    private Computed compute() {
        try {
            return new Computed(request.statements().get(), "");
        } catch (IllegalArgumentException | UnsupportedOperationException e) {
            return new Computed(List.of(), SqlComment.text(Fx.message(e)));
        }
    }

    private void showPreview(Computed now) {
        List<AdminStatement> list = now.statements();
        boolean ok = !list.isEmpty();
        String text = ok ? String.join("\n", list.stream().map(AdminStatement::shown).toList()) : now.problem();
        preview.replaceText(text);
        if (!text.isEmpty()) {
            preview.setStyleSpans(0, SqlHighlighter.highlight(text, flavor));
        }
        run.setDisable(!ok || !request.extras().runnable().getAsBoolean() || started && running != null);
        boolean secret = list.stream().anyMatch(AdminStatement::hasSecret);
        editor.setDisable(!ok || secret);
        editor.setTooltip(secret ? new Tooltip(I18n.t("admin.run.secretNoEditor")) : null);
        if (!started && !profile.readOnly()) {
            status.setText(ok ? I18n.t("admin.run.ready", list.size()) : "");
        }
    }

    /** Aggiunge un testo all'output, per esempio un registro letto dal server. */
    public void append(String text) {
        output.appendText(text.endsWith("\n") ? text : text + "\n");
    }

    private void follow() {
        if (request.extras().progress() == null) {
            return;
        }
        javafx.animation.PauseTransition pause = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(2));
        pause.setOnFinished(e -> {
            if (running == null) {
                return;
            }
            Fx.on(request.extras().progress().get(), line -> {
                if (running != null && !line.isEmpty()) {
                    status.setText(line);
                }
                pause.play();
            }, ex -> { });
        });
        pause.play();
    }

    /** Esegue senza chiedere conferma: la conferma l'ha già data l'utente (o la prova). */
    public void runConfirmed() {
        execute(shownStatements());
    }

    private void execute(List<AdminStatement> list) {
        if (list.isEmpty() || profile.readOnly()) {
            return;
        }
        started = true;
        run.setDisable(true);
        stop.setDisable(false);
        output.clear();
        status.setText(I18n.t("admin.run.running", list.size()));
        CompletableFuture<Integer> result = app.sessions().connect(profile).thenCompose(s -> {
            AdminExecutor x = s.admin();
            running = x;
            if (request.extras().interruptible()) {
                Platform.runLater(() -> INTERRUPTIBLE.add(this));
            }
            Platform.runLater(this::follow);
            return x.run(list, true, line -> Platform.runLater(() -> output.appendText(line + "\n")));
        });
        Fx.on(result, n -> {
            running = null;
            INTERRUPTIBLE.remove(this);
            stop.setDisable(true);
            run.setDisable(false);
            status.setText(I18n.t("admin.run.done", n));
            if (done != null) {
                done.run();
            }
            finished.complete(n);
        }, e -> {
            running = null;
            INTERRUPTIBLE.remove(this);
            stop.setDisable(true);
            run.setDisable(false);
            String message = Fx.message(e);
            output.appendText("✗ " + message + "\n");
            status.setText(I18n.t("admin.run.failed"));
            finished.completeExceptionally(e);
        });
    }

    /** Le istruzioni che l'anteprima mostra: sono quelle che si eseguono. */
    private List<AdminStatement> shownStatements() {
        return shown.get().statements();
    }

    private void stageHide() {
        if (stage != null) {
            stage.hide();
        }
    }
}

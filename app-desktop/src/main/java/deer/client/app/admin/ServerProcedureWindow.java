package deer.client.app.admin;

import deer.client.app.ui.A11y;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.objects.SqlActionDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ServerProcedure;
import deer.client.db.admin.ServerProcedure.Kind;
import deer.client.db.admin.ServerProcedure.Step;
import deer.client.engine.DatabaseSession;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputControl;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Una procedura su più server: una connessione per ruolo, i requisiti di tutti
 * prima di cominciare, i passi in ordine con ripresa dal punto dell'errore,
 * lo script diviso per server e i comandi per tornare indietro.
 */
final class ServerProcedureWindow {
    private final AppContext app;
    private final ServerProcedure plan;
    private final Consumer<String> openInEditor;
    private final List<ComboBox<ConnectionProfile>> servers = new ArrayList<>();
    private final List<TextInputControl> inputs = new ArrayList<>();
    private final TextArea output = new TextArea();
    private final Label status = new Label();
    private final Button run = new Button(I18n.t("plan.run"));
    /** I passi già a posto e, fra questi, quelli eseguiti da qui: gli unici da annullare. */
    private final Set<Integer> done = new HashSet<>();
    private final Set<Integer> executed = new HashSet<>();
    private List<Step> steps = List.of();
    private String last = "";
    private boolean missing;
    /** Vero solo se l'ultima esecuzione è arrivata in fondo senza requisiti mancanti. */
    private boolean completed;
    private Stage stage;

    private ServerProcedureWindow(AppContext app, ServerProcedure plan, Consumer<String> openInEditor) {
        this.app = app;
        this.plan = plan;
        this.openInEditor = openInEditor;
    }

    static void show(AppContext app, ConnectionProfile profile, ServerProcedure plan, Consumer<String> openInEditor) {
        new ServerProcedureWindow(app, plan, openInEditor).build(profile);
    }

    private void build(ConnectionProfile current) {
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        List<ConnectionProfile> same = app.sqlConnections().stream()
                .filter(p -> p.driverId().equals(current.driverId())).toList();
        int row = 0;
        for (var role : plan.roles()) {
            ComboBox<ConnectionProfile> box = new ComboBox<>();
            box.getItems().setAll(same);
            box.setConverter(new StringConverter<>() {
                @Override
                public String toString(ConnectionProfile p) {
                    return p == null ? "" : p.name();
                }

                @Override
                public ConnectionProfile fromString(String name) {
                    return null;
                }
            });
            if (servers.isEmpty()) {
                same.stream().filter(p -> p.id().equals(current.id())).findFirst().ifPresent(box::setValue);
            }
            String label = ExplanationTexts.text(role);
            A11y.name(box, label);
            box.valueProperty().addListener((o, a, b) -> reset());
            servers.add(box);
            form.addRow(row++, new Label(label), box);
        }
        for (var field : plan.fields()) {
            TextInputControl input = field.secret() ? new PasswordField() : new TextField();
            String label = ExplanationTexts.text(field.label());
            A11y.name(input, label);
            input.textProperty().addListener((o, a, b) -> reset());
            inputs.add(input);
            form.addRow(row++, new Label(label), input);
            GridPane.setHgrow(input, Priority.ALWAYS);
        }
        Label note = new Label(ExplanationTexts.text(plan.note()));
        note.setWrapText(true);
        output.setEditable(false);
        output.getStyleClass().addAll("output", "mono");
        A11y.name(output, I18n.t("admin.run.output"));
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        run.setOnAction(e -> start());
        Button script = new Button(I18n.t("plan.script"));
        script.setOnAction(e -> {
            if (compute()) {
                openInEditor.accept(ServerProcedure.script(steps, names()));
            }
        });
        Button undo = new Button(I18n.t("plan.undo"));
        undo.setOnAction(e -> {
            String text = ServerProcedure.undo(steps, executed, names());
            if (text.isEmpty()) {
                status.setText(I18n.t("plan.nothingToUndo"));
            } else {
                openInEditor.accept(text);
            }
        });
        script.setDisable(openInEditor == null);
        undo.setDisable(openInEditor == null);
        Button save = new Button(I18n.t("plan.saveOutcome"));
        save.setOnAction(e -> saveOutcome());
        VBox root = new VBox(8, note, form, new FlowPane(8, 6, run, script, undo, save), output, status);
        root.setPadding(new Insets(12));
        VBox.setVgrow(output, Priority.ALWAYS);
        stage = AdminWindows.open(ExplanationTexts.text(plan.title()), root, 780, 660);
        HelpContext.tag(stage, HelpTopic.SERVER_TOOLS);
    }

    private void reset() {
        completed = false;
        done.clear();
        executed.clear();
        steps = List.of();
    }

    private List<String> names() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < servers.size(); i++) {
            ConnectionProfile p = servers.get(i).getValue();
            names.add(ExplanationTexts.text(plan.roles().get(i)) + (p == null ? "" : " (" + p.name() + ")"));
        }
        return names;
    }

    /** Data, server, valori scritti ed esito in un file: una prova non completata resta «non riuscita». */
    private void saveOutcome() {
        java.io.File file = deer.client.app.shell.FileDialogs.save(deer.client.app.shell.FileDialogs.Kind.EXPORT,
                new javafx.stage.FileChooser(), stage);
        if (file == null) {
            return;
        }
        StringBuilder text = new StringBuilder(ExplanationTexts.text(plan.title())).append('\n')
                .append(java.time.OffsetDateTime.now()).append('\n').append(String.join(", ", names()))
                .append('\n');
        for (int i = 0; i < inputs.size(); i++) {
            if (!plan.fields().get(i).secret()) {
                text.append(ExplanationTexts.text(plan.fields().get(i).label())).append(": ")
                        .append(inputs.get(i).getText()).append('\n');
            }
        }
        text.append(I18n.t(completed ? "plan.outcome.ok" : "plan.outcome.no")).append("\n\n")
                .append(output.getText()).append(status.getText()).append('\n');
        String content = text.toString();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return java.nio.file.Files.writeString(file.toPath(), content);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), path -> status.setText(I18n.t("plan.saved", file.getName())),
                e -> status.setText(Fx.message(e)));
    }

    /** I passi dai valori scritti; falso, con il motivo, se ne manca uno. */
    private boolean compute() {
        for (int i = 0; i < inputs.size(); i++) {
            if (!plan.fields().get(i).optional() && inputs.get(i).getText().isBlank()) {
                status.setText(ExplanationTexts.text(deer.client.db.admin.ToolText.REQUIRED.text()) + " "
                        + ExplanationTexts.text(plan.fields().get(i).label()));
                return false;
            }
        }
        try {
            steps = plan.steps().apply(inputs.stream().map(TextInputControl::getText).toList());
            return true;
        } catch (IllegalArgumentException e) {
            status.setText(Fx.message(e));
            return false;
        }
    }

    private void start() {
        if (!compute() || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
            return;
        }
        StringBuilder ask = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            ConnectionProfile p = servers.get(step.role()).getValue();
            if (p == null) {
                status.setText(I18n.t("plan.choose", ExplanationTexts.text(plan.roles().get(step.role()))));
                return;
            }
            if (step.kind() == Kind.RUN && !done.contains(i)) {
                String off = InstanceWindow.offReason(p);
                if (off != null) {
                    status.setText(p.name() + ": " + off);
                    return;
                }
                ask.append(SqlActionDialog.confirmRun(app, p)).append('\n').append(step.sql()).append("\n\n");
            }
        }
        if (!ask.isEmpty() && !Fx.confirm(ExplanationTexts.text(plan.title()), ask.toString())) {
            return;
        }
        run.setDisable(true);
        missing = false;
        completed = false;
        last = "";
        status.setText("");
        next(0);
    }

    private void next(int i) {
        // Tutti i requisiti si controllano; al primo passo che modifica, se ne manca uno ci si ferma.
        if (i == steps.size() || steps.get(i).kind() == Kind.RUN && missing) {
            run.setDisable(false);
            completed = !missing;
            status.setText(I18n.t(missing ? "plan.checkFailed" : "plan.done"));
            return;
        }
        Step step = steps.get(i);
        ConnectionProfile p = servers.get(step.role()).getValue();
        String head = ExplanationTexts.text(step.title()) + " · " + names().get(step.role());
        if (done.contains(i) && step.kind() == Kind.RUN) {
            next(i + 1);
            return;
        }
        Fx.on(app.sessions().connect(p).thenCompose(s -> execute(s, i, step)), line -> {
            output.appendText(line.replace("{head}", head) + "\n");
            next(i + 1);
        }, e -> {
            run.setDisable(false);
            output.appendText("✗ " + head + ": " + Fx.message(e) + "\n");
            status.setText(I18n.t("plan.stopped", ExplanationTexts.text(step.title())));
        });
    }

    /** La riga da scrivere per il passo, con {head} al posto del titolo. Non tocca i controlli. */
    private CompletableFuture<String> execute(DatabaseSession s, int i, Step step) {
        String sql = step.sql(last);
        try {
            return switch (step.kind()) {
                case CHECK -> s.metadata().query(sql, 20).thenApplyAsync(r -> {
                    if (r.rows().isEmpty()) {
                        return "✓ {head}";
                    }
                    missing = true;
                    return "✗ {head}: " + r.rows();
                }, javafx.application.Platform::runLater);
                case READ -> s.metadata().query(sql, 200).thenApplyAsync(r -> {
                    last = r.rows().isEmpty() ? "" : String.valueOf(r.rows().getFirst().getFirst());
                    return "{head}" + r.rows().stream().map(x -> "\n    " + x).reduce("", String::concat);
                }, javafx.application.Platform::runLater);
                case RUN -> (step.done().isEmpty() ? CompletableFuture.completedFuture(false)
                        : s.metadata().query(step.done(), 1).thenApply(r -> !r.rows().isEmpty()))
                        .thenComposeAsync(already -> already ? CompletableFuture.completedFuture(false)
                                : s.admin().run(List.of(AdminStatement.of(sql)), true, x -> { })
                                        .thenApply(n -> true), javafx.application.Platform::runLater)
                        .thenApplyAsync(ran -> {
                            done.add(i);
                            if (ran) {
                                executed.add(i);
                                return "✓ {head}";
                            }
                            return "✓ {head} (" + I18n.t("plan.alreadyDone") + ")";
                        }, javafx.application.Platform::runLater);
            };
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}

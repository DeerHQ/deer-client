package deer.client.app.routinetest;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.RoutineProfiler;
import deer.client.db.RoutineProfiler.Line;
import deer.client.db.debug.RoutineDebugger;
import deer.client.engine.DatabaseSession;
import deer.client.engine.RoutineTests;
import deer.client.engine.RoutineTests.Case;
import deer.client.engine.RoutineTests.Check;
import deer.client.engine.RoutineTests.CheckKind;
import deer.client.engine.RoutineTests.Result;
import deer.client.engine.RoutineTests.Status;
import deer.client.engine.RoutineTests.Table;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * I test delle routine di una connessione: si scrive un caso, si registra da
 * un'esecuzione riuscita e si rieseguono tutti. Nessuna esecuzione parte
 * senza conferma.
 */
public final class RoutineTestWindow {
    /** Mai eseguibile per caso: il contenuto di una tabella si legge facendo fallire la verifica. */
    private static final String UNKNOWN = "\u0001";

    private final AppContext app;
    private final ConnectionProfile profile;
    private final ObservableList<Case> cases = FXCollections.observableArrayList();
    private final ListView<Case> list = new ListView<>(cases);
    private final TextField name = new TextField();
    private final TextField routine = new TextField();
    private final TextArea setup = new TextArea();
    private final TextArea call = new TextArea();
    private final TextArea cleanup = new TextArea();
    private final TextArea variables = new TextArea();
    private final TextField secretNames = new TextField();
    private final ObservableList<Check> checks = FXCollections.observableArrayList();
    private final ListView<Check> checkList = new ListView<>(checks);
    private final ComboBox<CheckKind> kind = new ComboBox<>(FXCollections.observableArrayList(CheckKind.values()));
    private final TextField target = new TextField();
    private final TextArea expected = new TextArea();
    private final TextArea output = new TextArea();
    private final List<Button> runButtons = new ArrayList<>();
    /** Solo in memoria, finché la finestra è aperta. */
    private final Map<String, String> secrets = new LinkedHashMap<>();
    private String signature = "";
    /** L'ultimo profilo per righe di ogni gruppo di casi, per il confronto. */
    private final Map<String, Map<String, Line>> profiles = new LinkedHashMap<>();
    private int shown = -1;
    private Stage stage;

    private RoutineTestWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /** Apre la finestra; con una routine aggiunge un caso già intestato. */
    public static RoutineTestWindow show(AppContext app, ConnectionProfile profile, MetaNode node) {
        RoutineTestWindow w = OpenWindows.find(RoutineTestWindow.class, profile).orElse(null);
        if (w == null) {
            w = new RoutineTestWindow(app, profile);
            w.open();
        }
        if (node != null) {
            w.add(node);
        } else if (w.cases.isEmpty()) {
            w.add(null);
        }
        w.stage.toFront();
        return w;
    }

    public Stage stage() {
        return stage;
    }

    private void add(MetaNode node) {
        String full = node == null ? "" : node.schema() == null ? node.name() : node.schema() + "." + node.name();
        String text = node == null ? ""
                : node.kind() == deer.client.db.MetaKind.FUNCTION ? "SELECT " + full + "()" : "CALL " + full + "()";
        cases.add(new Case(node == null ? I18n.t("routinetest.newCase") : node.name(), full, "", "", text, "",
                Map.of(), List.of(), List.of()));
        list.getSelectionModel().selectLast();
    }

    private void open() {
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Case item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name());
            }
        });
        checkList.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Check item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : describe(item));
            }
        });
        list.getSelectionModel().selectedIndexProperty().addListener((o, old, now) -> {
            if (now.intValue() != shown) {
                keep();
                load(now.intValue());
            }
        });
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(CheckKind k) {
                if (k == null) {
                    return "";
                }
                String key = "routinetest.kind." + k.name();
                return I18n.t(key);
            }

            @Override
            public CheckKind fromString(String s) {
                return null;
            }
        });
        kind.setValue(CheckKind.VALUE);
        for (TextArea a : List.of(setup, call, cleanup, variables, expected)) {
            a.setPrefRowCount(3);
        }
        checkList.setPrefHeight(100);
        output.setEditable(false);
        output.setPrefRowCount(8);

        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        row(form, 0, "routinetest.name", name);
        row(form, 1, "routinetest.routine", routine);
        row(form, 2, "routinetest.setup", setup);
        row(form, 3, "routinetest.call", call);
        row(form, 4, "routinetest.cleanup", cleanup);
        row(form, 5, "routinetest.variables", variables);
        row(form, 6, "routinetest.secrets", secretNames);
        row(form, 7, "routinetest.checks", checkList);
        row(form, 8, "routinetest.checkKind", kind);
        row(form, 9, "routinetest.target", target);
        row(form, 10, "routinetest.expected", expected);
        Label hint = new Label(I18n.t("routinetest.hint"));
        hint.setWrapText(true);
        form.add(hint, 1, 12);
        form.add(new HBox(8, button("routinetest.addCheck", () -> {
            checks.add(new Check(kind.getValue(), target.getText().strip(), expected.getText()));
        }), button("routinetest.removeCheck", () -> {
            int i = checkList.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                checks.remove(i);
            }
        })), 1, 11);

        Button record = button("routinetest.record", this::record);
        Button run = button("routinetest.run", () -> runCases(false));
        Button all = button("routinetest.runAll", () -> runCases(true));
        runButtons.addAll(List.of(record, run, all));
        VBox left = new VBox(6, list, new HBox(6, button("routinetest.add", () -> add(null)),
                button("routinetest.remove", this::remove)),
                new HBox(6, button("routinetest.open", this::openSuite), button("routinetest.save", this::saveSuite)));
        VBox.setVgrow(list, Priority.ALWAYS);
        left.setPrefWidth(220);
        ScrollPane scroll = new ScrollPane(form);
        scroll.setFitToWidth(true);
        HBox actions = new HBox(8, record, run, all);
        app.plugins().byId(profile.driverId()).flatMap(p -> p.profiler()).ifPresent(profiler -> {
            Button lines = button("routineprofile.lines", () -> profileLines(profiler, false));
            Button allLines = button("routineprofile.allLines", () -> profileLines(profiler, true));
            Button calls = button("routineprofile.tree", () -> profileCalls(profiler));
            Button suites = button("routineprofile.suites", () -> suites(profiler));
            runButtons.addAll(List.of(lines, allLines, calls, suites));
            actions.getChildren().addAll(lines, allLines, calls, suites);
        });
        VBox right = new VBox(8, scroll, actions, output);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        HBox root = new HBox(10, left, right);
        HBox.setHgrow(right, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        A11y.name(list, I18n.t("routinetest.cases"));
        A11y.name(output, I18n.t("routinetest.output"));

        stage = new Stage();
        Scene scene = new Scene(root, 900, 700);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("routinetest.title", profile.name()));
        stage.show();
        OpenWindows.opened(stage, this, profile);
    }

    private static void row(GridPane form, int index, String key, javafx.scene.Node field) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(field);
        A11y.name(field, label.getText());
        GridPane.setHgrow(field, Priority.ALWAYS);
        form.addRow(index, label, field);
    }

    private static Button button(String key, Runnable action) {
        String text = I18n.t(key);
        Button b = new Button(text);
        b.setOnAction(e -> action.run());
        return b;
    }

    private static String describe(Check c) {
        String key = "routinetest.kind." + c.kind().name();
        return I18n.t(key) + (c.target().isEmpty() ? "" : " " + c.target()) + " = "
                + c.expected().replace('\n', '|').replace('\t', ' ');
    }

    private Case current() {
        Map<String, String> values = new LinkedHashMap<>();
        variables.getText().lines().forEach(line -> {
            int eq = line.indexOf('=');
            if (eq > 0) {
                values.put(line.substring(0, eq).strip(), line.substring(eq + 1));
            }
        });
        List<String> hidden = List.of(secretNames.getText().split("[,\\s]+")).stream()
                .filter(s -> !s.isEmpty()).toList();
        return new Case(name.getText(), routine.getText().strip(), signature, setup.getText(), call.getText(),
                cleanup.getText(), values, hidden, List.copyOf(checks));
    }

    /** Riporta il modulo nel caso che mostra. */
    private void keep() {
        if (shown >= 0 && shown < cases.size()) {
            int i = shown;
            Case now = current();
            shown = -1;
            cases.set(i, now);
            shown = i;
        }
    }

    private void load(int index) {
        shown = -1;
        if (index < 0 || index >= cases.size()) {
            return;
        }
        Case c = cases.get(index);
        signature = c.signature();
        name.setText(c.name());
        routine.setText(c.routine());
        setup.setText(c.setup());
        call.setText(c.call());
        cleanup.setText(c.cleanup());
        variables.setText(String.join("\n", c.variables().entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue()).toList()));
        secretNames.setText(String.join(", ", c.secrets()));
        checks.setAll(c.checks());
        shown = index;
    }

    private void remove() {
        int i = list.getSelectionModel().getSelectedIndex();
        if (i < 0) {
            return;
        }
        shown = -1;
        cases.remove(i);
        int next = list.getSelectionModel().getSelectedIndex();
        if (next >= 0) {
            load(next);
        }
    }

    private FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        return chooser;
    }

    private void openSuite() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser(), stage);
        if (file == null) {
            return;
        }
        Path path = file.toPath();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return RoutineSuites.read(path);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), read -> {
            shown = -1;
            cases.setAll(read);
            list.getSelectionModel().clearSelection();
            list.getSelectionModel().selectFirst();
        }, e -> Fx.error(I18n.t("routinetest.open"), e));
    }

    private void saveSuite() {
        keep();
        FileChooser chooser = chooser();
        chooser.setInitialFileName("routine-tests.json");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file == null) {
            return;
        }
        Path path = file.toPath();
        List<Case> copy = List.copyOf(cases);
        Map<String, String> hidden = Map.copyOf(secrets);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                RoutineSuites.write(path, copy, hidden);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), done -> output.setText(I18n.t("routinetest.saved", path.getFileName())),
                e -> Fx.error(I18n.t("routinetest.save"), e));
    }

    /** I valori riservati che mancano ancora; falso se l'utente annulla. */
    private boolean askSecrets(List<Case> toRun) {
        for (Case c : toRun) {
            for (String n : c.secrets()) {
                if (secrets.containsKey(n)) {
                    continue;
                }
                Dialog<ButtonType> dialog = new Dialog<>();
                dialog.initOwner(stage);
                dialog.setTitle(I18n.t("routinetest.secretValue", n));
                PasswordField field = new PasswordField();
                A11y.name(field, dialog.getTitle());
                dialog.getDialogPane().setContent(new VBox(6, new Label(dialog.getTitle()), field));
                dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
                javafx.application.Platform.runLater(field::requestFocus);
                if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
                    return false;
                }
                secrets.put(n, field.getText());
            }
        }
        return true;
    }

    /** Mostra che cosa si eseguirà e chiede conferma; in produzione è una scelta a parte. */
    private boolean confirm(List<Case> toRun) {
        if (profile.environment() == Environment.PROD
                && !Fx.confirm(I18n.t("routinetest.production"), I18n.t("routinetest.productionText",
                        profile.name()))) {
            return false;
        }
        StringBuilder sql = new StringBuilder();
        for (Case c : toRun) {
            sql.append("-- ").append(c.name()).append('\n');
            for (String part : List.of(c.setup(), c.call(), c.cleanup())) {
                if (!part.isBlank()) {
                    sql.append(part.strip()).append('\n');
                }
            }
            c.checks().stream().filter(k -> k.kind() == CheckKind.TABLE)
                    .forEach(k -> sql.append(k.target()).append('\n'));
        }
        String shownSql = sql.length() > 2000 ? sql.substring(0, 2000) + "…" : sql.toString();
        return Fx.confirm(I18n.t("routinetest.confirm"), I18n.t("routinetest.commitWarning") + "\n\n" + shownSql);
    }

    private <T> void withSession(java.util.function.Function<DatabaseSession, CompletableFuture<T>> work,
            java.util.function.Consumer<T> ok) {
        runButtons.forEach(b -> b.setDisable(true));
        output.setText(I18n.t("routinetest.running"));
        Fx.on(app.sessions().connectTask(profile).thenCompose(s -> work.apply(s)
                .whenComplete((r, e) -> app.sessions().releaseTask(s))), result -> {
                    runButtons.forEach(b -> b.setDisable(false));
                    ok.accept(result);
                }, e -> {
                    runButtons.forEach(b -> b.setDisable(false));
                    output.setText(Fx.message(e));
                });
    }

    private void runCases(boolean all) {
        keep();
        List<Case> toRun = all ? List.copyOf(cases) : shown < 0 ? List.of() : List.of(cases.get(shown));
        if (toRun.isEmpty() || !askSecrets(toRun) || !confirm(toRun)) {
            return;
        }
        boolean production = profile.environment() == Environment.PROD;
        Map<String, String> hidden = Map.copyOf(secrets);
        withSession(session -> {
            CompletableFuture<List<Result>> results = CompletableFuture.completedFuture(new ArrayList<>());
            for (Case c : toRun) {
                results = results.thenCompose(done -> RoutineTests.run(session, c, hidden, production)
                        .thenApply(r -> {
                            done.add(r);
                            return done;
                        }));
            }
            return results;
        }, results -> {
            long passed = results.stream().filter(r -> r.status() == Status.PASSED).count();
            StringBuilder text = new StringBuilder(I18n.t("routinetest.summary", passed, results.size()));
            for (Result r : results) {
                text.append("\n\n").append(r.name()).append('\n')
                        .append(String.join("\n", RoutineReports.lines(r)));
            }
            output.setText(text.toString());
        });
    }

    /** I componenti che mancano si mostrano con lo script; altrimenti si va avanti. */
    private boolean missing(Check0 check) {
        if (check.value().ready()) {
            return false;
        }
        StringBuilder text = new StringBuilder();
        check.value().missing().forEach(e -> text.append(ExplanationTexts.text(e)).append('\n'));
        output.setText(text.append('\n').append(check.value().adminCommand()).toString());
        return true;
    }

    private record Check0(RoutineDebugger.Check value) {}

    private record Measured<T>(Check0 check, T value) {}

    private interface Checking {
        RoutineDebugger.Check apply(java.sql.Connection c) throws java.sql.SQLException;
    }

    /** Controlla il componente, misura i casi uno dopo l'altro e mostra il risultato. */
    private <T> void measure(List<Case> toRun, Checking checking, RoutineTests.Measure<T> work,
            java.util.function.Consumer<List<T>> done) {
        boolean production = profile.environment() == Environment.PROD;
        Map<String, String> hidden = Map.copyOf(secrets);
        withSession(session -> RoutineTests.on(session, c -> new Check0(checking.apply(c))).thenCompose(check -> {
            CompletableFuture<List<T>> results = CompletableFuture.completedFuture(new ArrayList<>());
            if (check.value().ready()) {
                for (Case c : toRun) {
                    results = results.thenCompose(list -> RoutineTests.measure(session, c, hidden, production, work)
                            .thenApply(r -> {
                                list.add(r);
                                return list;
                            }));
                }
            }
            return results.thenApply(list -> new Measured<>(check, list));
        }), measured -> {
            if (!missing(measured.check())) {
                output.clear();
                done.accept(measured.value());
            }
        });
    }

    private void profileLines(RoutineProfiler profiler, boolean all) {
        keep();
        List<Case> toRun = all ? List.copyOf(cases) : shown < 0 ? List.of() : List.of(cases.get(shown));
        if (toRun.isEmpty() || !askSecrets(toRun) || !confirm(toRun)) {
            return;
        }
        String key = String.join("|", toRun.stream().map(Case::name).toList());
        measure(toRun, profiler::checkLines, profiler::lines, runs -> {
            // Con più casi le righe si sommano: ciò che resta a zero non l'ha eseguito nessuno.
            Map<String, Line> merged = new LinkedHashMap<>();
            runs.forEach(lines -> lines.forEach(l -> merged.merge(ProfileWindow.key(l), l, (a, b) -> new Line(
                    a.unit(), a.line(), a.calls() + b.calls(), a.nanos() + b.nanos(), a.text()))));
            List<Line> sorted = merged.values().stream()
                    .sorted(java.util.Comparator.comparingLong(Line::nanos).reversed()).toList();
            ProfileWindow.lines(stage, I18n.t("routineprofile.lines") + " · " + toRun.getFirst().name(), sorted,
                    profiles.getOrDefault(key, Map.of()));
            profiles.put(key, merged);
        });
    }

    private void profileCalls(RoutineProfiler profiler) {
        keep();
        if (shown < 0) {
            return;
        }
        List<Case> toRun = List.of(cases.get(shown));
        if (!askSecrets(toRun) || !confirm(toRun)) {
            return;
        }
        measure(toRun, profiler::checkCalls, profiler::calls, runs ->
                ProfileWindow.calls(stage, I18n.t("routineprofile.tree") + " · " + toRun.getFirst().name(), runs.getFirst()));
    }

    /** Le suite che lo schema ha già: si scelgono, si confermano e si eseguono. */
    private void suites(RoutineProfiler profiler) {
        if (profile.readOnly() || deer.client.core.ReadOnlyMode.isOn()) {
            output.setText(I18n.t("routinetest.refusal.READ_ONLY", profile.name()));
            return;
        }
        record Found(Check0 check, List<String> names) {}
        withSession(session -> RoutineTests.on(session, c -> {
            Check0 check = new Check0(profiler.checkSuites(c));
            return new Found(check, profiler.suites(c));
        }), found -> {
            output.clear();
            if (missing(found.check())) {
                output.appendText("\n\n" + String.join("\n", found.names()));
                return;
            }
            if (found.names().isEmpty()) {
                output.setText(I18n.t("routineprofile.noSuites"));
                return;
            }
            String all = I18n.t("routineprofile.allSuites");
            List<String> choices = new ArrayList<>(List.of(all));
            choices.addAll(found.names());
            javafx.scene.control.ChoiceDialog<String> choice =
                    new javafx.scene.control.ChoiceDialog<>(all, choices);
            choice.initOwner(stage);
            choice.setTitle(I18n.t("routineprofile.suites"));
            choice.setHeaderText(I18n.t("routinetest.commitWarning"));
            String picked = choice.showAndWait().orElse(null);
            if (picked == null || profile.environment() == Environment.PROD && !Fx.confirm(
                    I18n.t("routinetest.production"), I18n.t("routinetest.productionText", profile.name()))) {
                return;
            }
            runSuites(profiler, picked.equals(all) ? found.names() : List.of(picked));
        });
    }

    private void runSuites(RoutineProfiler profiler, List<String> names) {
        withSession(session -> RoutineTests.on(session, c -> {
            StringBuilder text = new StringBuilder();
            c.setAutoCommit(false);
            try {
                for (String suite : names) {
                    RoutineProfiler.SuiteResult r = profiler.run(c, suite);
                    text.append(suite).append(": ")
                            .append(I18n.t("routineprofile.counts", r.tests(), r.failed(), r.errored(), r.disabled()))
                            .append('\n').append(r.report()).append('\n');
                }
            } finally {
                c.rollback();
                c.setAutoCommit(true);
            }
            return text.toString();
        }), output::setText);
    }

    /** Esegue il caso senza verifiche e propone come atteso ciò che è uscito. */
    private void record() {
        keep();
        if (shown < 0) {
            return;
        }
        Case c = cases.get(shown);
        List<Check> tableChecks = c.checks().stream().filter(k -> k.kind() == CheckKind.TABLE).toList();
        Case probe = new Case(c.name(), c.routine(), "", c.setup(), c.call(), c.cleanup(), c.variables(),
                c.secrets(), tableChecks.stream().map(k -> new Check(k.kind(), k.target(), UNKNOWN)).toList());
        if (!askSecrets(List.of(probe)) || !confirm(List.of(probe))) {
            return;
        }
        int index = shown;
        boolean production = profile.environment() == Environment.PROD;
        Map<String, String> hidden = Map.copyOf(secrets);
        record Recorded(Result result, String signature) {}
        withSession(session -> RoutineTests.run(session, probe, hidden, production).thenCompose(r ->
                c.routine().isEmpty() ? CompletableFuture.completedFuture(new Recorded(r, ""))
                        : RoutineTests.signature(session, c.routine()).thenApply(s -> new Recorded(r, s))),
                done -> choose(index, c, done.result(), done.signature()));
    }

    private void choose(int index, Case c, Result r, String found) {
        output.setText(String.join("\n", RoutineReports.lines(r)));
        List<Check> offered = new ArrayList<>();
        if (r.status() == Status.ERROR) {
            offered.add(new Check(CheckKind.ERROR, "", r.detail()));
        } else if (r.status() == Status.PASSED || r.status() == Status.FAILED) {
            for (int t = 0; t < r.tables().size(); t++) {
                Table table = r.tables().get(t);
                if (table.rows().size() == 1) {
                    for (int i = 0; i < table.columns().size(); i++) {
                        String column = t == 0 ? table.columns().get(i) : (t + 1) + "." + table.columns().get(i);
                        offered.add(new Check(CheckKind.VALUE, column, table.rows().getFirst().get(i)));
                    }
                }
                offered.add(new Check(CheckKind.ROWS, String.valueOf(t + 1), RoutineTests.text(table.rows())));
            }
            r.failures().stream().filter(f -> f.actual() != null)
                    .forEach(f -> offered.add(new Check(CheckKind.TABLE, f.check().target(), f.actual())));
        } else {
            return;
        }
        // Un valore coperto si può salvare solo se si sa quale variabile riservata era.
        offered.replaceAll(k -> c.secrets().size() == 1 && k.expected() != null
                ? new Check(k.kind(), k.target(), k.expected().replace("***", "${" + c.secrets().getFirst() + "}"))
                : k);
        offered.removeIf(k -> k.expected() == null || k.expected().contains("***"));
        VBox boxes = new VBox(4);
        for (Check k : offered) {
            CheckBox box = new CheckBox(describe(k));
            box.setUserData(k);
            boxes.getChildren().add(box);
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle(I18n.t("routinetest.choose"));
        ScrollPane scroll = new ScrollPane(boxes);
        scroll.setPrefSize(520, 300);
        dialog.getDialogPane().setContent(new VBox(6, new Label(I18n.t("routinetest.choose")), scroll));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResizable(true);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK || index >= cases.size()) {
            return;
        }
        List<Check> chosen = boxes.getChildren().stream().map(n -> (CheckBox) n).filter(CheckBox::isSelected)
                .map(b -> (Check) b.getUserData()).toList();
        keep();
        Case now = cases.get(index);
        shown = -1;
        cases.set(index, new Case(now.name(), now.routine(), found, now.setup(), now.call(), now.cleanup(),
                now.variables(), now.secrets(), chosen));
        list.getSelectionModel().select(index);
        load(index);
        if (found.isEmpty() && !now.routine().isEmpty()) {
            output.appendText("\n" + I18n.t("routinetest.noSignature"));
        }
    }
}

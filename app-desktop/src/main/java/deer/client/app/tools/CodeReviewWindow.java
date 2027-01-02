package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.review.ReviewPlans;
import deer.client.app.review.ReviewSources;
import deer.client.app.review.ReviewTexts;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.engine.MetadataService;
import deer.client.sql.review.CodeRule;
import deer.client.sql.review.CodeRule.Severity;
import deer.client.sqltools.check.SqlLinter;
import deer.client.sqltools.review.CodeAnalyzer;
import deer.client.sqltools.review.CodeReport;
import deer.client.sqltools.review.RuleSet;
import deer.client.sqltools.review.UserRule;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Il controllo del codice: oggetti di uno schema o file di una cartella, le
 * regole (accese, spente, scritte dall'utente), le segnalazioni con il loro
 * rischio, le metriche, la base di partenza e il rapporto HTML. Legge soltanto.
 */
public final class CodeReviewWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ComboBox<DatabasePlugin> engine = new ComboBox<>();
    private final TextField schema = new TextField();
    private final ListView<MetaNode> objects = new ListView<>();
    private final Label folderName = new Label();
    private final Label status = new Label();
    private final ListView<String> ruleList = new ListView<>();
    private final TextArea ruleText = readOnly(9);
    private final ListView<CodeReport.Finding> findings = new ListView<>();
    private final ListView<CodeReport.Finding> ignored = new ListView<>();
    private final ListView<CodeReport.Metric> metrics = new ListView<>();
    private final ListView<CodeReport.Unread> unread = new ListView<>();
    private final TextArea detail = readOnly(4);
    private final Spinner<Integer> complexity = new Spinner<>(1, 999, CodeRule.Limits.DEFAULT.maxComplexity());
    private final Spinner<Integer> depth = new Spinner<>(1, 99, CodeRule.Limits.DEFAULT.maxDepth());
    private final Set<String> disabled = new LinkedHashSet<>();
    private final List<UserRule> userRules = new ArrayList<>();
    private String setName = RuleSet.DEFAULT.name();
    private Path folder;
    private Path baseline;
    private CodeReport report;
    private final ListView<String> plans = new ListView<>();
    private List<CodeAnalyzer.Source> analyzed = List.of();
    private AtomicBoolean cancel = new AtomicBoolean();
    private Stage stage;

    private CodeReviewWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /**
     * Apre la finestra.
     *
     * @param profile la connessione di cui leggere lo schema, o {@code null} per le sole cartelle
     */
    public static CodeReviewWindow show(AppContext app, ConnectionProfile profile, String schemaName) {
        CodeReviewWindow already = OpenWindows.find(CodeReviewWindow.class, profile, schemaName).orElse(null);
        if (already != null) {
            return already;
        }
        CodeReviewWindow w = new CodeReviewWindow(app, profile);
        w.stage = ToolWindow.open(I18n.t("review.title"), w.build(schemaName), 900, 640);
        w.stage.setOnHidden(e -> w.cancel.set(true));
        OpenWindows.opened(w.stage, w, profile, schemaName);
        return w;
    }

    public Stage stage() {
        return stage;
    }

    private static TextArea readOnly(int rows) {
        TextArea t = new TextArea();
        t.setEditable(false);
        t.setWrapText(true);
        t.setPrefRowCount(rows);
        return t;
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static <T> void cells(ListView<T> list, java.util.function.Function<T, String> text, String name) {
        list.setAccessibleText(I18n.t(name));
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : text.apply(item));
            }
        });
    }

    private static Tab tab(String key, Node content) {
        Tab t = new Tab(I18n.t(key), content);
        t.setClosable(false);
        return t;
    }

    private VBox build(String schemaName) {
        engine.getItems().setAll(app.plugins().all().stream().filter(p -> p.codeLanguage().isPresent()).toList());
        engine.setConverter(new StringConverter<>() {
            @Override
            public String toString(DatabasePlugin p) {
                return p == null ? "" : p.displayName();
            }

            @Override
            public DatabasePlugin fromString(String s) {
                return null;
            }
        });
        engine.setAccessibleText(I18n.t("review.engine"));
        engine.getItems().stream().filter(p -> profile != null && p.id().equals(profile.driverId())).findFirst()
                .or(() -> engine.getItems().stream().findFirst()).ifPresent(engine::setValue);
        engine.valueProperty().addListener((o, a, b) -> fillRules());

        schema.setPromptText(I18n.t("review.schema"));
        schema.setAccessibleText(I18n.t("review.schema"));
        schema.setText(schemaName != null ? schemaName : profile == null ? "" : profile.user());
        objects.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        cells(objects, ReviewSources::name, "review.objects");
        objects.setPrefHeight(110);
        Button read = button("review.readObjects", this::readObjects);
        boolean schemaUsable = profile != null
                && engine.getItems().stream().anyMatch(p -> p.id().equals(profile.driverId()));
        read.setDisable(!schemaUsable);
        schema.setDisable(!schemaUsable);
        Button choose = button("review.folder", () -> {
            File dir = FileDialogs.directory(FileDialogs.Kind.SCRIPT, new DirectoryChooser(), stage);
            if (dir != null) {
                setFolder(dir.toPath());
            }
        });
        HBox source = new HBox(8, engine, schema, read, choose, folderName);

        Button run = button("review.run", this::run);
        run.setDefaultButton(true);
        HBox actions = new HBox(8, run, button("review.cancel", () -> cancel.set(true)),
                button("review.saveBaseline", this::saveBaseline), button("review.compare", this::chooseBaseline),
                button("review.report", this::saveReport));

        cells(findings, ReviewTexts::line, "review.findings");
        cells(ignored, f -> ReviewTexts.line(f) + "  — " + f.reason(), "review.ignored");
        cells(metrics, ReviewTexts::line, "review.metrics");
        cells(unread, ReviewTexts::line, "review.unread");
        cells(plans, s -> s, "review.plans");
        VBox planPane = new VBox(6, button("review.plans.run", this::checkPlans), plans);
        VBox.setVgrow(plans, Priority.ALWAYS);
        detail.setAccessibleText(I18n.t("review.why"));
        findings.getSelectionModel().selectedItemProperty().addListener((o, a, f) -> detail.setText(
                f == null ? "" : ReviewTexts.why(f) + "\n\n" + f.code()));
        VBox first = new VBox(6, findings, detail);
        VBox.setVgrow(findings, Priority.ALWAYS);
        TabPane tabs = new TabPane(tab("review.findings", first), tab("review.ignored", ignored),
                tab("review.metrics", metrics), tab("review.unread", unread), tab("review.plans", planPane), tab("review.rules", rulesPane()));
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        VBox box = new VBox(8, source, objects, actions, tabs, status);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        box.setPadding(new Insets(12));
        fillRules();
        return box;
    }

    private Node rulesPane() {
        cells(ruleList, id -> (disabled.contains(id) ? "☐ " : "☑ ") + ReviewTexts.title(id) + " [" + id + "]",
                "review.rules");
        ruleText.setAccessibleText(I18n.t("review.why"));
        CheckBox on = new CheckBox(I18n.t("review.enabled"));
        ruleList.getSelectionModel().selectedItemProperty().addListener((o, a, id) -> {
            if (id != null) {
                on.setSelected(!disabled.contains(id));
                ruleText.setText(describe(id));
            }
        });
        on.setOnAction(e -> {
            String id = ruleList.getSelectionModel().getSelectedItem();
            if (id != null) {
                if (on.isSelected()) {
                    disabled.remove(id);
                } else {
                    disabled.add(id);
                }
                ruleList.refresh();
            }
        });
        complexity.setEditable(true);
        depth.setEditable(true);
        complexity.setAccessibleText(I18n.t("review.maxComplexity"));
        depth.setAccessibleText(I18n.t("review.maxDepth"));
        HBox limits = new HBox(8, on, new Label(I18n.t("review.maxComplexity")), complexity,
                new Label(I18n.t("review.maxDepth")), depth, button("review.loadSet", this::loadSet),
                button("review.saveSet", this::saveSet));

        TextField id = field("review.user.id");
        ComboBox<String> type = new ComboBox<>();
        type.getItems().setAll(I18n.t("review.user.text"), I18n.t("review.user.structure"));
        type.getSelectionModel().select(1);
        type.setAccessibleText(I18n.t("review.user.type"));
        TextField pattern = field("review.user.pattern");
        TextField message = field("review.user.message");
        TextArea sample = new TextArea();
        sample.setPromptText(I18n.t("review.user.sample"));
        sample.setAccessibleText(I18n.t("review.user.sample"));
        sample.setPrefRowCount(3);
        Label tried = new Label();
        tried.setWrapText(true);
        java.util.function.Supplier<UserRule> rule = () -> {
            try {
                return new UserRule(id.getText().strip(), type.getSelectionModel().getSelectedIndex() == 1,
                        pattern.getText(), message.getText(), Severity.WARNING);
            } catch (IllegalArgumentException e) {
                tried.setText(I18n.t("review.user.invalid"));
                return null;
            }
        };
        Button test = button("review.user.test", () -> {
            UserRule r = rule.get();
            DatabasePlugin p = engine.getValue();
            if (r != null && p != null) {
                String text = sample.getText();
                List<Integer> lines = r.find(text, p.flavor()).stream()
                        .map(at -> (int) text.substring(0, at).chars().filter(c -> c == '\n').count() + 1).toList();
                tried.setText(I18n.t("review.user.found", lines.size(), lines.toString()));
            }
        });
        Button add = button("review.user.add", () -> {
            UserRule r = rule.get();
            if (r != null) {
                userRules.removeIf(u -> u.id().equals(r.id()));
                userRules.add(r);
                fillRules();
            }
        });
        Button remove = button("review.user.remove", () -> {
            userRules.removeIf(u -> u.id().equals(ruleList.getSelectionModel().getSelectedItem()));
            fillRules();
        });
        HBox form = new HBox(8, id, type, pattern, message);
        HBox.setHgrow(pattern, Priority.ALWAYS);
        VBox box = new VBox(6, limits, ruleList, ruleText, new Label(I18n.t("review.user.title")), form, sample,
                new HBox(8, test, add, remove), tried);
        box.setPadding(new Insets(6));
        VBox.setVgrow(ruleList, Priority.ALWAYS);
        return box;
    }

    private static TextField field(String key) {
        TextField f = new TextField();
        f.setPromptText(I18n.t(key));
        f.setAccessibleText(I18n.t(key));
        return f;
    }

    private String describe(String id) {
        for (UserRule u : userRules) {
            if (u.id().equals(id)) {
                return u.message() + "\n\n" + u.pattern();
            }
        }
        DatabasePlugin p = engine.getValue();
        CodeRule rule = p == null ? null : p.codeLanguage().orElseThrow().rules().stream()
                .filter(r -> r.id().equals(id)).findFirst().orElse(null);
        String why = "review.rule." + id + ".why";
        if (rule == null) {
            return id.startsWith("sql.") ? ReviewTexts.title(id) : I18n.t(why, "…");
        }
        String severity = "review.severity." + rule.severity().name();
        return I18n.t(severity) + ". " + I18n.t(why, "…") + "\n\n" + I18n.t("review.bad") + "\n" + rule.badExample()
                + "\n\n" + I18n.t("review.good") + "\n" + rule.goodExample();
    }

    private void fillRules() {
        List<String> ids = new ArrayList<>();
        DatabasePlugin p = engine.getValue();
        if (p != null) {
            p.codeLanguage().orElseThrow().rules().forEach(r -> ids.add(r.id()));
        }
        ids.add(CodeAnalyzer.NO_REASON);
        for (SqlLinter.Rule r : SqlLinter.Rule.values()) {
            if (r != SqlLinter.Rule.EQUALS_NULL) {
                ids.add("sql." + r.id());
            }
        }
        userRules.forEach(u -> ids.add(u.id()));
        ruleList.getItems().setAll(ids);
    }

    private RuleSet ruleSet() {
        return new RuleSet(setName, disabled, new CodeRule.Limits(complexity.getValue(), depth.getValue()),
                userRules);
    }

    private File file(boolean save, String name, String extension) {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(extension, "*." + extension));
        if (save) {
            chooser.setInitialFileName(name);
            return FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        }
        return FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, stage);
    }

    private void loadSet() {
        File f = file(false, "", "rules");
        if (f == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return RuleSet.load(f.toPath());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), set -> {
            setName = set.name();
            disabled.clear();
            disabled.addAll(set.disabled());
            userRules.clear();
            userRules.addAll(set.userRules());
            complexity.getValueFactory().setValue(set.limits().maxComplexity());
            depth.getValueFactory().setValue(set.limits().maxDepth());
            fillRules();
            status.setText(I18n.t("review.setLoaded", setName));
        }, e -> status.setText(Fx.message(e)));
    }

    private void saveSet() {
        File f = file(true, "team.rules", "rules");
        if (f == null) {
            return;
        }
        setName = f.getName().replaceFirst("\\.rules$", "");
        RuleSet set = ruleSet();
        write(f.toPath(), () -> set.save(f.toPath()));
    }

    private void saveBaseline() {
        CodeReport r = report;
        if (r == null) {
            status.setText(I18n.t("review.runFirst"));
            return;
        }
        File f = file(true, "review.baseline", "baseline");
        if (f != null) {
            // Con un confronto attivo si salvano le sole novità: prima lo si toglie.
            if (baseline != null) {
                baseline = null;
                run().thenAccept(all -> write(f.toPath(), () -> all.saveBaseline(f.toPath())));
            } else {
                write(f.toPath(), () -> r.saveBaseline(f.toPath()));
            }
        }
    }

    private void chooseBaseline() {
        File f = file(false, "", "baseline");
        if (f != null) {
            baseline = f.toPath();
            run();
        }
    }

    private void saveReport() {
        CodeReport r = report;
        if (r == null) {
            status.setText(I18n.t("review.runFirst"));
            return;
        }
        File f = file(true, "review.html", "html");
        if (f != null) {
            write(f.toPath(), () -> Files.writeString(f.toPath(), ReviewTexts.html(r), StandardCharsets.UTF_8));
        }
    }

    private interface Write {
        void run() throws IOException;
    }

    private void write(Path target, Write write) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                write.run();
                return target;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), p -> status.setText(I18n.t("review.saved", p.toString())), e -> status.setText(Fx.message(e)));
    }

    /** Sceglie la cartella da analizzare al posto dello schema. */
    public void setFolder(Path dir) {
        folder = dir;
        folderName.setText(String.valueOf(dir.getFileName()));
        objects.getItems().clear();
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void readObjects() {
        String name = schema.getText().strip();
        status.setText(I18n.t("review.reading"));
        Fx.on(metadata().thenCompose(md -> ReviewSources.objects(md, name.isEmpty() ? null : name)), nodes -> {
            folder = null;
            folderName.setText("");
            objects.getItems().setAll(nodes);
            status.setText(I18n.t("review.objectsRead", nodes.size()));
        }, e -> status.setText(Fx.message(e)));
    }

    /** Il piano stimato delle istruzioni del codice appena analizzato. */
    private void checkPlans() {
        DatabasePlugin plugin = engine.getValue();
        if (report == null || profile == null || plugin == null || !plugin.id().equals(profile.driverId())) {
            status.setText(I18n.t(report == null ? "review.runFirst" : "review.plans.needsConnection"));
            return;
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        cancel = cancelled;
        status.setText(I18n.t("review.plans.running"));
        List<CodeAnalyzer.Source> list = analyzed;
        Fx.on(app.sessions().connect(profile).thenCompose(s -> ReviewPlans.check(s,
                plugin.codeLanguage().orElseThrow(), plugin.flavor(), list, cancelled::get)), found -> {
            plans.getItems().setAll(found);
            status.setText(I18n.t("review.plans.done", found.size()));
        }, e -> status.setText(cancelled.get() ? I18n.t("review.cancelled") : Fx.message(e)));
    }

    /** Analizza la cartella, o gli oggetti scelti (tutti se non se ne sceglie nessuno). */
    public CompletableFuture<CodeReport> run() {
        CompletableFuture<CodeReport> shown = new CompletableFuture<>();
        DatabasePlugin plugin = engine.getValue();
        if (plugin == null || folder == null && objects.getItems().isEmpty()) {
            status.setText(I18n.t("review.chooseSource"));
            shown.completeExceptionally(new IllegalStateException(status.getText()));
            return shown;
        }
        cancel.set(true);
        AtomicBoolean cancelled = new AtomicBoolean();
        cancel = cancelled;
        CodeAnalyzer analyzer = new CodeAnalyzer(plugin.codeLanguage().orElseThrow(), plugin.flavor(), ruleSet());
        Path dir = folder;
        Path base = baseline;
        List<MetaNode> chosen = List.copyOf(objects.getSelectionModel().getSelectedItems().isEmpty()
                ? objects.getItems() : objects.getSelectionModel().getSelectedItems());
        status.setText(I18n.t("review.reading"));
        CompletableFuture<List<CodeAnalyzer.Source>> sources = dir != null ? CompletableFuture.supplyAsync(() -> {
            try {
                return ReviewSources.folder(dir);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }) : metadata().thenCompose(md -> ReviewSources.sources(md, chosen, cancelled::get));
        long[] started = {System.nanoTime()};
        Fx.on(sources.thenApplyAsync(list -> {
            analyzed = list;
            CodeReport all = analyzer.analyze(list, cancelled::get, n -> Platform.runLater(() -> {
                if (!cancelled.get() && !shown.isDone()) {
                    status.setText(I18n.t("review.progress", n, list.size()));
                }
            }));
            try {
                return base == null ? all : all.since(base);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), r -> {
            report = r;
            plans.getItems().clear();
            findings.getItems().setAll(r.findings());
            ignored.getItems().setAll(r.ignored());
            metrics.getItems().setAll(r.metrics());
            unread.getItems().setAll(r.unread());
            String done = base == null ? "review.done" : "review.doneNew";
            status.setText(I18n.t(done, r.findings().size(), r.objects(), r.unread().size(),
                    (System.nanoTime() - started[0]) / 1_000_000));
            shown.complete(r);
        }, e -> {
            status.setText(cancelled.get() ? I18n.t("review.cancelled") : Fx.message(e));
            shown.completeExceptionally(e);
        });
        return shown;
    }
}

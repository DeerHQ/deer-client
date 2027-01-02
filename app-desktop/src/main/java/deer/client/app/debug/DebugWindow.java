package deer.client.app.debug;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.help.HelpContext;
import deer.client.app.help.HelpTopic;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.PlainCodeArea;
import deer.client.db.debug.DebugSession;
import deer.client.db.debug.RoutineDebugger;
import deer.client.db.debug.Watches;
import deer.client.engine.DebugRun;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import javafx.animation.PauseTransition;
import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeTableColumn;
import javafx.scene.control.TreeTableRow;
import javafx.scene.control.TreeTableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.event.MouseOverTextEvent;
import org.fxmisc.richtext.model.TwoDimensional;

/**
 * La finestra del debug: il corpo della routine in cui si è fermi, variabili
 * e pila. Chiuderla ferma il debug e annulla la transazione.
 */
public final class DebugWindow {
    private final Stage stage = new Stage();
    private final DebugRun run;
    private final Set<RoutineDebugger.Breakpoint> points;
    private final CodeArea code = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()),
            I18n.t("debug.source"));
    private final TreeTableView<DebugSession.Variable> variables =
            A11y.name(new TreeTableView<>(), I18n.t("debug.variables"));
    private final TableView<String> watches = A11y.name(new TableView<>(), I18n.t("debug.watches"));
    private final Tooltip hover = new Tooltip();
    /** I valori visti all'ultima sosta di ogni routine, per profondità della pila. */
    private final Map<String, Map<String, String>> seen = new HashMap<>();
    /** I percorsi dei nomi aperti: si riaprono dopo ogni sosta. */
    private final Set<String> expanded = new HashSet<>();
    private List<DebugSession.Variable> values = List.of();
    private Set<String> changed = Set.of();
    private Set<String> topChanged = Set.of();
    private final ListView<DebugSession.Frame> stack = A11y.name(new ListView<>(), I18n.t("debug.stack"));
    private final Label status = new Label();
    private final Label warning = new Label();
    private final PauseTransition idle = new PauseTransition();
    private final Button resume = button("debug.continue", Icon.RUN, () -> step(DebugSession.Step.CONTINUE));
    private final Button over = button("debug.over", null, () -> step(DebugSession.Step.OVER));
    private final Button into = button("debug.into", null, () -> step(DebugSession.Step.INTO));
    private final Button out = button("debug.out", null, this::stepOut);
    private final Button runTo = button("debug.runTo", null, this::runToCursor);
    private final Button watch = button("debug.watch", null, this::watchAtCursor);
    private final Button unwatch = button("debug.unwatch", null, this::removeWatch);
    private final Button stop = button("debug.stop", Icon.STOP, this::close);
    private final Consumer<List<String>> watchesChanged;
    private DebugRun.State state;
    private String shownRoutine = "";
    private int currentLine = -1;
    private boolean refreshing;

    public DebugWindow(Window owner, DebugRun run, String name, Set<RoutineDebugger.Breakpoint> points,
            int warnSeconds, IntConsumer warnChanged, List<String> watched, Consumer<List<String>> watchesChanged) {
        this.run = run;
        this.watchesChanged = watchesChanged;
        this.points = new HashSet<>(points);
        code.setEditable(false);
        code.getStyleClass().add("sql-editor");
        DebugGutter.install(code, line -> this.points.contains(
                new RoutineDebugger.Breakpoint(shownRoutine, line + 1)), this::toggle);
        variables.setShowRoot(false);
        variables.getColumns().add(column("debug.name", (path, v) -> changed.contains(path) ? "• " + v.name()
                : v.name()));
        variables.getColumns().add(column("debug.type", (path, v) -> v.type()));
        variables.getColumns().add(column("debug.value", (path, v) -> v.value() == null ? "NULL" : v.value()));
        variables.setColumnResizePolicy(TreeTableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        variables.setRowFactory(t -> new TreeTableRow<>() {
            @Override
            protected void updateItem(DebugSession.Variable v, boolean empty) {
                super.updateItem(v, empty);
                mark(this, !empty && getTreeItem() != null && changed.contains(pathOf(getTreeItem())));
            }
        });
        watches.getColumns().add(watchColumn("debug.expression", e -> changed.contains(path(e)) ? "• " + e : e));
        watches.getColumns().add(watchColumn("debug.value", this::watchValue));
        watches.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        watches.setPlaceholder(new Label(I18n.t("debug.noWatches")));
        watches.setRowFactory(t -> new TableRow<>() {
            @Override
            protected void updateItem(String expression, boolean empty) {
                super.updateItem(expression, empty);
                mark(this, !empty && expression != null && changed.contains(path(expression)));
            }
        });
        watches.getItems().setAll(watched);
        watches.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE || e.getCode() == KeyCode.BACK_SPACE) {
                removeWatch();
                e.consume();
            }
        });
        code.setMouseOverTextDelay(java.time.Duration.ofMillis(400));
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_BEGIN, e -> {
            int at = e.getCharacterIndex();
            var position = code.offsetToPosition(at, TwoDimensional.Bias.Forward);
            String text = valueAt(position.getMajor(), position.getMinor());
            if (text != null) {
                hover.setText(text);
                hover.show(code, e.getScreenPosition().getX(), e.getScreenPosition().getY() + 12);
            }
        });
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_END, e -> hover.hide());
        code.caretPositionProperty().addListener((o, a, b) -> hover.hide());
        stack.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(DebugSession.Frame f, boolean empty) {
                super.updateItem(f, empty);
                setText(empty || f == null ? null : f.name() + ":" + f.line());
            }
        });
        stack.getSelectionModel().selectedItemProperty().addListener((o, a, f) -> {
            if (f != null && !refreshing && state != null) {
                enable(false);
                Fx.on(run.frame(state, f), this::show, this::failed);
            }
        });
        Spinner<Integer> seconds = new Spinner<>(1, 86_400, warnSeconds, 10);
        seconds.setEditable(true);
        seconds.setPrefWidth(100);
        Label secondsLabel = new Label(I18n.t("debug.warnAfter"));
        secondsLabel.setLabelFor(seconds);
        idle.setDuration(Duration.seconds(warnSeconds));
        seconds.valueProperty().addListener((o, a, b) -> {
            idle.setDuration(Duration.seconds(b));
            warnChanged.accept(b);
        });
        idle.setOnFinished(e -> warn(true));
        warning.setText(I18n.t("debug.idle"));
        warning.setWrapText(true);
        warning.getStyleClass().add("debug-warning");
        warn(false);
        ToolBar bar = new ToolBar(resume, over, into, out, runTo, stop, watch, unwatch, secondsLabel, seconds);
        SplitPane side = new SplitPane(variables, watches, stack);
        side.setDividerPositions(0.45, 0.75);
        side.setOrientation(Orientation.VERTICAL);
        SplitPane split = new SplitPane(new VirtualizedScrollPane<>(code), side);
        split.setDividerPositions(0.6);
        BorderPane root = new BorderPane(split);
        root.setTop(bar);
        root.setBottom(new VBox(warning, status));
        Scene scene = new Scene(root, 1000, 650);
        scene.getStylesheets().addAll(owner == null || owner.getScene() == null ? List.of()
                : owner.getScene().getStylesheets());
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::key);
        stage.setScene(scene);
        stage.setTitle(I18n.t("debug.title") + " · " + name);
        stage.initOwner(owner);
        stage.setOnHidden(e -> {
            idle.stop();
            run.close();
        });
        HelpContext.tag(stage, HelpTopic.OBJECT_PAGES);
    }

    private static Button button(String key, Icon icon, Runnable action) {
        Button b = new Button(I18n.t(key));
        if (icon != null) {
            Icons.with(b, icon);
        }
        b.setOnAction(e -> action.run());
        return b;
    }

    private TreeTableColumn<DebugSession.Variable, String> column(String key,
            BiFunction<String, DebugSession.Variable, String> value) {
        TreeTableColumn<DebugSession.Variable, String> c = new TreeTableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new SimpleStringProperty(
                value.apply(pathOf(d.getValue()), d.getValue().getValue())));
        c.setPrefWidth(110);
        return c;
    }

    private static TableColumn<String, String> watchColumn(String key, Function<String, String> value) {
        TableColumn<String, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new SimpleStringProperty(value.apply(d.getValue())));
        c.setPrefWidth(160);
        return c;
    }

    private static void mark(javafx.scene.Node row, boolean on) {
        row.getStyleClass().remove("debug-changed");
        if (on) {
            row.getStyleClass().add("debug-changed");
        }
    }

    private static String pathOf(TreeItem<DebugSession.Variable> item) {
        if (item.getParent() == null) {
            return "";
        }
        return Watches.path(pathOf(item.getParent()), item.getValue().name());
    }

    private static String path(String expression) {
        return expression.toLowerCase(Locale.ROOT);
    }

    /** Vuoto se non si è fermi: a routine finita non c'è nulla da leggere. */
    private String watchValue(String expression) {
        if (state == null || state.finished()) {
            return "";
        }
        var result = Watches.resolve(values, expression);
        return switch (result.status()) {
            case FOUND -> result.variable().value() == null ? "NULL" : result.variable().value();
            case OUT_OF_SCOPE -> I18n.t("debug.outOfScope");
            case NO_SUCH_PART -> I18n.t("debug.noSuchPart");
        };
    }

    /** «nome = valore» per il nome in quel punto del sorgente, o {@code null} se lì non c'è una variabile. */
    private String valueAt(int line, int column) {
        if (state == null || state.finished() || line >= code.getParagraphs().size()) {
            return null;
        }
        var expression = Watches.at(code.getText(line), column);
        if (expression.isEmpty() || Watches.resolve(values, expression.get()).status() != Watches.Status.FOUND) {
            return null;
        }
        return expression.get() + " = " + watchValue(expression.get());
    }

    /** F2: il valore del nome sotto il cursore, anche nella riga di stato per chi non vede il riquadro. */
    private void showValue() {
        String text = valueAt(code.getCurrentParagraph(), code.getCaretColumn());
        if (text == null) {
            status.setText(I18n.t("debug.noValue"));
            return;
        }
        status.setText(text);
        code.getCaretBounds().ifPresent(b -> {
            hover.setText(text);
            hover.show(code, b.getMinX(), b.getMaxY());
        });
    }

    private void watchAtCursor() {
        String selected = code.getSelectedText().strip();
        var expression = Watches.valid(selected) ? Optional.of(selected)
                : Watches.at(code.getText(code.getCurrentParagraph()), code.getCaretColumn());
        if (expression.isEmpty()) {
            status.setText(I18n.t("debug.noExpression"));
            return;
        }
        if (watches.getItems().stream().noneMatch(expression.get()::equalsIgnoreCase)) {
            watches.getItems().add(expression.get());
            watchesChanged.accept(List.copyOf(watches.getItems()));
        }
    }

    private void removeWatch() {
        int selected = watches.getSelectionModel().getSelectedIndex();
        if (selected >= 0) {
            watches.getItems().remove(selected);
            watchesChanged.accept(List.copyOf(watches.getItems()));
        }
    }

    private void runToCursor() {
        if (shownRoutine.isEmpty()) {
            return;
        }
        int line = code.getCurrentParagraph() + 1;
        await(run.runTo(new RoutineDebugger.Breakpoint(shownRoutine, line)), next -> {
            if (next.finished()) {
                status.setText(status.getText() + " " + I18n.t("debug.runToMissed", line));
            }
        });
    }

    private TreeItem<DebugSession.Variable> item(DebugSession.Variable v, String path) {
        TreeItem<DebugSession.Variable> out = new TreeItem<>(v);
        for (DebugSession.Variable child : v.children()) {
            out.getChildren().add(item(child, Watches.path(path, child.name())));
        }
        out.setExpanded(expanded.contains(path));
        out.expandedProperty().addListener((o, a, open) -> {
            if (open) {
                expanded.add(path);
            } else {
                expanded.remove(path);
            }
        });
        return out;
    }

    private void showVariables(List<DebugSession.Variable> next) {
        values = next;
        TreeItem<DebugSession.Variable> root = new TreeItem<>();
        for (DebugSession.Variable v : next) {
            root.getChildren().add(item(v, Watches.path("", v.name())));
        }
        variables.setRoot(root);
        watches.refresh();
    }

    /** F5 continua, F10 scavalca, F11 entra, Maiusc+F11 esce, Maiusc+F5 ferma, F9 punto di interruzione,
     * Ctrl+F10 esegue fino al cursore, F8 osserva, F2 mostra il valore. */
    private void key(KeyEvent e) {
        Button target = null;
        if (new KeyCodeCombination(KeyCode.F5).match(e)) {
            target = resume;
        } else if (new KeyCodeCombination(KeyCode.F5, KeyCombination.SHIFT_DOWN).match(e)) {
            target = stop;
        } else if (new KeyCodeCombination(KeyCode.F10).match(e)) {
            target = over;
        } else if (new KeyCodeCombination(KeyCode.F11).match(e)) {
            target = into;
        } else if (new KeyCodeCombination(KeyCode.F11, KeyCombination.SHIFT_DOWN).match(e)) {
            target = out;
        } else if (new KeyCodeCombination(KeyCode.F10, KeyCombination.CONTROL_DOWN).match(e)) {
            target = runTo;
        } else if (e.getCode() == KeyCode.F8) {
            target = watch;
        } else if (e.getCode() == KeyCode.F2) {
            showValue();
            e.consume();
        } else if (e.getCode() == KeyCode.F9) {
            toggle(code.getCurrentParagraph());
            e.consume();
        }
        if (target != null) {
            target.fire();
            e.consume();
        }
    }

    public void show() {
        stage.show();
    }

    public Stage stage() {
        return stage;
    }

    public void close() {
        stage.close();
    }

    /** Vero finché la finestra è aperta. */
    public boolean open() {
        return stage.isShowing();
    }

    /** Lancia la routine e mostra la prima fermata. */
    public void start(String routineId, String sql, boolean commit) {
        enable(false);
        status.setText(I18n.t("debug.running"));
        Fx.on(run.start(routineId, sql, points, commit), this::show, this::failed);
    }

    /** Aspetta la sessione esterna che ha acconsentito; chiudere la finestra smette di aspettare. */
    public void attach(String debugId, String routineId) {
        enable(false);
        status.setText(I18n.t("debug.waitingExternal"));
        Fx.on(run.attach(debugId, routineId, points), this::show, this::failed);
    }

    private void step(DebugSession.Step step) {
        await(run.step(step));
    }

    private void stepOut() {
        await(run.stepOut());
    }

    private void await(CompletableFuture<DebugRun.State> next) {
        await(next, shown -> { });
    }

    private void await(CompletableFuture<DebugRun.State> next, Consumer<DebugRun.State> then) {
        enable(false);
        idle.stop();
        warn(false);
        status.setText(I18n.t("debug.running"));
        Fx.on(next, result -> {
            show(result);
            if (open()) {
                then.accept(result);
            }
        }, this::failed);
    }

    private void show(DebugRun.State next) {
        if (!open()) {
            return;
        }
        refreshing = true;
        boolean newStop = state == null || next.stack() != state.stack();
        state = next;
        if (next.finished()) {
            stack.getItems().clear();
            changed = Set.of();
            showVariables(List.of());
            hover.hide();
            mark(-1);
            String outcome = run.external() ? "debug.externalDone"
                    : next.committed() ? "debug.committed" : "debug.rolledBack";
            status.setText(I18n.t(outcome));
            enable(false);
            idle.stop();
            warn(false);
        } else {
            if (newStop) {
                stack.getItems().setAll(next.stack());
                stack.getSelectionModel().selectFirst();
            }
            DebugSession.Frame f = stack.getSelectionModel().getSelectedItem();
            if (f != null && newStop) {
                String key = f.routineId() + "#" + next.stack().size();
                topChanged = Watches.changed(seen.getOrDefault(key, Map.of()), next.variables());
                seen.put(key, Watches.values(next.variables()));
            }
            changed = f != null && f.level() == 0 ? topChanged : Set.of();
            showVariables(next.variables());
            if (f != null) {
                shownRoutine = f.routineId();
                if (!code.getText().equals(next.source())) {
                    mark(-1);
                    code.replaceText(next.source());
                }
                DebugGutter.refresh(code);
                mark(f.line() - 1);
                status.setText(I18n.t("debug.stopped", f.name(), f.line()));
            }
            enable(true);
            idle.playFromStart();
        }
        refreshing = false;
    }

    private void mark(int line) {
        if (currentLine >= 0 && currentLine < code.getParagraphs().size()) {
            code.setParagraphStyle(currentLine, List.of());
        }
        currentLine = line < code.getParagraphs().size() ? line : -1;
        if (currentLine >= 0) {
            code.setParagraphStyle(currentLine, List.of("debug-current"));
            code.moveTo(currentLine, 0);
            code.requestFollowCaret();
        }
    }

    private void toggle(int line) {
        if (shownRoutine.isEmpty()) {
            return;
        }
        var point = new RoutineDebugger.Breakpoint(shownRoutine, line + 1);
        boolean on = !points.remove(point);
        if (on) {
            points.add(point);
        }
        DebugGutter.refresh(code);
        Fx.on(run.toggle(point, on), done -> { }, this::failed);
    }

    private void failed(Throwable t) {
        if (!open()) {
            return;
        }
        refreshing = false;
        enable(false);
        idle.stop();
        warn(false);
        status.setText(I18n.t("debug.failed"));
        Fx.error(I18n.t("debug.title"), t);
    }

    private void warn(boolean on) {
        warning.setVisible(on);
        warning.setManaged(on);
    }

    private void enable(boolean on) {
        for (Button b : List.of(resume, over, into, out, runTo)) {
            b.setDisable(!on);
        }
    }
}

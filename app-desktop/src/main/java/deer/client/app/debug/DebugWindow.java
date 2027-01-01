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
import deer.client.engine.DebugRun;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.IntConsumer;
import javafx.animation.PauseTransition;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.ToolBar;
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
    private final TableView<DebugSession.Variable> variables = A11y.name(new TableView<>(), I18n.t("debug.variables"));
    private final ListView<DebugSession.Frame> stack = A11y.name(new ListView<>(), I18n.t("debug.stack"));
    private final Label status = new Label();
    private final Label warning = new Label();
    private final PauseTransition idle = new PauseTransition();
    private final Button resume = button("debug.continue", Icon.RUN, () -> step(DebugSession.Step.CONTINUE));
    private final Button over = button("debug.over", null, () -> step(DebugSession.Step.OVER));
    private final Button into = button("debug.into", null, () -> step(DebugSession.Step.INTO));
    private final Button out = button("debug.out", null, this::stepOut);
    private final Button stop = button("debug.stop", Icon.STOP, this::close);
    private DebugRun.State state;
    private String shownRoutine = "";
    private int currentLine = -1;
    private boolean refreshing;

    public DebugWindow(Window owner, DebugRun run, String name, Set<RoutineDebugger.Breakpoint> points,
            int warnSeconds, IntConsumer warnChanged) {
        this.run = run;
        this.points = new HashSet<>(points);
        code.setEditable(false);
        code.getStyleClass().add("sql-editor");
        DebugGutter.install(code, line -> this.points.contains(
                new RoutineDebugger.Breakpoint(shownRoutine, line + 1)), this::toggle);
        variables.getColumns().add(column("debug.name", v -> v.name()));
        variables.getColumns().add(column("debug.type", v -> v.type()));
        variables.getColumns().add(column("debug.value", v -> v.value() == null ? "NULL" : v.value()));
        variables.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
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
        ToolBar bar = new ToolBar(resume, over, into, out, stop, secondsLabel, seconds);
        SplitPane side = new SplitPane(variables, stack);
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

    private static TableColumn<DebugSession.Variable, String> column(String key,
            Function<DebugSession.Variable, String> value) {
        TableColumn<DebugSession.Variable, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new javafx.beans.property.SimpleStringProperty(value.apply(d.getValue())));
        c.setPrefWidth(110);
        return c;
    }

    /** F5 continua, F10 scavalca, F11 entra, Maiusc+F11 esce, Maiusc+F5 ferma, F9 punto di interruzione. */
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

    private void step(DebugSession.Step step) {
        await(run.step(step));
    }

    private void stepOut() {
        await(run.stepOut());
    }

    private void await(CompletableFuture<DebugRun.State> next) {
        enable(false);
        idle.stop();
        warn(false);
        status.setText(I18n.t("debug.running"));
        Fx.on(next, this::show, this::failed);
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
            variables.getItems().clear();
            mark(-1);
            status.setText(I18n.t(next.committed() ? "debug.committed" : "debug.rolledBack"));
            enable(false);
            idle.stop();
            warn(false);
        } else {
            if (newStop) {
                stack.getItems().setAll(next.stack());
                stack.getSelectionModel().selectFirst();
            }
            DebugSession.Frame f = stack.getSelectionModel().getSelectedItem();
            variables.getItems().setAll(next.variables());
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
        for (Button b : List.of(resume, over, into, out)) {
            b.setDisable(!on);
        }
    }
}

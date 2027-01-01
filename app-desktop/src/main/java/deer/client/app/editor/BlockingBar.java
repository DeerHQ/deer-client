package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.LockWait;
import deer.client.engine.BlockingSnapshot;
import deer.client.engine.DatabaseSession;
import deer.client.engine.WaitGraph;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La striscia della scheda che dice perché l'istruzione è ferma e chi si sta bloccando. Controlla le attese
 * solo mentre un'istruzione gira oltre la soglia o una transazione è aperta, una lettura alla volta.
 */
public final class BlockingBar extends VBox {
    /** Ciò che la scheda sa fare. */
    public record Actions(Runnable cancelMine, Consumer<Boolean> endTransaction) {}

    private final Supplier<Optional<DatabaseSession>> session;
    private final IntSupplier threshold;
    private final FxPeriodic timer = new FxPeriodic(Duration.ofSeconds(1), this::tick);

    private final Label waitingText = wrapped();
    private final Label blockingText = wrapped();
    private final Button terminate = new Button(I18n.t("blocking.terminate"));
    private final FlowPane waitingRow;
    private final FlowPane blockingRow;

    private boolean running;
    private boolean pending;
    private boolean inFlight;
    private boolean denied;
    private long startedAt;
    private int ticks;
    private WaitGraph graph = new WaitGraph(java.util.List.of());
    private String blocker;

    public BlockingBar(Supplier<Optional<DatabaseSession>> session, IntSupplier threshold, Actions actions) {
        this.session = session;
        this.threshold = threshold;
        Button cancelMine = new Button(I18n.t("blocking.cancelMine"));
        cancelMine.setOnAction(e -> actions.cancelMine().run());
        terminate.setOnAction(e -> terminate());
        Button commit = new Button("Commit");
        commit.setOnAction(e -> actions.endTransaction().accept(true));
        Button rollback = new Button("Rollback");
        rollback.setOnAction(e -> actions.endTransaction().accept(false));
        waitingRow = row(waitingText, cancelMine, terminate, chainButton());
        blockingRow = row(blockingText, commit, rollback, chainButton());
        getChildren().addAll(waitingRow, blockingRow);
        display(waitingRow, false);
        display(blockingRow, false);
        display(this, false);
    }

    private static Label wrapped() {
        Label label = new Label();
        label.setWrapText(true);
        return label;
    }

    private static FlowPane row(javafx.scene.Node... nodes) {
        FlowPane row = new FlowPane(8, 4, nodes);
        row.setPadding(new Insets(4, 8, 4, 8));
        return row;
    }

    private Button chainButton() {
        Button chain = new Button(I18n.t("blocking.chain"));
        chain.setOnAction(e -> showChain());
        return chain;
    }

    private static void display(javafx.scene.Node node, boolean shown) {
        node.setVisible(shown);
        node.setManaged(shown);
    }

    /** Lo stato della scheda è cambiato: istruzione in corso e transazione aperta. */
    public void state(boolean nowRunning, boolean nowPending) {
        if (nowRunning && !running) {
            startedAt = System.nanoTime();
            denied = false;
        }
        running = nowRunning;
        pending = nowPending;
        if (!running) {
            display(waitingRow, false);
        }
        if (!pending) {
            display(blockingRow, false);
        }
        display(this, waitingRow.isVisible() || blockingRow.isVisible());
        if ((running || pending) && threshold.getAsInt() > 0) {
            timer.play();
        } else {
            timer.stop();
        }
    }

    private void tick() {
        ticks++;
        boolean slow = running && System.nanoTime() - startedAt >= threshold.getAsInt() * 1_000_000_000L;
        if (inFlight || denied || !(slow || pending && ticks % 2 == 0)) {
            return;
        }
        Optional<DatabaseSession> open = session.get().filter(DatabaseSession::reportsWaits);
        if (open.isEmpty()) {
            return;
        }
        inFlight = true;
        long run = startedAt;
        Fx.on(open.get().blocking(slow), snapshot -> {
            inFlight = false;
            if (run == startedAt) {
                show(snapshot, slow && running, pending);
            }
        }, e -> {
            inFlight = false;
            if (slow && running && run == startedAt) {
                show(new BlockingSnapshot(Fx.message(e), "", graph, java.util.OptionalInt.empty()), true, false);
            }
        });
    }

    /**
     * Mostra una lettura delle attese.
     *
     * @param slow l'istruzione in corso ha superato la soglia
     * @param open c'è una transazione aperta
     */
    public void show(BlockingSnapshot snapshot, boolean slow, boolean open) {
        graph = snapshot.graph();
        boolean waiting = false;
        if (!snapshot.denied().isEmpty()) {
            denied = true;
            blocker = null;
            if (slow) {
                waiting = true;
                waitingText.setText(I18n.t("blocking.denied", snapshot.denied()));
            }
        } else if (slow) {
            Optional<LockWait> wait = graph.waitOf(snapshot.self());
            blocker = wait.map(LockWait::blocker).orElse(null);
            String text = wait.map(BlockingBar::describe).orElse("");
            if (snapshot.progress().isPresent()) {
                text += (text.isEmpty() ? "" : "\n")
                        + I18n.t("blocking.progress", snapshot.progress().getAsInt());
            }
            waiting = !text.isEmpty();
            waitingText.setText(text);
        }
        display(terminate, blocker != null && canTerminate(blocker));
        int blocked = open && snapshot.denied().isEmpty() ? graph.blockedBy(snapshot.self()).size() : 0;
        if (blocked == 1) {
            blockingText.setText(I18n.t("blocking.blockingOne"));
        } else if (blocked > 1) {
            blockingText.setText(I18n.t("blocking.blockingMany", blocked));
        }
        display(waitingRow, waiting);
        display(blockingRow, blocked > 0);
        display(this, waiting || blocked > 0);
    }

    private static String describe(LockWait w) {
        String text = w.txSeconds() < 0 ? I18n.t("blocking.waiting", w.blocker())
                : w.txSeconds() < 120 ? I18n.t("blocking.waitingSeconds", w.blocker(), w.txSeconds())
                : I18n.t("blocking.waitingMinutes", w.blocker(), w.txSeconds() / 60);
        String who = w.program().isBlank() ? w.user() : w.program() + " (" + w.user() + ")";
        String sql = w.lastSql().replaceAll("\\s+", " ").strip();
        if (sql.length() > 200) {
            sql = sql.substring(0, 200) + "…";
        }
        if (!who.isBlank()) {
            text += "\n" + who;
        }
        return sql.isEmpty() ? text : text + "\n" + sql;
    }

    private boolean canTerminate(String id) {
        try {
            return session.get().map(s -> s.plugin().terminateSessionSql(id).isPresent()).orElse(false);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void terminate() {
        String id = blocker;
        Optional<DatabaseSession> open = session.get();
        if (id == null || open.isEmpty()
                || !Fx.confirm(I18n.t("blocking.terminate"), I18n.t("blocking.terminateConfirm", id))) {
            return;
        }
        try {
            Fx.on(open.get().metadata().terminateSession(id), done -> { },
                    e -> Fx.error(I18n.t("blocking.terminate"), e));
        } catch (deer.client.db.DatabaseException e) {
            Fx.error(I18n.t("blocking.terminate"), e);
        }
    }

    private void showChain() {
        TreeItem<String> root = new TreeItem<>();
        graph.chains().forEach(n -> root.getChildren().add(item(n)));
        TreeView<String> tree = A11y.name(new TreeView<>(root), I18n.t("blocking.chain.title"));
        tree.setShowRoot(false);
        StackPane content = new StackPane(tree);
        content.getStyleClass().add("tool-window");
        Stage stage = new Stage();
        Scene scene = new Scene(content, 420, 320);
        if (getScene() != null) {
            scene.getStylesheets().addAll(getScene().getStylesheets());
            stage.initOwner(getScene().getWindow());
        }
        scene.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) {
                stage.close();
            }
        });
        stage.setScene(scene);
        stage.setTitle(I18n.t("blocking.chain.title"));
        stage.show();
        tree.requestFocus();
    }

    private static TreeItem<String> item(WaitGraph.Node node) {
        TreeItem<String> item = new TreeItem<>(I18n.t("blocking.session", node.session()));
        item.setExpanded(true);
        node.waiting().forEach(n -> item.getChildren().add(item(n)));
        return item;
    }
}

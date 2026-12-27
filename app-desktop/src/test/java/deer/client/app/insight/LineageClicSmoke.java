package deer.client.app.insight;

import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.input.MouseButton;
import javafx.scene.robot.Robot;
import javafx.util.Duration;

/**
 * I clic del lineage con il mouse vero, nel modo «analisi» di UiSmoke:
 * un clic mette la colonna al centro, un doppio clic apre anche la vista in
 * cui il passaggio è scritto.
 */
final class LineageClicSmoke {
    private final Consumer<String> fail;
    private final Runnable then;

    private LineageClicSmoke(Consumer<String> fail, Runnable then) {
        this.fail = fail;
        this.then = then;
    }

    /**
     * @param fail riceve ogni problema
     * @param then parte alla fine, anche con problemi
     */
    static void run(AppContext app, ConnectionProfile profile, Consumer<String> fail, Runnable then) {
        new LineageClicSmoke(fail, then).clicks(app, profile);
    }

    private void clicks(AppContext app, ConnectionProfile profile) {
        List<String> opened = new ArrayList<>();
        InsightHost recorder = new InsightHost() {
            @Override
            public void openEditor(ConnectionProfile p, String sql) {
                opened.add(sql);
            }

            @Override
            public void openObject(ConnectionProfile p, MetaNode node) {
                opened.add(node.kind() + " " + node.name());
            }
        };
        LineageWindow.show(app, recorder, profile, null, null, "totali", "totale").whenComplete((w, e) ->
                Platform.runLater(() -> {
                    if (e != null) {
                        fail.accept("lineage, clic: " + e);
                        then.run();
                        return;
                    }
                    waitFor(() -> w.loaded() && w.node("ordini.importo") != null, 150, () -> later(0.5, () -> {
                        click(w, "ordini.importo", 1);
                        later(1, () -> {
                            check(w.root().label().equals("ordini.importo") && opened.isEmpty(),
                                    "lineage: un clic su ordini.importo, al centro " + w.root() + ", aperti " + opened);
                            // A valle: il primo clic la porta al centro e sotto il mouse resta il vuoto.
                            click(w, "totali.totale", 2);
                            later(1, () -> {
                                check(w.root().label().equals("totali.totale") && opened.equals(List.of("VIEW totali")),
                                        "lineage: doppio clic a valle, al centro " + w.root() + ", aperti " + opened);
                                click(w, "ordini.importo", 2);
                                later(1, () -> {
                                    check(w.root().label().equals("ordini.importo")
                                                    && opened.equals(List.of("VIEW totali", "VIEW totali")),
                                            "lineage: doppio clic a monte, al centro " + w.root() + ", aperti "
                                                    + opened);
                                    w.stage().close();
                                    then.run();
                                });
                            });
                        });
                    }));
                }));
    }

    /** Clic del mouse al centro di un nodo, a 120 millisecondi uno dall'altro. */
    private void click(LineageWindow w, String label, int times) {
        Button b = w.node(label);
        if (b == null) {
            fail.accept("lineage: non c'è il nodo " + label);
            return;
        }
        var at = b.localToScreen(b.getWidth() / 2, b.getHeight() / 2);
        Robot robot = new Robot();
        robot.mouseMove(at);
        for (int i = 0; i < times; i++) {
            later(0.05 + 0.12 * i, () -> robot.mouseClick(MouseButton.PRIMARY));
        }
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail.accept(what);
        }
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable next) {
        if (condition.getAsBoolean()) {
            next.run();
        } else if (tries <= 0) {
            fail.accept("lineage, clic: attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, next));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}

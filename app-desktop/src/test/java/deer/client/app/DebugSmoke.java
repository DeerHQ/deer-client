package deer.client.app;

import deer.client.app.debug.DebugWindow;
import deer.client.db.MetaNode;
import deer.client.db.debug.DebugSession;
import deer.client.db.debug.RoutineDebugger;
import deer.client.engine.DebugRun;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.event.Event;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;

/** Il modo «debug» di {@link UiSmoke}: la finestra del debug con un motore finto, usata da tastiera. */
final class DebugSmoke {
    private final Stage stage;
    private final Consumer<Boolean> done;
    private final List<String> calls = new CopyOnWriteArrayList<>();

    DebugSmoke(Stage stage, Consumer<Boolean> done) {
        this.stage = stage;
        this.done = done;
    }

    void run() {
        DebugRun run = new DebugRun(engine(), () -> connection(), () -> connection());
        DebugWindow window = new DebugWindow(stage, run, "finta", Set.of(), 60, s -> { },
                List.of("x", "assente"), w -> { });
        window.show();
        window.start("1", "SELECT finta()", false);
        later(() -> {
            press(window, KeyCode.F11);
            later(() -> {
                press(window, KeyCode.F10);
                later(() -> {
                    Event.fireEvent(window.stage().getScene().getRoot(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "",
                            KeyCode.F10, false, true, false, false));
                    later(() -> {
                    window.close();
                    later(() -> {
                        boolean ok = calls.contains("INTO") && calls.contains("OVER") && calls.contains("CONTINUE")
                                && calls.contains("abort");
                        System.out.println("SMOKE debug: comandi=" + calls + " ok=" + ok);
                        done.accept(ok);
                    });
                    });
                });
            });
        });
    }

    private static void later(Runnable then) {
        PauseTransition wait = new PauseTransition(Duration.seconds(1));
        wait.setOnFinished(e -> then.run());
        wait.play();
    }

    private static void press(DebugWindow window, KeyCode key) {
        Event.fireEvent(window.stage().getScene().getRoot(),
                new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, false, false, false));
    }

    /** La routine finta resta in esecuzione finché il debug non la interrompe. */
    private Connection connection() {
        var latch = new java.util.concurrent.CountDownLatch(1);
        Statement statement = (Statement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Statement.class}, (p, m, a) -> {
                    if (m.getName().equals("execute")) {
                        latch.await();
                    } else if (m.getName().equals("cancel")) {
                        latch.countDown();
                    }
                    return m.getReturnType() == boolean.class ? Boolean.FALSE : null;
                });
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                (p, m, a) -> m.getName().equals("createStatement") ? statement
                        : m.getReturnType() == boolean.class ? Boolean.FALSE : null);
    }

    private RoutineDebugger engine() {
        DebugSession session = new DebugSession() {
            @Override
            public void awaitEntry() { }

            @Override
            public void setBreakpoint(RoutineDebugger.Breakpoint b) { }

            @Override
            public void removeBreakpoint(RoutineDebugger.Breakpoint b) { }

            @Override
            public void resume(Step step) {
                calls.add(step.name());
            }

            @Override
            public List<Frame> stack() {
                return List.of(new Frame(0, "1", "finta", 2));
            }

            @Override
            public List<Variable> variables(int level) {
                return List.of(new Variable("x", "integer", "1", false));
            }

            @Override
            public String source(String routineId) {
                return "\nBEGIN\n  x := 1;\nEND";
            }

            @Override
            public void cancel() { }

            @Override
            public void abort() {
                calls.add("abort");
            }
        };
        return new RoutineDebugger() {
            @Override
            public List<Target> targets(Connection control, MetaNode routine) {
                return List.of();
            }

            @Override
            public Check check(Connection control, String routineId) {
                return Check.OK;
            }

            @Override
            public List<Integer> bodyStarts(String sourceText) {
                return List.of();
            }

            @Override
            public List<deer.client.core.Explanation> notRolledBack() {
                return List.of();
            }

            @Override
            public DebugSession open(Connection control, Connection target, String routineId) {
                return session;
            }
        };
    }
}

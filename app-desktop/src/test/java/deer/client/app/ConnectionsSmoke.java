package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «connections» di {@link UiSmoke}: annullamento di un'apertura lenta
 * (dalla barra di stato e da {@link SessionManager}), tempo d'apertura, e una
 * connessione per editor con la sua transazione. Verso un server finto che
 * accetta la connessione TCP e poi non risponde.
 */
final class ConnectionsSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile sqlite;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<Socket> accepted = new CopyOnWriteArrayList<>();
    private ServerSocket hole;

    ConnectionsSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile sqlite, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            hole = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            failures.add("server finto: " + e);
            end();
            return;
        }
        Thread.ofVirtual().start(() -> {
            while (!hole.isClosed()) {
                try {
                    accepted.add(hole.accept());
                } catch (IOException e) {
                    return;
                }
            }
        });
        cancelFromStatusBar();
    }

    private ConnectionProfile mute(String id, int timeout) {
        int port = hole.getLocalPort();
        return new ConnectionProfile(id, "Server muto " + id, "h2", "127.0.0.1", port, "", "",
                "jdbc:h2:tcp://127.0.0.1:" + port + "/./muto", Map.of(), Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS.withConnectTimeout(timeout));
    }

    /** Un'apertura verso il server muto si annulla dalla barra di stato, e il profilo si riapre. */
    private void cancelFromStatusBar() {
        ConnectionProfile p = mute("annulla", 60);
        CompletableFuture<DatabaseSession> first = app.sessions().connect(p);
        later(1.0, () -> {
            ConnectingIndicator indicator = (ConnectingIndicator) stage.getScene().getRoot()
                    .lookup(".connecting-indicator");
            String text = indicator == null ? "" : indicator.text();
            System.out.println("SMOKE apertura: in corso=" + app.sessions().isConnecting(p.id()) + " barra=«" + text
                    + "» socket=" + accepted.size());
            if (!app.sessions().isConnecting(p.id()) || !text.contains(p.name())) {
                failures.add("l'apertura in corso non si vede nella barra di stato");
            }
            UiSmoke.snapshot(stage, base + "-connecting.png");
            long start = System.nanoTime();
            if (indicator != null) {
                indicator.fire();
            }
            later(0.5, () -> {
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                boolean cancelled = first.isCompletedExceptionally()
                        && SessionManager.cancelled(catchIt(first::join));
                System.out.println("SMOKE annulla: annullata=" + cancelled + " in corso="
                        + app.sessions().isConnecting(p.id()) + " barra visibile=" + indicator.isVisible()
                        + " dopo " + ms + " ms");
                if (!cancelled || app.sessions().isConnecting(p.id()) || indicator.isVisible()) {
                    failures.add("l'annullamento non ha fermato l'apertura");
                }
                CompletableFuture<DatabaseSession> second = app.sessions().connect(p);
                boolean fresh = second != first && app.sessions().isConnecting(p.id());
                System.out.println("SMOKE riapertura dopo l'annullamento: nuova apertura=" + fresh);
                if (!fresh) {
                    failures.add("dopo l'annullamento il profilo non si riapre");
                }
                later(0.3, () -> {
                    app.sessions().cancelConnect(p.id());
                    later(1.5, () -> {
                        long open = accepted.stream().filter(s -> !closedByPeer(s)).count();
                        System.out.println("SMOKE socket a metà ancora aperte=" + open);
                        if (open > 0) {
                            failures.add("restano socket aperte dopo l'annullamento");
                        }
                        timeout();
                    });
                });
            });
        });
    }

    /** Con un tempo d'apertura di un secondo, il server muto fa fallire l'apertura, senza che sia annullata. */
    private void timeout() {
        ConnectionProfile p = mute("tempo", 1);
        long start = System.nanoTime();
        CompletableFuture<DatabaseSession> f = app.sessions().connect(p);
        f.whenComplete((s, e) -> javafx.application.Platform.runLater(() -> {
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            System.out.println("SMOKE tempo d'apertura: errore=«" + (e == null ? "" : Fx.message(e)) + "» dopo " + ms
                    + " ms");
            if (e == null || SessionManager.cancelled(e) || ms > 5_000) {
                failures.add("il tempo d'apertura non è stato rispettato");
            }
            perEditor();
        }));
    }

    /** Due editor sullo stesso profilo con una connessione per editor: transazioni separate. */
    private void perEditor() {
        ConnectionProfile p = sqlite.withOptions(sqlite.options()
                .withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR));
        try {
            app.connections().save(p);
        } catch (IOException e) {
            failures.add("profilo non salvato: " + e);
            end();
            return;
        }
        window.openEditor(p, "SELECT 1", false);
        window.openEditor(p, "SELECT 2", false);
        List<SqlEditorTab> tabs = editors(stage.getScene().getRoot());
        if (tabs.size() < 2) {
            failures.add("editor non aperti");
            end();
            return;
        }
        SqlEditorTab one = tabs.get(tabs.size() - 2);
        SqlEditorTab two = tabs.getLast();
        on(app.sessions().connectEditor(one, p).thenCombine(app.sessions().connectEditor(two, p), List::of),
                pair -> {
                    DatabaseSession s1 = pair.get(0);
                    DatabaseSession s2 = pair.get(1);
                    try {
                        s1.setAutoCommit(false).get();
                        s1.execute("INSERT INTO clienti (nome) VALUES ('Prova smoke')", ExecutionOptions.DEFAULT)
                                .get();
                    } catch (Exception e) {
                        failures.add("modifica nel primo editor: " + e);
                    }
                    List<DatabaseSession> pending = deer.client.app.shell.PendingTransactionsDialog.pending(app);
                    boolean separate = s1 != s2 && s1.transactionPending() && !s2.transactionPending();
                    boolean listed = pending.contains(s1) && !pending.contains(s2)
                            && app.sessions().editorTitle(s1).isPresent();
                    boolean own = one.openSession().orElse(null) == s1 && two.openSession().orElse(null) == s2
                            && app.sessions().session(p.id()).isEmpty();
                    System.out.println("SMOKE editor: connessioni separate=" + separate + " in sospeso elencata="
                            + listed + " titolo=" + app.sessions().editorTitle(s1).orElse("") + " proprie=" + own);
                    if (!separate || !listed || !own) {
                        failures.add("la connessione per editor non è separata");
                    }
                    UiSmoke.snapshot(stage, base + "-editors.png");
                    on(s1.rollback(), v -> {
                        boolean released = app.sessions().releaseEditor(one);
                        boolean gone = !app.sessions().all().contains(s1) && app.sessions().all().contains(s2);
                        System.out.println("SMOKE chiusura editor: rilasciata=" + released + " chiusa solo la sua="
                                + gone);
                        if (!released || !gone) {
                            failures.add("la connessione dell'editor non si chiude con lui");
                        }
                        end();
                    });
                });
    }

    private <T> void on(CompletableFuture<T> f, Consumer<T> ok) {
        Fx.on(f, ok, e -> {
            failures.add(Fx.message(e));
            end();
        });
    }

    private void end() {
        try {
            if (hole != null) {
                hole.close();
            }
            for (Socket s : accepted) {
                s.close();
            }
        } catch (IOException ignored) {
            // Fine della prova.
        }
        System.out.println("SMOKE connections: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private static boolean closedByPeer(Socket s) {
        try {
            s.setSoTimeout(200);
            while (s.getInputStream().read() >= 0) {
                // Scarta.
            }
            return true;
        } catch (java.net.SocketTimeoutException e) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static Throwable catchIt(Runnable r) {
        try {
            r.run();
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    private static List<SqlEditorTab> editors(Parent root) {
        List<SqlEditorTab> out = new ArrayList<>();
        for (Node n : root.lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && !out.contains(e)) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}

package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.tools.DataCompareDialog;
import deer.client.app.tools.MultiRunWindow;
import deer.client.app.tools.MultiRunWindow.Instance;
import deer.client.app.tools.MultiRunWindow.State;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.engine.InstanceComparison.Verdict;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import javafx.scene.control.Button;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * «Esegui su più connessioni»: tre copie SQLite della stessa tabella
 * (uguale, diversa, senza la tabella), una query che non finisce fermata da
 * sola, il riferimento cambiato dopo, le differenze per chiave e il rifiuto di
 * una modifica nell'editor.
 */
final class PiuConnessioniSmoke {
    private static final String ENDLESS = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n)"
            + " SELECT COUNT(*) AS c FROM n";

    private final AppContext app;
    private final ProvaFile prova;
    private final BiConsumer<Stage, String> snapshot;

    PiuConnessioniSmoke(AppContext app, ProvaFile prova, BiConsumer<Stage, String> snapshot) {
        this.app = app;
        this.prova = prova;
        this.snapshot = snapshot;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("deer-piu-connessioni");
        ConnectionProfile a = database(dir, "uno", Environment.DEV, "(1, 'Ada'), (2, 'Grace')");
        ConnectionProfile b = database(dir, "due", Environment.TEST, "(2, 'Grace'), (1, 'Ada')");
        ConnectionProfile c = database(dir, "tre", Environment.PROD, "(1, 'Ada'), (2, 'Barbara'), (3, 'Alan')");
        ConnectionProfile d = database(dir, "quattro", Environment.UAT, null);
        for (ConnectionProfile p : List.of(a, b, c, d)) {
            app.connections().save(p);
        }
        try {
            compares(a, b, c, d);
            new SqlGeneratoSmoke(app, prova).steps(a);
            stopsOne(a);
            groupWindows();
            stopsOnlyItsOwnConnecting();
            refusesWrites(a);
            dedicatedIsNotShared(a);
        } finally {
            fx(() -> {
                Window.getWindows().stream().filter(w -> w instanceof Stage s
                        && List.of(I18n.t("multi.title"), I18n.t("datacompare.title")).contains(s.getTitle())).toList()
                        .forEach(Window::hide);
                for (ConnectionProfile p : List.of(a, b, c, d)) {
                    app.sessions().disconnect(p.id());
                }
                return null;
            });
            for (ConnectionProfile p : List.of(a, b, c, d)) {
                app.connections().delete(p.id());
            }
        }
    }

    private void compares(ConnectionProfile a, ConnectionProfile b, ConnectionProfile c, ConnectionProfile d)
            throws Exception {
        MultiRunWindow w = fx(() -> MultiRunWindow.show(app, a, "SELECT id, nome FROM persone", null, (p, s) -> { }));
        awaitWindow(I18n.t("multi.title"));
        prova.check(fx(() -> button(w.stage(), "multi.run").isDisabled()), "con una sola connessione si può eseguire");
        fx(() -> {
            w.confirmWith(production -> true);
            List.of(b, c, d).forEach(p -> w.choose(p.id(), true));
            button(w.stage(), "multi.run").fire();
            return null;
        });
        prova.check(await(() -> fx(() -> !w.busy() && of(w, b).comparison().isPresent()
                && of(w, c).comparison().isPresent())), "le quattro connessioni non finiscono");
        prova.check(fx(() -> of(w, b).comparison().orElseThrow().verdict()) == Verdict.EQUAL, "due: "
                + fx(() -> w.verdict(of(w, b))));
        prova.check(fx(() -> w.verdict(of(w, c))).equals(I18n.t("multi.different", 2L, 1L, 1L)), "tre: "
                + fx(() -> w.verdict(of(w, c))));
        prova.check(fx(() -> of(w, d).state()) == State.FAILED, "senza la tabella non è un errore");
        fx(() -> {
            snapshot.accept(w.stage(), "piu-connessioni");
            return null;
        });
        fx(() -> {
            w.setReference(d.id());
            return null;
        });
        prova.check(fx(() -> w.verdict(of(w, b))).equals(I18n.t("multi.noReference")),
                "con un riferimento in errore si confronta lo stesso");
        fx(() -> {
            w.setReference(c.id());
            return null;
        });
        prova.check(await(() -> fx(() -> of(w, a).comparison().isPresent())), "cambiato il riferimento non riconfronta");
        prova.check(fx(() -> w.verdict(of(w, a))).equals(I18n.t("multi.different", 1L, 2L, 1L)),
                "uno contro tre: " + fx(() -> w.verdict(of(w, a))));

        DataCompareDialog cmp = fx(() -> w.showDifferences(of(w, a)));
        var result = fx(() -> {
            cmp.keys().setText("id");
            return cmp.compare();
        }).get();
        prova.check(result.onlyLeft() == 1 && result.different() == 1 && result.equal() == 1,
                "differenze: " + result.onlyLeft() + "/" + result.different() + "/" + result.equal());
        fx(() -> {
            cmp.stage().close();
            w.stage().close();
            return null;
        });
    }

    /** Le due finestre dei gruppi si aprono e si chiudono. */
    private void groupWindows() throws Exception {
        for (Stage s : fx(() -> List.of(deer.client.app.tools.ConnectionGroupsDialog.show(app),
                deer.client.app.automation.GroupScriptWindow.show(app)))) {
            fx(() -> {
                snapshot.accept(s, "gruppi");
                s.close();
                return null;
            });
        }
    }

    /** La connessione aperta apposta non è quella condivisa e non compare tra quelle dell'utente. */
    private void dedicatedIsNotShared(ConnectionProfile a) throws Exception {
        var shared = fx(() -> app.sessions().connect(a)).get(30, TimeUnit.SECONDS);
        var own = fx(() -> app.sessions().connectDedicated(a, "prova")).get(30, TimeUnit.SECONDS);
        try {
            prova.check(own != shared && app.sessions().all().contains(shared) && !app.sessions().all().contains(own),
                    "la connessione aperta apposta è tra quelle dell'utente");
        } finally {
            own.close();
        }
    }

    /** Una query che non finisce si ferma da sola, o chiudendo la finestra. */
    private void stopsOne(ConnectionProfile a) throws Exception {
        MultiRunWindow w = fx(() -> MultiRunWindow.show(app, a, ENDLESS, null, (p, s) -> { }));
        Instance first = fx(() -> of(w, a));
        Instance other = fx(() -> w.instances().stream().filter(i -> i != first).findFirst().orElseThrow());
        fx(() -> {
            w.confirmWith(production -> true);
            w.choose(other.profile().id(), true);
            w.run();
            return null;
        });
        prova.check(await(() -> fx(() -> first.state() == State.RUNNING && other.state() == State.RUNNING)),
                "le due query lunghe non partono insieme");
        fx(() -> {
            w.stop(first);
            return null;
        });
        prova.check(fx(() -> first.state()) == State.STOPPED, "«Ferma questa» non la ferma");
        prova.check(fx(() -> other.state()) == State.RUNNING, "«Ferma questa» ha fermato anche l'altra");
        fx(() -> {
            button(w.stage(), "multi.stop").fire();
            return null;
        });
        prova.check(fx(() -> !w.busy()), "«Ferma tutte» lascia qualcosa che gira");
        fx(() -> {
            w.stage().close();
            return null;
        });
    }

    /** «Ferma tutte» mentre si collega: ciò che aspetta anche un editor continua ad aprirsi. */
    private void stopsOnlyItsOwnConnecting() throws Exception {
        try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            ConnectionProfile shared = silent("condivisa", silent.getLocalPort());
            ConnectionProfile mine = silent("sola", silent.getLocalPort());
            app.connections().save(shared);
            app.connections().save(mine);
            try {
                MultiRunWindow w = fx(() -> MultiRunWindow.show(app, shared, "SELECT 1", null, (p, s) -> { }));
                fx(() -> {
                    w.choose(mine.id(), true);
                    w.run();
                    app.sessions().connect(shared);
                    w.stop();
                    return null;
                });
                prova.check(fx(() -> !w.busy()), "«Ferma tutte» non ferma chi si sta collegando");
                prova.check(fx(() -> app.sessions().isConnecting(shared.id())),
                        "fermare la finestra annulla l'apertura che aspetta anche un editor");
                prova.check(fx(() -> !app.sessions().isConnecting(mine.id())),
                        "l'apertura chiesta dalla sola finestra continua");
                fx(() -> {
                    w.stage().close();
                    return null;
                });
            } finally {
                for (ConnectionProfile p : List.of(shared, mine)) {
                    fx(() -> app.sessions().cancelConnect(p.id()));
                    app.connections().delete(p.id());
                }
            }
        }
    }

    /** Un server che accetta e non risponde: la connessione resta in apertura. */
    private static ConnectionProfile silent(String name, int port) {
        return new ConnectionProfile("smoke-piu-" + name, "Istanza " + name, "postgresql", "127.0.0.1", port, "prova",
                "", "", Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }

    /** Dall'editor: una modifica non apre la finestra e l'output dice perché. */
    private void refusesWrites(ConnectionProfile a) throws Exception {
        SqlEditorTab writes = fx(() -> new SqlEditorTab(app, "prova", a, "DELETE FROM persone WHERE id = 1", null));
        fx(() -> {
            writes.runOnConnections();
            return null;
        });
        prova.check(fx(() -> writes.outputText()).contains(I18n.t("multi.onlyReads")), "la modifica non è rifiutata: "
                + fx(writes::outputText));
        prova.check(fx(() -> titled().isEmpty()), "per una modifica si apre la finestra");
        SqlEditorTab reads = fx(() -> new SqlEditorTab(app, "prova", a, "SELECT * FROM persone", null));
        fx(() -> {
            reads.runOnConnections();
            return null;
        });
        prova.check(await(() -> fx(() -> titled().size() == 1)), "per una lettura la finestra non si apre");
        fx(() -> {
            titled().forEach(Window::hide);
            return null;
        });
    }

    private static List<Window> titled() {
        return Window.getWindows().stream().filter(w -> w instanceof Stage s
                && I18n.t("multi.title").equals(s.getTitle())).toList();
    }

    private static Instance of(MultiRunWindow w, ConnectionProfile p) {
        return w.instances().stream().filter(i -> i.profile().id().equals(p.id())).findFirst().orElseThrow();
    }

    private static Button button(Stage stage, String key) {
        return stage.getScene().getRoot().lookupAll(".button").stream().filter(Button.class::isInstance)
                .map(Button.class::cast).filter(b -> I18n.t(key).equals(b.getText())).findFirst().orElseThrow();
    }

    private static ConnectionProfile database(Path dir, String name, Environment env, String rows) throws Exception {
        Path file = dir.resolve(name + ".db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file); Statement st = c.createStatement()) {
            st.execute(rows == null ? "CREATE TABLE altro (id INTEGER)"
                    : "CREATE TABLE persone (id INTEGER PRIMARY KEY, nome TEXT)");
            if (rows != null) {
                st.execute("INSERT INTO persone VALUES " + rows);
            }
        }
        return new ConnectionProfile("smoke-piu-" + name, "Istanza " + name, "sqlite", "", 0, file.toString(), "", "",
                Map.of(), env, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }
}

package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.engine.MetadataCache;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «catalogo-condiviso» della prova dell'interfaccia:
 * apre due schede dell'editor sulla stessa connessione e controlla che il
 * catalogo per il completamento si legga una volta sola. Poi esegue un DDL
 * dalla prima scheda e controlla che la seconda veda la tabella nuova.
 * Stampa il tempo al catalogo pronto della prima scheda (lettura vera) e
 * della seconda (dalla cache condivisa). Sul database di
 * {@code scripts/perf-home.py} o di {@code scripts/smoke-home.py}.
 */
public final class CatalogoCondivisoSmoke {
    private static final String NEW_TABLE = "smoke_catalogo_condiviso";
    private static final long TIMEOUT_MS = 120_000;

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();

    public CatalogoCondivisoSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor,
            ConnectionProfile profile, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.profile = profile;
        this.finish = finish;
    }

    public void run() {
        SqlEditorTab first = open("SELECT 1");
        if (first == null) {
            fail("prima scheda non aperta");
            return;
        }
        first.runCurrent();
        waitFor(() -> app.sessions().isOpen(profile.id()) && !first.isRunning(), "connessione", () -> {
            long start = System.nanoTime();
            first.catalog().prime();
            waitFor(() -> ready(first), "catalogo della prima scheda", () -> {
                double firstMs = (System.nanoTime() - start) / 1e6;
                MetadataCache cache = app.sessions().metadataCache(profile.id());
                int readsAfterFirst = cache.reads();
                int tables = first.catalog().tables(null).size();
                SqlEditorTab second = open("SELECT 2");
                if (second == null || second == first) {
                    fail("seconda scheda non aperta");
                    return;
                }
                long start2 = System.nanoTime();
                second.catalog().prime();
                waitFor(() -> ready(second), "catalogo della seconda scheda", () -> {
                    double secondMs = (System.nanoTime() - start2) / 1e6;
                    int readsAfterSecond = cache.reads();
                    line("CATALOGO tabelle=%d prima-scheda=%.1f ms seconda-scheda=%.1f ms letture=%d poi %d",
                            tables, firstMs, secondMs, readsAfterFirst, readsAfterSecond);
                    if (readsAfterSecond != readsAfterFirst) {
                        failures.add("la seconda scheda ha riletto il catalogo: " + readsAfterFirst + " → "
                                + readsAfterSecond);
                    }
                    if (second.catalog().tables(null).size() != tables) {
                        failures.add("le due schede vedono tabelle diverse");
                    }
                    afterDdl(first, second);
                });
            });
        });
    }

    /** Un DDL dalla prima scheda: la seconda deve vedere la tabella nuova. */
    private void afterDdl(SqlEditorTab first, SqlEditorTab second) {
        if (profile.readOnly()) {
            line("CATALOGO dopo-ddl saltato: connessione in sola lettura");
            end();
            return;
        }
        select(first);
        first.code().replaceText("CREATE TABLE " + NEW_TABLE + " (id INTEGER PRIMARY KEY)");
        first.code().moveTo(0);
        first.runCurrent();
        // Senza auto-commit il DDL si vede dalla connessione dei metadati solo dopo il commit.
        waitFor(() -> !first.isRunning(), "DDL", () -> {
            if (!profile.autoCommit()) {
                first.transaction(true);
            }
            seesNewTable(second);
        });
    }

    private void seesNewTable(SqlEditorTab second) {
        waitFor(() -> second.catalog().find(null, NEW_TABLE).isPresent(),
                "tabella nuova nella seconda scheda", () -> {
                    line("CATALOGO dopo-ddl la seconda scheda vede %s", NEW_TABLE);
                    // Niente DROP: chiederebbe conferma; il database di prova si rifà a ogni corsa.
                    end();
                });
    }

    private static boolean ready(SqlEditorTab tab) {
        CatalogCache c = tab.catalog();
        return c != null && c.loadedTables(null).map(t -> !t.isEmpty()).orElse(false);
    }

    private SqlEditorTab open(String sql) {
        openEditor.accept(profile, sql);
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    return e;
                }
            }
        }
        return null;
    }

    private static void select(SqlEditorTab tab) {
        if (tab.getTabPane() != null) {
            tab.getTabPane().getSelectionModel().select(tab);
        }
    }

    private void waitFor(BooleanSupplier condition, String what, Runnable then) {
        long deadline = System.currentTimeMillis() + TIMEOUT_MS;
        Runnable[] check = new Runnable[1];
        check[0] = () -> {
            if (condition.getAsBoolean()) {
                then.run();
            } else if (System.currentTimeMillis() > deadline) {
                MetadataCache cache = app.sessions().metadataCache(profile.id());
                fail("tempo scaduto: " + what + " (generazione " + cache.generation() + ", letture "
                        + cache.reads() + ")");
            } else {
                PauseTransition p = new PauseTransition(Duration.millis(20));
                p.setOnFinished(e -> check[0].run());
                p.play();
            }
        };
        check[0].run();
    }

    private void fail(String why) {
        failures.add(why);
        end();
    }

    private void end() {
        failures.forEach(f -> System.out.println("CATALOGO ERRORE " + f));
        System.out.println(failures.isEmpty() ? "CATALOGO OK" : "CATALOGO FALLITO");
        finish.accept(failures.isEmpty());
    }

    private static void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }
}

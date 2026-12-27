package deer.client.app.editor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.core.perf.PerfTrace;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.stage.Stage;

/**
 * Il modo «fasi-esterne» della prova dell'interfaccia: prepara
 * un editor e poi non fa nient'altro. L'input lo manda un
 * altro programma, con XTest come un utente, che guarda lo schermo da fuori; qui il registro delle fasi è
 * acceso e alla fine le esecuzioni vanno in un file JSON, per confrontare la somma delle fasi con
 * il tempo «tasto → risultato visibile» misurato dall'esterno.
 *
 * <p>Argomenti: {@code fasi-esterne <motore> <scenario> <file-di-fine> <uscita.json>}.
 * L'editor contiene le due query dello scenario, una per riga: Ctrl+Home e
 * Ctrl+Fine scelgono quale eseguire. Le righe {@code FASI-ESTERNE} dicono
 * dove sono finestra, editor e risultati sullo schermo. La prova finisce
 * quando compare il file di fine. Gli istanti sono {@link System#nanoTime()},
 * che su Linux è {@code CLOCK_MONOTONIC} come {@code time.monotonic_ns()} di
 * Python: si confrontano senza conversioni.
 */
public final class FasiEsterneSmoke {
    /** Le due query di ogni scenario: cambiano solo l'ordine, così la griglia cambia a ogni esecuzione. */
    static List<String> queries(DatabasePlugin plugin, MetaNode table, String scenario) {
        return switch (scenario) {
            case "select200" -> List.of(LatenzaSmoke.firstRows(plugin, table, 200, false),
                    LatenzaSmoke.firstRows(plugin, table, 200, true));
            case "aggregata" -> List.of("SELECT stato, COUNT(*) AS righe, SUM(importo) AS totale FROM dc_latenza "
                    + "GROUP BY stato ORDER BY stato", "SELECT stato, COUNT(*) AS righe, SUM(importo) AS totale "
                    + "FROM dc_latenza GROUP BY stato ORDER BY stato DESC");
            default -> null;
        };
    }

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final String engine;
    private final String scenario;
    private final Path stop;
    private final Path out;
    private final Consumer<Boolean> finish;
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "fasi-esterne-attesa");
        t.setDaemon(true);
        return t;
    });

    public FasiEsterneSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor,
            List<String> args, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.engine = args.size() > 1 ? args.get(1) : "sqlite";
        this.scenario = args.size() > 2 ? args.get(2) : "select200";
        this.stop = Path.of(args.size() > 3 ? args.get(3) : "build/fasi-esterne/fine");
        this.out = Path.of(args.size() > 4 ? args.get(4) : "build/fasi-esterne/fasi.json");
        this.finish = finish;
    }

    public void run() {
        ConnectionProfile profile = app.connections().all().stream().filter(p -> p.driverId().equals(engine))
                .findFirst().orElse(null);
        if (!List.of("select200", "aggregata").contains(scenario) || profile == null) {
            line("FASI-ESTERNE fallito: scenario %s o connessione %s mancante", scenario, engine);
            end(false);
            return;
        }
        String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
        if (password != null && !password.isEmpty() && !profile.user().isEmpty()) {
            // Solo nella memoria di questa sessione: mai nell'archivio né su disco.
            try {
                app.credentials().rememberSecret(profile.id(), Secret.of(password), false);
            } catch (Exception e) {
                line("FASI-ESTERNE fallito: credenziali in memoria: %s", e.getClass().getSimpleName());
                end(false);
                return;
            }
        }
        PerfTrace.setMode(PerfTrace.Mode.ON);
        line("FASI-ESTERNE motore %s scenario %s jdk %s javafx %s", engine, scenario,
                System.getProperty("java.runtime.version"), System.getProperty("javafx.runtime.version", "?"));
        LatenzaSmoke.prepareTable(app, profile).whenComplete((v, e) -> Platform.runLater(() -> {
            if (e != null) {
                line("FASI-ESTERNE fallito: preparazione della tabella: %s", e);
                end(false);
                return;
            }
            List<String> queries;
            try {
                queries = queries(app.connectionFactory().plugin(profile), v, scenario);
            } catch (Exception x) {
                line("FASI-ESTERNE fallito: plugin della connessione: %s", x.getClass().getSimpleName());
                end(false);
                return;
            }
            // Senza «;» in fondo: con Ctrl+Fine il cursore sta nella seconda istruzione.
            openEditor.accept(profile, queries.get(0) + ";\n" + queries.get(1));
            SqlEditorTab tab = selectedEditor();
            if (tab == null) {
                line("FASI-ESTERNE fallito: editor non aperto");
                end(false);
                return;
            }
            tab.code().moveTo(0);
            tab.code().requestFocus();
            PerfTrace.reset();
            poller.schedule(() -> Platform.runLater(() -> ready(tab)), 1500, TimeUnit.MILLISECONDS);
        }));
    }

    /** Per ogni esecuzione finita, i due pulse dopo il risultato: [primo, secondo] in ns. */
    private final List<long[]> pulses = new java.util.ArrayList<>();

    /**
     * Dopo ogni esecuzione segna il primo pulse e quello dopo. JavaFX
     * comincia un pulse solo quando il disegno del precedente è finito, quindi
     * il secondo pulse è un limite superiore della fine del disegno del primo:
     * dice quanto dei millisecondi dopo «primo frame» è disegno.
     */
    private void watchPulses(SqlEditorTab tab) {
        javafx.scene.Scene scene = stage.getScene();
        tab.runningProperty().addListener((o, was, now) -> {
            if (now) {
                return;
            }
            long[] times = new long[2];
            int[] n = {0};
            Runnable[] listener = new Runnable[1];
            listener[0] = () -> {
                times[n[0]++] = System.nanoTime();
                if (n[0] == 2) {
                    scene.removePostLayoutPulseListener(listener[0]);
                    pulses.add(times);
                } else {
                    Platform.requestNextPulse();
                }
            };
            scene.addPostLayoutPulseListener(listener[0]);
            Platform.requestNextPulse();
        });
    }

    private void ready(SqlEditorTab tab) {
        watchPulses(tab);
        bounds("finestra", stage.getScene().getRoot());
        bounds("editor", tab.code());
        bounds("risultati", tab.mainResults());
        line("FASI-ESTERNE orologio %d", System.nanoTime());
        line("FASI-ESTERNE pronto");
        poller.scheduleWithFixedDelay(() -> {
            if (Files.exists(stop)) {
                poller.shutdown();
                Platform.runLater(this::export);
            }
        }, 200, 200, TimeUnit.MILLISECONDS);
    }

    private static void bounds(String name, Node node) {
        Bounds b = node.localToScreen(node.getBoundsInLocal());
        line("FASI-ESTERNE %s %d %d %d %d", name, Math.round(b.getMinX()), Math.round(b.getMinY()),
                Math.round(b.getWidth()), Math.round(b.getHeight()));
    }

    /** Scrive le esecuzioni dell'editor: per ognuna l'istante assoluto dell'input e le fasi in ns. */
    private void export() {
        List<PerfTrace.Execution> executions = PerfTrace.recent(Duration.ofHours(1)).stream()
                .filter(e -> "editor".equals(e.source())).toList();
        ObjectMapper json = new ObjectMapper();
        ObjectNode root = json.createObjectNode();
        root.put("motore", engine);
        root.put("scenario", scenario);
        root.put("orologio", "CLOCK_MONOTONIC (System.nanoTime)");
        ArrayNode list = root.putArray("esecuzioni");
        for (PerfTrace.Execution e : executions) {
            ObjectNode node = list.addObject();
            node.put("id", e.id());
            node.put("input_ns", e.originNanos());
            ObjectNode phases = node.putObject("fasi_ns");
            for (PerfTrace.Execution.Step s : e.steps()) {
                phases.put(s.phase().label(), s.phase().isDuration() ? s.value() : s.offsetNanos());
            }
        }
        ArrayNode pulseList = root.putArray("pulse_ns");
        for (long[] p : pulses) {
            pulseList.addArray().add(p[0]).add(p[1]);
        }
        boolean ok = !executions.isEmpty();
        try {
            Files.createDirectories(out.toAbsolutePath().getParent());
            Files.writeString(out, json.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            line("FASI-ESTERNE esecuzioni=%d uscita=%s", executions.size(), out);
        } catch (java.io.IOException e) {
            line("FASI-ESTERNE fallito: scrittura di %s: %s", out, e);
            ok = false;
        }
        end(ok);
    }

    private SqlEditorTab selectedEditor() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    return e;
                }
            }
        }
        return null;
    }

    private static void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }

    private void end(boolean ok) {
        PerfTrace.setMode(PerfTrace.Mode.OFF);
        poller.shutdownNow();
        finish.accept(ok);
    }
}

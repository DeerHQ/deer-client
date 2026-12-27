package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.ColumnInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;

/**
 * Il modo «origine» della prova dell'interfaccia: nella finestra
 * vera, su un motore il cui driver chiede al catalogo il nome completo del
 * tipo e la tabella d'origine delle colonne, controlla che cosa succede
 * quando quei metadati arrivano dopo la prima pagina.
 *
 * <ul>
 *   <li>Senza regole di mascheramento per tabella: le righe si vedono, poi
 *       l'intestazione prende il tipo completo e la tabella d'origine, e il
 *       risultato diventa modificabile come prima (è il rischio:
 *       l'editing dei risultati).
 *   <li>Con una regola {@code tabella.colonna}: la colonna è mascherata in
 *       ogni momento in cui la griglia ha righe, e le colonne arrivano già
 *       con la tabella d'origine.
 * </ul>
 *
 * <p>Ogni passo usa una connessione nuova (una per editor): il driver non ha
 * ancora visto la tabella. Argomenti: {@code origine [motore]}; la connessione
 * è quella della cartella di {@code scripts/latency-home.py}, la password sta
 * in {@code DEER_CLIENT_TEST_ENGINE_PASSWORD} e resta in memoria.
 */
public final class OrigineSmoke {
    static final String TABLE = "dc_origine";
    private static final String QUERY = "SELECT id, nome, email FROM " + TABLE + " ORDER BY id";
    private static final long TIMEOUT_NS = TimeUnit.SECONDS.toNanos(30);

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openEditor;
    private final String engine;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    /** L'ultimo stato visto da un'attesa: finisce nel messaggio se il tempo scade. */
    private final String[] state = {""};
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "origine-attesa");
        t.setDaemon(true);
        return t;
    });

    public OrigineSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> openEditor,
            List<String> args, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openEditor = openEditor;
        this.engine = args.size() > 1 ? args.get(1) : "sqlite";
        this.finish = finish;
    }

    public void run() {
        ConnectionProfile base = app.connections().all().stream().filter(p -> p.driverId().equals(engine))
                .findFirst().orElse(null);
        if (base == null) {
            failures.add("nessuna connessione " + engine + " nella cartella di prova");
            end();
            return;
        }
        ConnectionProfile plain;
        ConnectionProfile masked;
        try {
            plain = variant(base, "senza-regole");
            masked = variant(base, "con-regola");
            Masking.setPatterns(plain.id(), List.of("*iban*"));
            Masking.setPatterns(masked.id(), List.of(TABLE + ".email"));
        } catch (Exception e) {
            failures.add("preparazione delle connessioni: " + e);
            end();
            return;
        }
        check(!Masking.needsSourceTable(plain) && Masking.needsSourceTable(masked), "regole delle due connessioni");
        prepareTable(base).whenComplete((v, e) -> Platform.runLater(() -> {
            if (e != null) {
                failures.add("preparazione della tabella " + TABLE + ": " + e);
                end();
                return;
            }
            withoutTableRule(plain, () -> withTableRule(masked, this::end));
        }));
    }

    /** Una connessione per editor: ogni editor apre una connessione che non ha mai visto la tabella. */
    private ConnectionProfile variant(ConnectionProfile base, String label) throws Exception {
        ConnectionProfile p = new ConnectionProfile(base.id() + "-" + label, "Origine " + label, base.driverId(),
                base.host(), base.port(), base.database(), base.user(), base.customUrl(), base.properties(),
                base.environment(), base.folder(), false, true, false,
                base.options().withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR));
        app.connections().save(p);
        String password = System.getenv("DEER_CLIENT_TEST_ENGINE_PASSWORD");
        if (password != null && !password.isEmpty() && !base.user().isEmpty()) {
            // Solo nella memoria di questa sessione: mai nell'archivio né su disco.
            app.credentials().rememberSecret(p.id(), Secret.of(password), false);
            app.credentials().rememberSecret(base.id(), Secret.of(password), false);
        }
        return p;
    }

    private CompletableFuture<Void> prepareTable(ConnectionProfile profile) {
        ExecutionOptions confirmed = ExecutionOptions.DEFAULT.confirm();
        return app.sessions().connect(profile).thenCompose(s -> create(s, confirmed));
    }

    private static CompletableFuture<Void> create(DatabaseSession s, ExecutionOptions confirmed) {
        // La prima colonna si incrementa da sola: è il caso in cui il nome completo del tipo cambia.
        return s.execute("DROP TABLE IF EXISTS " + TABLE, confirmed)
                .thenCompose(r -> s.execute("CREATE TABLE " + TABLE + " (id INTEGER GENERATED BY DEFAULT AS IDENTITY "
                        + "PRIMARY KEY, nome VARCHAR(60), email VARCHAR(80))", confirmed))
                .thenCompose(r -> s.execute("INSERT INTO " + TABLE + " (nome, email) VALUES ('Ada', 'ada@example.org'), "
                        + "('Bruno', 'bruno@example.org'), ('Carla', 'carla@example.org')", confirmed))
                .thenAccept(r -> { });
    }

    // ------------------------------------------------------------- passi

    private void withoutTableRule(ConnectionProfile profile, Runnable next) {
        SqlEditorTab tab = open(profile);
        if (tab == null) {
            return;
        }
        ResultsView view = tab.mainResults();
        List<String> seen = new ArrayList<>();
        // Una prima query che non tocca la tabella apre la connessione: il catalogo dell'editor si carica
        // (senza, un nome senza schema non si risolve e il risultato resta in sola lettura), ma il driver
        // non ha ancora visto le colonne della tabella.
        tab.code().moveTo(0);
        fire(tab);
        until("senza regole: connessione aperta e catalogo caricato", () -> view.rowCount() == 1
                && tab.catalog() != null && tab.catalog().find(null, TABLE).isPresent(), () -> {
            tab.code().moveTo(tab.code().getLength() - 2);
            fire(tab);
            until("senza regole: righe nella griglia", () -> {
                observe(view, seen);
                return view.rowCount() == 3;
            }, () -> afterFirstPage(tab, view, seen, next));
        });
    }

    private void afterFirstPage(SqlEditorTab tab, ResultsView view, List<String> seen, Runnable next) {
        check("ada@example.org".equals(view.loadedRows().getFirst().get(2)), "senza regole: email in chiaro");
        until("senza regole: tabella d'origine e modifica", () -> {
            observe(view, seen);
            state[0] = describe(view) + " modificabile=" + (table(view) != null && table(view).isEditable())
                    + " perché=" + (table(view) == null || table(view).getTooltip() == null ? "-"
                            : table(view).getTooltip().getText());
            return complete(view) && table(view) != null && table(view).isEditable();
        }, () -> {
            line("ORIGINE senza-regole colonne viste nel tempo: %s", seen);
            ColumnInfo id = view.columns().getFirst();
            check(id.sourceTable().toLowerCase(Locale.ROOT).endsWith(TABLE), "tabella d'origine: " + id);
            String tip = I18n.t("grid.header.source", id.sourceTable());
            boolean inHeader = view.lookupAll(".label").stream().anyMatch(n -> n instanceof Label l
                    // Il Tooltip nasce quando il mouse entra; lo stesso testo è qui da subito.
                    && l.getAccessibleHelp() != null && l.getAccessibleHelp().contains(tip));
            check(inHeader, "tabella d'origine nel suggerimento dell'intestazione");
            check(table(view).isEditable(), "il risultato è modificabile");
            close(tab);
            next.run();
        });
    }

    private void withTableRule(ConnectionProfile profile, Runnable next) {
        SqlEditorTab tab = open(profile);
        if (tab == null) {
            return;
        }
        ResultsView view = tab.mainResults();
        int[] observed = {0};
        tab.code().moveTo(tab.code().getLength() - 2);
        fire(tab);
        until("con la regola: righe nella griglia", () -> {
            if (view.rowCount() > 0) {
                // Ogni volta che la griglia ha righe, la colonna è già mascherata e la tabella è nota.
                observed[0]++;
                check(Masking.MASK.equals(view.loadedRows().getFirst().get(2)), "email mascherata dal primo momento");
                check(complete(view), "con la regola le colonne arrivano con la tabella: " + view.columns());
            }
            return view.rowCount() == 3 && observed[0] >= 3;
        }, () -> {
            check("Ada".equals(view.loadedRows().getFirst().get(1)), "le altre colonne restano in chiaro");
            check(view.loadedRows().stream().allMatch(r -> Masking.MASK.equals(r.get(2))), "tutte le email mascherate");
            line("ORIGINE con-regola osservazioni=%d colonne=%s", observed[0], describe(view));
            close(tab);
            next.run();
        });
    }

    /** Vero se la prima colonna ha già la sua tabella d'origine. */
    private static boolean complete(ResultsView view) {
        return !view.columns().isEmpty() && !view.columns().getFirst().sourceTable().isEmpty();
    }

    private static String describe(ResultsView view) {
        return view.columns().stream().map(c -> c.label() + ":" + c.typeName() + "/"
                + (c.sourceTable().isEmpty() ? "-" : c.sourceTable())).toList().toString();
    }

    private static void observe(ResultsView view, List<String> seen) {
        if (!view.columns().isEmpty()) {
            String now = describe(view);
            if (seen.isEmpty() || !seen.getLast().equals(now)) {
                seen.add(now);
            }
        }
    }

    private static TableView<?> table(ResultsView view) {
        return view.lookup(".table-view") instanceof TableView<?> t ? t : null;
    }

    // ------------------------------------------------------------- aiuti

    private SqlEditorTab open(ConnectionProfile profile) {
        openEditor.accept(profile, "SELECT 1 AS uno;\n" + QUERY + ";");
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && e.isSelected()) {
                    e.code().moveTo(0);
                    return e;
                }
            }
        }
        failures.add("editor non aperto");
        end();
        return null;
    }

    private static void fire(SqlEditorTab tab) {
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, true, false,
                false));
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.ENTER, false, true, false,
                false));
    }

    private static void close(Tab tab) {
        if (tab.getTabPane() != null) {
            tab.getTabPane().getTabs().remove(tab);
        }
        if (tab.getOnClosed() != null) {
            tab.getOnClosed().handle(new Event(tab, tab, Tab.CLOSED_EVENT));
        }
    }

    /** Guarda sul thread JavaFX ogni 2 ms finché la condizione è vera; dopo 30 s fallisce. */
    private void until(String what, BooleanSupplier condition, Runnable then) {
        long deadline = System.nanoTime() + TIMEOUT_NS;
        Runnable[] poll = new Runnable[1];
        poll[0] = () -> {
            if (!failures.isEmpty()) {
                end();
            } else if (condition.getAsBoolean()) {
                then.run();
            } else if (System.nanoTime() > deadline) {
                failures.add("tempo scaduto: " + what + (state[0].isEmpty() ? "" : " (" + state[0] + ")"));
                end();
            } else {
                poller.schedule(() -> Platform.runLater(poll[0]), 2, TimeUnit.MILLISECONDS);
            }
        };
        Platform.runLater(poll[0]);
    }

    private void check(boolean ok, String what) {
        if (!ok && !failures.contains(what)) {
            failures.add(what);
        }
    }

    private static void line(String format, Object... args) {
        System.out.println(String.format(Locale.ROOT, format, args));
    }

    private boolean ended;

    private void end() {
        if (ended) {
            return;
        }
        ended = true;
        poller.shutdownNow();
        failures.forEach(f -> System.out.println("ORIGINE fallito: " + f));
        line("ORIGINE esito=%s", failures.isEmpty() ? "OK" : "FALLITO");
        finish.accept(failures.isEmpty());
    }
}

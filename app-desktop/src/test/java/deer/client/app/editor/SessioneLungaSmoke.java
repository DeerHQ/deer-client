package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.MacProcess;
import deer.client.app.WindowsProcess;
import deer.client.app.automation.FileFermi;
import deer.client.core.ConnectionProfile;
import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * La sessione lunga: memoria, thread e CPU dopo tante schede e tante
 * esecuzioni, sulla cartella di {@code scripts/smoke-home.py}. Si lancia con
 * {@code -PsmokeArgs="sessione-lunga [schede] [esecuzioni] [riposo_s]"}
 * (100, 1000 e 60 di norma).
 *
 * <ol>
 * <li>Apre e chiude {@code schede} editor, ognuno con una query eseguita,
 * come il pulsante ×. Dopo il GC conta quante schede chiuse e quanti
 * pannelli dei risultati restano vivi: devono essere zero. Conta anche le
 * istanze nell'heap delle classi che una scheda si porta dietro
 * ({@link #WATCHED}): devono tornare a quelle di prima.</li>
 * <li>Apre e chiude tre editor mentre la cronologia delle query è ferma,
 * come con un disco lento: nessuno deve restare vivo ad aspettarla.</li>
 * <li>Come al primo punto, con {@code schede} editor che aprono ognuno una connessione
 * sua, con il keep-alive acceso: sessioni e thread devono tornare a quelli
 * di prima. Qui, dopo tre secondi, aspetta ancora che le schede si liberino,
 * al massimo dieci secondi ({@link #awaitReleased}).</li>
 * <li>Esegue la stessa query {@code esecuzioni} volte nello stesso editor e
 * misura la crescita dell'heap dopo il GC.</li>
 * <li>Apre cinque connessioni, ognuna con il suo editor, e resta ferma per
 * {@code riposo_s} secondi con il fuoco fuori dall'editor, poi altrettanti
 * con il fuoco nell'editor: misura la CPU del processo in percentuale di un
 * core, quanti impulsi fa JavaFX al secondo, quante volte cambia il
 * cursore dell'editor (deve lampeggiare, poi restare acceso) e, su Linux, quante volte i
 * thread si svegliano.</li>
 * <li>Resta ferma ancora con il fuoco in un campo di testo di JavaFX, poi,
 * per metà del tempo, con alcune finestre aperte una alla volta
 * ({@link #REST_WINDOWS}): misura CPU e impulsi.</li>
 * <li>Apre e chiude fino a venti finestre in più («Nuova finestra»): dopo il
 * GC nessuna deve restare in memoria.</li>
 * <li>Apre e chiude {@code schede} volte ogni finestra di dialogo e ogni
 * finestra a parte che riceve con {@link #dialogs}: dopo il GC nessuna
 * finestra chiusa e nessun suo contenuto deve restare in memoria, e l'heap
 * non deve crescere oltre il budget. Prima, apre e chiude le finestre che
 * leggono la crescita delle tabelle e la cronologia con il loro file fermo,
 * come con un disco lento: nessuna deve restare viva ad aspettarlo, e quella
 * rimasta aperta si deve riempire quando torna.</li>
 * <li>Apre e chiude {@code schede} volte ogni altro tipo di scheda che
 * riceve con {@link #others}: editor di oggetti (tutte le pagine, compresa
 * Dati), diagramma ER, notebook eseguito, spazi di lavoro non SQL,
 * progettista di tabelle e così via. Dopo il GC nessuna scheda chiusa e
 * nessun suo contenuto deve restare in memoria, e le istanze delle classi
 * dell'app che la scheda si porta dietro devono tornare a quelle di prima.</li>
 * </ol>
 *
 * <p>Scrive righe {@code MEMORIA <metrica> <valore>}. Fallisce se resta viva
 * una scheda chiusa di qualunque tipo, il suo contenuto, un pannello dei
 * risultati di una scheda chiusa o una
 * finestra chiusa, se il cursore dell'editor con il fuoco non lampeggia,
 * o se le istanze di una classe di {@link #WATCHED}, quelle delle classi di
 * un altro tipo di scheda o i
 * thread crescono con le schede, se l'heap cresce di {@link #HEAP_BUDGET_MB} MB o più dopo le schede o le
 * finestre di un tipo, o se con il fuoco in un campo di testo il cursore lampeggia ancora dopo dieci
 * secondi. La CPU e la crescita dell'heap degli editor SQL si scrivono e basta: dipendono troppo
 * dal computer.
 *
 * <p>Per cercare una perdita nelle altre schede: {@code -Dsessione.altre=<tipo>,<tipo>}
 * prova solo quei tipi, e {@code -Dsessione.dumpAltre=<cartella>} scrive
 * l'heap dopo ogni tipo che lo fa crescere di 20 MB o più ({@code -Dsessione.dumpAltreMb} cambia la
 * soglia). Lo stesso per le finestre: {@code -Dsessione.finestre=<nome>,<nome>}, o {@code nessuna} per
 * saltarle. {@code -Dsessione.dumpRiposo=<file>} e {@code -Dsessione.dumpFine=<file>} scrivono l'heap a
 * riposo e alla fine. {@code -Dsessione.jfr=true} conta i risvegli dei thread a riposo anche con JFR
 * ({@link RiposoJfr}), su ogni sistema.
 *
 * <p>Con {@code -XX:NativeMemoryTracking=summary} (il task {@code uiSmoke}
 * lo accende per questa prova) scrive anche la memoria nativa della JVM,
 * per categoria, come {@code jcmd <pid> VM.native_memory summary}. Su Linux
 * scrive RSS e risvegli dei thread da {@code /proc}; su Windows il working
 * set, la memoria privata e i cambi di contesto ({@link WindowsProcess}); su macOS
 * il residente, il footprint e i risvegli del processo ({@link MacProcess}).
 */
public final class SessioneLungaSmoke {
    private static final String SQL = "SELECT o.id, c.nome, o.importo FROM ordini o JOIN clienti c "
            + "ON c.id = o.cliente_id ORDER BY o.id";

    /**
     * Le classi che una scheda si porta dietro: dopo la chiusura delle schede
     * le loro istanze nell'heap devono essere quante prima.
     */
    static final List<String> WATCHED = List.of("deer.client.app.editor.SqlEditorTab",
            "deer.client.app.editor.EditorWriting", "deer.client.app.editor.CatalogCache",
            "deer.client.app.editor.ResultsView", "deer.client.app.editor.ResultTableBinding",
            "deer.client.engine.DatabaseSession");
    /** Thread che possono nascere o finire tra due conteggi senza che sia una perdita (GC, compilatore, pool comuni). */
    private static final int THREAD_SLACK = 4;
    /** Quante schede apre e chiude con la cronologia ferma. */
    private static final int SLOW_HISTORY_TABS = 3;
    /** Quante finestre in più apre e chiude, al massimo. */
    private static final int MAX_WINDOWS = 20;
    /** Per quanti secondi una scheda che non è un editor SQL resta mostrata prima della chiusura. */
    private static final double OTHER_DWELL = 0.1;
    /** Per quanti secondi una finestra di dialogo o a parte resta mostrata prima della chiusura. */
    private static final double WINDOW_DWELL = 0.1;
    /** Quanto aspetta dopo l'ultima finestra chiusa prima di contare: una finestra non ha animazioni di chiusura. */
    private static final double WINDOW_SETTLE = 0.3;
    /**
     * Quanto aspetta prima di contare le finestre chiuse con un file fermo: di
     * più, perché un'area di testo chiusa resta per la pausa di ReactFX (mezzo
     * secondo). Il file resta fermo finché non ha contato: aspettare non libera
     * chi lo aspetta.
     */
    private static final double STALL_SETTLE = 1.0;
    /**
     * Quanto può crescere l'heap dopo cento schede o cento finestre di un
     * tipo, in MB.
     */
    private static final double HEAP_BUDGET_MB = 5.0;
    /** Quanto aspetta, al massimo, che i riferimenti liberati da un GC arrivino in coda, in ms. */
    private static final long REFERENCES_TIMEOUT_MS = 10_000;
    /** Quanto aspetta, al massimo, che le schede chiuse con una connessione propria si liberino, in ms. */
    private static final long RELEASE_TIMEOUT_MS = 10_000;

    /**
     * Le finestre con cui la prova resta ferma, una alla volta: quelle che
     * a riposo aggiornano qualcosa o hanno un campo di testo con il fuoco.
     */
    private static final List<String> REST_WINDOWS = List.of("tasks", "properties", "transaction", "dashboard",
            "preferences");
    /** Da quanti MB di crescita {@code -Dsessione.dumpAltre} scrive l'heap: {@code -Dsessione.dumpAltreMb}, 20 di norma. */
    private static final long DUMP_MB = Long.getLong("sessione.dumpAltreMb", 20);

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> open;
    private final Predicate<Tab> close;
    private final ConnectionProfile base;
    private final int tabs;
    private final int executions;
    private final int restSeconds;
    private final Consumer<Boolean> done;
    private final List<String> failures = new ArrayList<>();
    private ConnectionProfile profile;
    private java.util.function.Supplier<Object> openWindow;
    private Predicate<Object> closeWindow;
    private java.util.function.Supplier<List<Tab>> openTabs;
    private java.util.function.Function<ConnectionProfile, List<Kind>> kinds;
    private List<WindowKind> windowKinds;

    /**
     * Un tipo di scheda che non è un editor SQL.
     *
     * @param name il nome nelle righe {@code MEMORIA altre.<nome>.…}
     * @param open apre una scheda nuova di questo tipo, come fa l'app
     * @param ready vero quando la scheda aperta ha finito di caricare e si può chiudere
     * @param watched le classi che la scheda si porta dietro, oltre alla sua e a quella del suo contenuto:
     *        le loro istanze nell'heap non devono crescere
     * @param ownContent falso se il contenuto è della finestra e torna in ogni scheda nuova: allora si conta
     *        solo la scheda
     */
    public record Kind(String name, Runnable open, Predicate<Tab> ready, List<String> watched, boolean ownContent) {
        /** Un tipo di scheda con un contenuto suo, che deve sparire con lei. */
        public Kind(String name, Runnable open, Predicate<Tab> ready, List<String> watched) {
            this(name, open, ready, watched, true);
        }
    }

    /**
     * Una finestra di dialogo o una finestra a parte.
     *
     * @param name il nome nelle righe {@code MEMORIA finestra.<nome>.…}
     * @param open la apre, come fa l'app; può restare in attesa finché la finestra è aperta
     * @param kept vero se l'app tiene la finestra e la mostra di nuovo: allora si contano solo heap e thread
     */
    public record WindowKind(String name, Runnable open, boolean kept) {
        /** Una finestra nuova a ogni apertura, che deve sparire alla chiusura. */
        public WindowKind(String name, Runnable open) {
            this(name, open, false);
        }
    }

    public SessioneLungaSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, String> open,
            Predicate<Tab> close, ConnectionProfile base, List<String> args, Consumer<Boolean> done) {
        this.stage = stage;
        this.app = app;
        this.open = open;
        this.close = close;
        this.base = base;
        this.tabs = arg(args, 1, 100);
        this.executions = arg(args, 2, 1000);
        this.restSeconds = arg(args, 3, 60);
        this.done = done;
    }

    /**
     * Come si apre e si chiude una finestra in più: con questo la prova conta
     * anche le finestre chiuse rimaste in memoria.
     *
     * @param open apre una finestra con un editor e la restituisce
     * @param close chiude la finestra; falso se non si è chiusa
     * @return questa prova
     */
    public SessioneLungaSmoke windows(java.util.function.Supplier<Object> open, Predicate<Object> close) {
        this.openWindow = open;
        this.closeWindow = close;
        return this;
    }

    /**
     * Gli altri tipi di scheda da aprire e chiudere: con questo la prova
     * controlla anche le schede che non sono editor SQL.
     *
     * @param tabs le schede aperte adesso nella finestra
     * @param kinds i tipi di scheda, sulla connessione della prova
     * @return questa prova
     */
    public SessioneLungaSmoke others(java.util.function.Supplier<List<Tab>> tabs,
            java.util.function.Function<ConnectionProfile, List<Kind>> kinds) {
        this.openTabs = tabs;
        this.kinds = kinds;
        return this;
    }

    /**
     * Le finestre di dialogo e le finestre a parte da aprire e chiudere: con
     * questo la prova controlla anche loro.
     *
     * @param kinds le finestre, ognuna con il modo di aprirla
     * @return questa prova
     */
    public SessioneLungaSmoke dialogs(List<WindowKind> kinds) {
        this.windowKinds = kinds;
        return this;
    }

    private static int arg(List<String> args, int i, int fallback) {
        try {
            return args.size() > i ? Integer.parseInt(args.get(i)) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public void run() {
        try {
            profile = copy(base, "lunga", "Sessione lunga");
        } catch (Exception e) {
            fail("profilo non salvato: " + e.getMessage());
            return;
        }
        System.out.printf(Locale.ROOT, "MEMORIA-INFO schede %d%nMEMORIA-INFO esecuzioni %d%nMEMORIA-INFO riposo_s %d%n"
                + "MEMORIA-INFO jdk %s%nMEMORIA-INFO gc %s%n", tabs, executions, restSeconds,
                System.getProperty("java.runtime.version"), gcNames());
        // Riscaldamento: classi caricate, cache piene, prima connessione aperta.
        openClose(3, new ArrayList<>(), new ArrayList<>(), () -> {
            long heap = heapAfterGc();
            int threads = threads();
            memory("prima.heap_mb", heap / 1048576.0);
            memory("prima.thread", threads);
            nativeMemory("prima");
            java.util.Map<String, Long> instances = histogram();
            List<WeakReference<SqlEditorTab>> closed = new ArrayList<>();
            List<WeakReference<Object>> results = new ArrayList<>();
            long start = System.nanoTime();
            openClose(tabs, closed, results, () -> pause(1.0, () -> {
                // Un secondo di attesa: le animazioni di chiusura in corso tengono le ultime schede.
                memory("schede.secondi", (System.nanoTime() - start) / 1e9 - 1.0);
                long after = heapAfterGc();
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                int aliveResults = (int) results.stream().filter(r -> r.get() != null).count();
                memory("schede.heap_mb", after / 1048576.0);
                memory("schede.crescita_heap_mb", (after - heap) / 1048576.0);
                memory("schede.thread", threads());
                memory("schede.vive", alive);
                memory("schede.risultati_vivi", aliveResults);
                if (alive > 0) {
                    failures.add(alive + " schede chiuse ancora vive su " + tabs);
                    dump();
                }
                if (aliveResults > 0) {
                    failures.add(aliveResults + " pannelli dei risultati di schede chiuse ancora vivi");
                }
                compare("schede", instances, histogram());
                nativeMemory("schede");
                slowHistory();
            }));
        });
    }

    /**
     * Schede chiuse mentre la cronologia è ferma, come con un disco lento:
     * un altro thread ne tiene il lucchetto, quindi le letture e le scritture
     * chieste dalle schede restano in attesa. Nessuna deve tenere in memoria
     * la sua scheda.
     */
    private void slowHistory() {
        deer.client.history.QueryHistory history = app.history().orElse(null);
        if (history == null) {
            fail("la cronologia non c'è: la prova con la cronologia ferma non si può fare");
            return;
        }
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread.ofPlatform().daemon().name("sessione-lunga-cronologia").start(() -> {
            synchronized (history) {
                held.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        until("la cronologia ferma", () -> held.getCount() == 0, () -> {
            List<WeakReference<SqlEditorTab>> closed = new ArrayList<>();
            openClose(SLOW_HISTORY_TABS, closed, new ArrayList<>(), () -> pause(1.0, () -> {
                heapAfterGc();
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                memory("cronologia_ferma.vive", alive);
                if (alive > 0) {
                    failures.add(alive + " schede chiuse ancora vive su " + SLOW_HISTORY_TABS
                            + " con la cronologia ferma");
                    dump();
                }
                release.countDown();
                ownConnections();
            }));
        });
    }

    private ConnectionProfile copy(ConnectionProfile p, String suffix, String name) throws Exception {
        // Auto-commit acceso e sola lettura: chiudere la scheda non chiede nulla.
        ConnectionProfile c = new ConnectionProfile(p.id() + "-" + suffix, name, p.driverId(), p.host(), p.port(),
                p.database(), p.user(), p.customUrl(), p.properties(), p.environment(), p.folder(), true, true,
                false, p.options());
        app.connections().save(c);
        return c;
    }

    /** Apre e chiude {@code n} editor, uno alla volta, ognuno con la query eseguita e mostrata. */
    private void openClose(int n, List<WeakReference<SqlEditorTab>> closed, List<WeakReference<Object>> results,
            Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        List<SqlEditorTab> before = editors();
        open.accept(profile, SQL);
        until("l'editor nuovo", () -> added(before) != null && rows(added(before)) > 0, () -> {
            SqlEditorTab tab = added(before);
            closed.add(new WeakReference<>(tab));
            results.add(new WeakReference<>(tab.mainResults()));
            if (!close.test(tab)) {
                fail("la scheda non si è chiusa");
                return;
            }
            pause(0.02, () -> openClose(n - 1, closed, results, then));
        });
    }

    /**
     * Le schede con una connessione propria e il keep-alive acceso: ogni
     * scheda apre una sessione con il suo thread e il suo timer, e alla
     * chiusura li deve restituire.
     */
    private void ownConnections() {
        ConnectionProfile shared = profile;
        try {
            ConnectionProfile own = copy(base, "propria", "Sessione propria");
            profile = new ConnectionProfile(own.id(), own.name(), own.driverId(), own.host(), own.port(),
                    own.database(), own.user(), own.customUrl(), own.properties(), own.environment(), own.folder(),
                    true, true, false, own.options().withKeepAlive(1, false).withEditorConnection(
                            deer.client.core.ConnectionOptions.EditorConnection.PER_EDITOR));
            app.connections().save(profile);
        } catch (Exception e) {
            fail("profilo con connessione propria non salvato: " + e.getMessage());
            return;
        }
        // Riscaldamento anche qui: la prima connessione propria carica classi e avvia thread comuni.
        openClose(3, new ArrayList<>(), new ArrayList<>(), () -> pause(1.0, () -> {
            heapAfterGc();
            int threads = threads();
            java.util.Map<String, Long> instances = histogram();
            List<WeakReference<SqlEditorTab>> closed = new ArrayList<>();
            openClose(tabs, closed, new ArrayList<>(), () -> pause(3.0, () -> whenReleased(closed, () -> {
                // Tre secondi: le sessioni si chiudono in background, e il keep-alive scatta ogni secondo.
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                int after = threads();
                memory("proprie.vive", alive);
                memory("proprie.sessioni_aperte", app.sessions().all().stream()
                        .filter(x -> x.profile().id().equals(profile.id())).count());
                memory("proprie.crescita_thread", after - threads);
                if (alive > 0) {
                    failures.add(alive + " schede con connessione propria ancora vive su " + tabs);
                    dump();
                }
                if (after - threads > THREAD_SLACK) {
                    failures.add((after - threads) + " thread in più dopo " + tabs + " schede con connessione propria");
                    threadNames();
                }
                compare("proprie", instances, histogram());
                profile = shared;
                executions();
            })));
        }));
    }

    /**
     * {@link #awaitReleased} con il GC della prova: un controllo adesso, poi uno
     * ogni mezzo secondo, al massimo per {@link #RELEASE_TIMEOUT_MS}. Il primo
     * fa anche il GC che serve alle misure di dopo.
     */
    private void whenReleased(List<? extends Reference<?>> closed, Runnable then) {
        long start = System.nanoTime();
        int[] checks = new int[1];
        awaitReleased(closed, () -> {
            heapAfterGc();
            checks[0]++;
        }, () -> System.nanoTime() - start >= RELEASE_TIMEOUT_MS * 1_000_000, next -> pause(0.5, next), () -> {
            if (checks[0] > 1) {
                // Al primo controllo c'erano schede ancora vive: quanto si è aspettato.
                System.out.printf(Locale.ROOT, "MEMORIA-INFO proprie.attesa_s %.2f%n",
                        (System.nanoTime() - start) / 1e9);
            }
            then.run();
        });
    }

    /**
     * Chiama {@code then} quando nessuno degli oggetti di {@code closed} è più
     * vivo, o quando il tempo è scaduto. Una scheda chiusa resta un momento in
     * memoria: la tengono le animazioni non ancora finite (la chiusura della
     * linguetta, le pause dopo la scrittura) e il lavoro in coda sul thread
     * JavaFX. Se quel thread si ferma qualche secondo, tutto scade nello stesso
     * giro della pausa della prova, che guarda prima che si sia smaltito.
     * Una scheda persa davvero resta viva fino allo scadere del tempo.
     *
     * @param closed i riferimenti deboli agli oggetti che devono sparire
     * @param gc libera ciò che non è più raggiungibile; si chiama prima di ogni controllo
     * @param expired vero quando non si aspetta più
     * @param later esegue più tardi il controllo successivo
     * @param then il seguito, chiamato una volta sola
     */
    static void awaitReleased(List<? extends Reference<?>> closed, Runnable gc, BooleanSupplier expired,
            Consumer<Runnable> later, Runnable then) {
        gc.run();
        if (closed.stream().allMatch(r -> r.refersTo(null)) || expired.getAsBoolean()) {
            then.run();
            return;
        }
        later.accept(() -> awaitReleased(closed, gc, expired, later, then));
    }

    /** Apre e chiude le finestre in più, una alla volta: nessuna deve restare in memoria. */
    private void windows() {
        if (openWindow == null) {
            dialogs();
            return;
        }
        int n = Math.min(tabs, MAX_WINDOWS);
        // Riscaldamento: la prima finestra in più carica ciò che la principale non usa.
        openCloseWindows(2, new ArrayList<>(), () -> pause(1.0, () -> {
            long heap = heapAfterGc();
            int threads = threads();
            List<WeakReference<Object>> closed = new ArrayList<>();
            openCloseWindows(n, closed, () -> pause(1.0, () -> {
                memory("finestre.crescita_heap_mb", (heapAfterGc() - heap) / 1048576.0);
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                memory("finestre.aperte_e_chiuse", n);
                memory("finestre.vive", alive);
                memory("finestre.crescita_thread", threads() - threads);
                if (alive > 0) {
                    failures.add(alive + " finestre chiuse ancora vive su " + n);
                    dump();
                }
                dialogs();
            }));
        }));
    }

    // ------------------------------------------------------------ finestre di dialogo e finestre a parte

    /** Apre e chiude le finestre di dialogo e le finestre a parte, un tipo alla volta. */
    private void dialogs() {
        if (windowKinds == null) {
            others();
            return;
        }
        List<WindowKind> all = windowKinds;
        // Con -Dsessione.finestre=<nome>,<nome> solo quelle; «nessuna» le salta.
        String only = System.getProperty("sessione.finestre", "");
        if (!only.isBlank()) {
            List<String> names = List.of(only.split(","));
            all = all.stream().filter(k -> names.contains(k.name())).toList();
        }
        memory("finestra.tipi", all.size());
        List<WindowKind> kinds = all;
        CompletableFuture<Object> seeded = FileFermi.seed(app, base.id());
        until("i file da fermare", seeded::isDone, () -> {
            if (seeded.isCompletedExceptionally()) {
                fail("i file da fermare non si scrivono: " + seeded.exceptionNow());
                return;
            }
            stalled(stalls(kinds), 0, () -> edited(edits(kinds), 0, () -> {
                // Di nuovo quello che le modifiche hanno tolto o cambiato.
                CompletableFuture<Object> again = FileFermi.seed(app, base.id());
                until("i file da fermare di nuovo", again::isDone,
                        () -> answeredLate(lates(kinds), 0, () -> nextWindowKind(kinds, 0, new int[1])));
            }));
        });
    }

    // ------------------------------------------------------------ le finestre con un file condiviso fermo

    /**
     * Un file condiviso da fermare: il lucchetto di chi lo legge, le finestre
     * che lo aspettano e quella che, rimasta aperta, deve riempirsi quando
     * torna.
     */
    private record Stall(String metric, Object lock, List<WindowKind> kinds, WindowKind kept,
            Predicate<javafx.scene.Parent> filled) {}

    /**
     * La crescita delle tabelle, il pianificatore e la qualità dei dati
     * e la cronologia; solo per le finestre che la corsa prova.
     */
    private List<Stall> stalls(List<WindowKind> all) {
        List<Stall> out = new ArrayList<>();
        all.stream().filter(k -> k.name().equals("growth")).findFirst().ifPresent(growth -> {
            WindowKind tile = new WindowKind("growth_tile",
                    () -> deer.client.app.insight.TesseraCrescita.open(app, base.id()));
            out.add(new Stall("crescita_ferma", deer.client.app.automation.Automation.of(app),
                    List.of(growth, tile), growth,
                    root -> root instanceof javafx.scene.layout.BorderPane p
                            && p.getBottom() instanceof javafx.scene.control.Label status
                            && !status.getText().isEmpty()));
            out.add(new Stall("crescita_ferma_tessera", deer.client.app.automation.Automation.of(app),
                    List.of(), tile, deer.client.app.insight.TesseraCrescita::loaded));
        });
        all.stream().filter(k -> k.name().equals("scheduler")).findFirst().ifPresent(scheduler -> out.add(
                new Stall("pianificatore_fermo", FileFermi.scheduleLock(app), List.of(scheduler), scheduler,
                        root -> !FileFermi.jobs(root).getItems().isEmpty())));
        all.stream().filter(k -> k.name().equals("quality")).findFirst().ifPresent(quality -> out.add(
                new Stall("qualita_ferma", FileFermi.qualityLock(app), List.of(quality), quality,
                        root -> !FileFermi.sets(root).getItems().isEmpty())));
        all.stream().filter(k -> k.name().equals("history")).findFirst().ifPresent(historyWindow -> {
            List<WindowKind> waiting = new ArrayList<>(List.of(historyWindow));
            all.stream().filter(k -> k.name().equals("search_everywhere")).forEach(waiting::add);
            List<SqlEditorTab> editors = editors();
            if (!editors.isEmpty()) {
                SqlEditorTab editor = editors.getFirst();
                waiting.add(new WindowKind("script_diff", () -> ScriptDiffWindow.show(app, editor)));
            }
            app.history().ifPresent(history -> out.add(new Stall("cronologia_ferma_finestre", history, waiting,
                    historyWindow, root -> root instanceof javafx.scene.layout.BorderPane p
                            && p.getCenter() instanceof TableView<?> table && !table.getItems().isEmpty())));
        });
        return out;
    }

    /**
     * Finestre chiuse mentre il file che leggono è fermo, come con un disco
     * lento: un altro thread ne tiene il lucchetto, quindi le letture restano
     * in attesa. Nessuna deve tenere in memoria la sua finestra, e quella
     * rimasta aperta si deve riempire quando il file torna.
     */
    private void stalled(List<Stall> stalls, int index, Runnable then) {
        if (index == stalls.size()) {
            then.run();
            return;
        }
        Stall stall = stalls.get(index);
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread.ofPlatform().daemon().name("sessione-lunga-file-fermo").start(() -> {
            synchronized (stall.lock()) {
                held.countDown();
                try {
                    // Con un limite: se il thread JavaFX aspettasse il lucchetto, la prova non resterebbe appesa.
                    release.await(60, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        until("il file fermo (" + stall.metric() + ")", () -> held.getCount() == 0, () -> {
            List<WeakReference<Object>> closed = new ArrayList<>();
            openCloseEach(stall.kinds(), 0, closed, () -> pause(STALL_SETTLE, () -> {
                heapAfterGc();
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                if (!stall.kinds().isEmpty()) {
                    memory(stall.metric() + ".vive", alive);
                }
                if (alive > 0) {
                    failures.add(alive + " tra finestre chiuse e loro contenuti ancora vivi con il file fermo ("
                            + stall.metric() + ")");
                    closed.stream().map(WeakReference::get).filter(o -> o != null).map(o -> o.getClass().getName())
                            .distinct().forEach(c -> System.out.println("MEMORIA-INFO " + stall.metric()
                                    + ".viva " + c));
                    dump();
                }
                keptOpen(stall, release, () -> stalled(stalls, index + 1, then));
            }));
        });
    }

    private void openCloseEach(List<WindowKind> kinds, int index, List<WeakReference<Object>> closed,
            Runnable then) {
        if (index == kinds.size()) {
            then.run();
            return;
        }
        openCloseDialog(kinds.get(index), 3, closed, new java.util.TreeSet<>(),
                () -> openCloseEach(kinds, index + 1, closed, then));
    }

    /** Apre la finestra con il file fermo, lo libera e aspetta che si riempia. */
    private void keptOpen(Stall stall, java.util.concurrent.CountDownLatch release, Runnable then) {
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        javafx.application.Platform.runLater(stall.kept().open());
        String name = "la finestra «" + stall.kept().name() + "» aperta con il file fermo";
        until(name, () -> !opened(before).isEmpty(), () -> pause(WINDOW_DWELL, () -> {
            Stage window = opened(before).getFirst();
            if (stall.filled().test(window.getScene().getRoot())) {
                fail(name + " è già piena: il file non era fermo");
                return;
            }
            // Un GC mentre aspetta: chi legge non deve perdere una finestra ancora aperta.
            heapAfterGc();
            release.countDown();
            until(name + " che si riempie", () -> stall.filled().test(window.getScene().getRoot()), () -> {
                closeLikeUser(window);
                then.run();
            });
        }));
    }

    // ------------------------------------------------------------ le modifiche con un file fermo

    /**
     * Una finestra in cui chiedere modifiche con il suo file fermo: i clic da
     * fare, e la verifica da mettere in coda dopo di loro (vuota se va bene).
     */
    private record Edit(String metric, Object lock, WindowKind window, Predicate<javafx.scene.Parent> filled,
            List<Consumer<javafx.scene.Parent>> clicks, Supplier<CompletableFuture<String>> check) {}

    private List<Edit> edits(List<WindowKind> all) {
        List<Edit> out = new ArrayList<>();
        all.stream().filter(k -> k.name().equals("scheduler")).findFirst().ifPresent(scheduler -> out.add(
                new Edit("pianificatore_modifica", FileFermi.scheduleLock(app), scheduler,
                        root -> !FileFermi.jobs(root).getItems().isEmpty(), List.of(root -> {
                            FileFermi.jobs(root).getSelectionModel().select(0);
                            click(FileFermi.tab(root), I18n.t("an.delete"));
                        }), () -> FileFermi.jobDeleted(app))));
        all.stream().filter(k -> k.name().equals("quality")).findFirst().ifPresent(quality -> {
            Consumer<javafx.scene.Parent> first = root -> {
                FileFermi.rules(root).getSelectionModel().select(0);
                click(FileFermi.rulesPane(root), I18n.t("quality.toggle"));
            };
            Consumer<javafx.scene.Parent> second = root -> {
                FileFermi.rules(root).getSelectionModel().select(1);
                click(FileFermi.rulesPane(root), I18n.t("quality.toggle"));
            };
            out.add(new Edit("qualita_modifica", FileFermi.qualityLock(app), quality,
                    root -> FileFermi.rules(root).getItems().size() == 2, List.of(first, second, second),
                    () -> FileFermi.rulesToggled(app)));
        });
        // Non dalla voce di menu: serve la connessione della fotografia, non quella della scheda di adesso.
        all.stream().filter(k -> k.name().equals("growth")).findFirst().ifPresent(growth -> out.add(
                new Edit("crescita_dimentica", deer.client.app.automation.Automation.of(app),
                        new WindowKind("growth", () -> deer.client.app.insight.GrowthWindow.show(app, base)),
                        root -> !FileFermi.growth(root).getItems().isEmpty(),
                        List.of(root -> click(root, I18n.t("growth.forget"))),
                        () -> FileFermi.forgotten(app, base.id()))));
        return out;
    }

    private static void click(Node where, String text) {
        where.lookupAll(".button").stream().map(n -> (Button) n).filter(b -> text.equals(b.getText())).findFirst()
                .orElseThrow(() -> new IllegalStateException("pulsante non trovato: " + text)).fire();
    }

    /**
     * Apre la finestra, ferma il suo file, fa i clic (confermando le domande),
     * la chiude: il thread JavaFX deve restare libero, la finestra non deve
     * restare in memoria e, liberato il file, le modifiche devono arrivare
     * tutte, nell'ordine dei clic.
     */
    private void edited(List<Edit> edits, int index, Runnable then) {
        if (index == edits.size()) {
            then.run();
            return;
        }
        Edit edit = edits.get(index);
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        javafx.application.Platform.runLater(edit.window().open());
        String name = "la finestra «" + edit.window().name() + "» da modificare con il file fermo";
        until(name, () -> !opened(before).isEmpty()
                && edit.filled().test(opened(before).getFirst().getScene().getRoot()), () -> {
            Stage window = opened(before).getFirst();
            java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicBoolean expired = new java.util.concurrent.atomic.AtomicBoolean();
            Thread.ofPlatform().daemon().name("sessione-lunga-file-fermo").start(() -> {
                synchronized (edit.lock()) {
                    held.countDown();
                    try {
                        // Se il thread JavaFX aspettasse il lucchetto, scadrebbe questo tempo.
                        expired.set(!release.await(20, java.util.concurrent.TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            until("il file fermo (" + edit.metric() + ")", () -> held.getCount() == 0, () -> clicked(edit,
                    new WeakReference<>(window), 0, () -> closed(edit, new WeakReference<>(window), expired,
                            release, () -> edited(edits, index + 1, then))));
        });
    }

    private void clicked(Edit edit, WeakReference<Stage> window, int index, Runnable then) {
        if (index == edit.clicks().size()) {
            then.run();
            return;
        }
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        javafx.application.Platform.runLater(() -> edit.clicks().get(index).accept(window.get().getScene().getRoot()));
        pause(WINDOW_SETTLE, () -> {
            for (Stage dialog : opened(before)) {
                if (dialog.getScene().getRoot() instanceof javafx.scene.control.DialogPane pane) {
                    ((Button) pane.lookupButton(javafx.scene.control.ButtonType.OK)).fire();
                }
            }
            pause(WINDOW_SETTLE, () -> clicked(edit, window, index + 1, then));
        });
    }

    private void closed(Edit edit, WeakReference<Stage> window, java.util.concurrent.atomic.AtomicBoolean expired,
            java.util.concurrent.CountDownLatch release, Runnable then) {
        closeLikeUser(window.get());
        pause(STALL_SETTLE, () -> {
            heapAfterGc();
            int alive = window.get() == null ? 0 : 1;
            memory(edit.metric() + ".vive", alive);
            if (alive > 0) {
                failures.add("finestra chiusa ancora viva con la modifica in attesa (" + edit.metric() + ")");
                dump();
            }
            if (expired.get()) {
                fail("il thread JavaFX ha aspettato il file fermo (" + edit.metric() + ")");
                return;
            }
            release.countDown();
            CompletableFuture<String> checked = edit.check().get();
            until("le modifiche in coda (" + edit.metric() + ")", checked::isDone, () -> {
                String problem = checked.isCompletedExceptionally() ? String.valueOf(checked.exceptionNow())
                        : checked.join();
                if (!problem.isEmpty()) {
                    failures.add(edit.metric() + ": " + problem);
                }
                then.run();
            });
        });
    }

    // ------------------------------------------------------------ le risposte che arrivano a finestra chiusa

    /**
     * Un clic che prima di aprire un dialogo legge un file, qui fermo.
     * {@code whileStalled} fa fallire la lettura, per il caso dell'errore.
     */
    private record Late(String metric, Object lock, WindowKind window, Predicate<javafx.scene.Parent> filled,
            Consumer<javafx.scene.Parent> click, Supplier<Runnable> whileStalled) {}

    private List<Late> lates(List<WindowKind> all) {
        List<Late> out = new ArrayList<>();
        Supplier<Runnable> nothing = () -> () -> { };
        all.stream().filter(k -> k.name().equals("scheduler")).findFirst().ifPresent(scheduler -> {
            Predicate<javafx.scene.Parent> filled = root -> !FileFermi.jobs(root).getItems().isEmpty();
            Consumer<javafx.scene.Parent> edit = root -> {
                FileFermi.jobs(root).getSelectionModel().select(0);
                click(FileFermi.tab(root), I18n.t("an.edit"));
            };
            Consumer<javafx.scene.Parent> run = root -> {
                FileFermi.jobs(root).getSelectionModel().select(0);
                click(FileFermi.tab(root), I18n.t("sched.runNow"));
            };
            out.add(new Late("pianificatore_chiusa_modifica", FileFermi.scheduleLock(app), scheduler, filled, edit,
                    nothing));
            out.add(new Late("pianificatore_chiusa_esegui", FileFermi.compositeLock(app), scheduler, filled, run,
                    nothing));
            out.add(new Late("pianificatore_chiusa_errore", FileFermi.compositeLock(app), scheduler, filled, run,
                    () -> FileFermi.losingComposites(app)));
        });
        all.stream().filter(k -> k.name().equals("quality")).findFirst().ifPresent(quality -> {
            Predicate<javafx.scene.Parent> filled = root -> FileFermi.rules(root).getItems().size() == 2;
            Consumer<javafx.scene.Parent> edit = root -> {
                FileFermi.rules(root).getSelectionModel().select(0);
                click(FileFermi.rulesPane(root), I18n.t("an.edit"));
            };
            out.add(new Late("qualita_chiusa_modifica", FileFermi.qualityLock(app), quality, filled, edit, nothing));
            out.add(new Late("qualita_chiusa_errore", FileFermi.qualityLock(app), quality, filled, edit,
                    () -> FileFermi.losingRules(app)));
        });
        return out;
    }

    /**
     * Fa il clic con il file fermo, chiude la finestra e libera il file: non
     * deve aprirsi più niente. La prova tiene la finestra, come succede nell'app
     * finché il GC non passa: la risposta la trova ancora.
     */
    private void answeredLate(List<Late> lates, int index, Runnable then) {
        if (index == lates.size()) {
            then.run();
            return;
        }
        Late late = lates.get(index);
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        javafx.application.Platform.runLater(late.window().open());
        String name = "la finestra «" + late.window().name() + "» da chiudere prima della risposta";
        until(name, () -> !opened(before).isEmpty()
                && late.filled().test(opened(before).getFirst().getScene().getRoot()), () -> {
            Stage window = opened(before).getFirst();
            Runnable whileStalled = late.whileStalled().get();
            java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
            Thread.ofPlatform().daemon().name("sessione-lunga-file-fermo").start(() -> {
                synchronized (late.lock()) {
                    held.countDown();
                    try {
                        release.await(20, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            until("il file fermo (" + late.metric() + ")", () -> held.getCount() == 0, () -> {
                javafx.application.Platform.runLater(() -> late.click().accept(window.getScene().getRoot()));
                pause(WINDOW_SETTLE, () -> {
                    whileStalled.run();
                    closeLikeUser(window);
                    release.countDown();
                    // Dietro la lettura del clic: quando finisce, la risposta è già in coda sul thread JavaFX.
                    CompletableFuture<Object> read = deer.client.app.automation.Automation.of(app).files()
                            .submit(() -> null);
                    until("la lettura dopo la chiusura (" + late.metric() + ")", read::isDone,
                            () -> pause(WINDOW_SETTLE, () -> {
                                List<Stage> stray = opened(before);
                                memory(late.metric() + ".finestre", stray.size());
                                if (!stray.isEmpty()) {
                                    failures.add(late.metric() + ": a finestra chiusa si è aperto «"
                                            + stray.getFirst().getTitle() + "»");
                                    javafx.application.Platform.runLater(() -> stray.reversed().forEach(
                                            SessioneLungaSmoke::closeLikeUser));
                                }
                                pause(WINDOW_SETTLE, () -> answeredLate(lates, index + 1, then));
                            }));
                });
            });
        });
    }

    private void nextWindowKind(List<WindowKind> all, int index, int[] total) {
        if (index == all.size()) {
            memory("finestra.vive", total[0]);
            others();
            return;
        }
        WindowKind kind = all.get(index);
        String name = "finestra." + kind.name();
        java.util.Set<String> types = new java.util.TreeSet<>();
        // Riscaldamento: classi caricate, fogli di stile letti, immagini delle icone in memoria.
        openCloseDialog(kind, 3, new ArrayList<>(), types, () -> pause(WINDOW_SETTLE, () -> {
            int threads = threads();
            java.util.Map<String, Long> instances = histogram();
            java.util.Map<String, Long> bytes = histogramBytes();
            // Dopo i conteggi: restano in memoria fino alla fine, e non devono contare come crescita.
            long heap = heapAfterGc();
            List<WeakReference<Object>> closed = new ArrayList<>();
            long start = System.nanoTime();
            openCloseDialog(kind, tabs, closed, types, () -> pause(WINDOW_SETTLE, () -> {
                memory(name + ".secondi", (System.nanoTime() - start) / 1e9 - WINDOW_SETTLE);
                long after = heapAfterGc();
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                memory(name + ".aperte_e_chiuse", tabs);
                memory(name + ".vive", alive);
                memory(name + ".heap_mb", after / 1048576.0);
                memory(name + ".crescita_heap_mb", (after - heap) / 1048576.0);
                memory(name + ".crescita_thread", threads() - threads);
                total[0] += alive;
                if (alive > 0) {
                    failures.add(alive + " tra finestre «" + kind.name() + "» chiuse e loro contenuti ancora vivi, su "
                            + tabs + " finestre");
                    closed.stream().map(WeakReference::get).filter(o -> o != null).map(o -> o.getClass().getName())
                            .distinct().forEach(c -> System.out.println("MEMORIA-INFO " + name + ".viva " + c));
                    dump();
                }
                heapBudget("finestre «" + kind.name() + "»", after - heap);
                if (threads() - threads > THREAD_SLACK) {
                    failures.add((threads() - threads) + " thread in più dopo " + tabs + " finestre «" + kind.name()
                            + "»");
                    threadNames();
                }
                java.util.Map<String, Long> now = histogram();
                types.remove("titolo");
                for (String type : types) {
                    long grown = now.getOrDefault(type, 0L) - instances.getOrDefault(type, 0L);
                    String simple = type.substring(type.lastIndexOf('.') + 1);
                    memory(name + ".crescita_istanze." + simple, grown);
                    if (grown > 0 && !now.isEmpty() && !kind.kept()) {
                        failures.add(grown + " istanze in più di " + simple + " dopo " + tabs + " finestre «"
                                + kind.name() + "» chiuse");
                    }
                }
                growers(name, instances, now);
                heavier(name, bytes, histogramBytes());
                String dumps = System.getProperty("sessione.dumpAltre", "");
                if (!dumps.isBlank() && after - heap >= DUMP_MB * 1048576L) {
                    dumpTo(java.nio.file.Path.of(dumps, "finestra_" + kind.name() + ".hprof").toString());
                }
                nextWindowKind(all, index + 1, total);
            }));
        }));
    }

    /**
     * Apre e chiude {@code n} volte la finestra, come il pulsante × della sua
     * barra. Tiene un riferimento debole alla finestra e alla radice della
     * sua scena.
     */
    private void openCloseDialog(WindowKind kind, int n, List<WeakReference<Object>> closed,
            java.util.Set<String> types, Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        RuntimeException[] failed = new RuntimeException[1];
        // Non qui dentro: una finestra modale resta in attesa finché non si chiude.
        javafx.application.Platform.runLater(() -> {
            try {
                kind.open().run();
            } catch (RuntimeException e) {
                failed[0] = e;
            }
        });
        until("la finestra «" + kind.name() + "»", () -> failed[0] != null || !opened(before).isEmpty(),
                () -> pause(WINDOW_DWELL, () -> {
                    // Qualche fotogramma con la finestra mostrata, poi la chiusura.
                    List<Stage> opened = opened(before);
                    if (failed[0] != null || opened.isEmpty()) {
                        fail("la finestra «" + kind.name() + "» non si è aperta: " + failed[0]);
                        return;
                    }
                    for (Stage w : opened) {
                        javafx.scene.Parent root = w.getScene() == null ? null : w.getScene().getRoot();
                        if (!kind.kept()) {
                            closed.add(new WeakReference<>(w));
                            if (root != null) {
                                closed.add(new WeakReference<>(root));
                            }
                        }
                        if (types.add("titolo")) {
                            // Una volta per tipo: dice quale finestra si è aperta davvero.
                            System.out.println("MEMORIA-INFO finestra." + kind.name() + ".titolo "
                                    + (root == null ? "?" : root.getClass().getSimpleName()) + " «" + w.getTitle() + "»");
                        }
                        watch(types, root);
                        if (root instanceof javafx.scene.control.DialogPane pane) {
                            watch(types, pane.getContent());
                        }
                    }
                    // Non dentro un'animazione: una finestra che chiede conferma alla chiusura non potrebbe.
                    // L'ultima aperta per prima: un avviso sopra una finestra si chiude prima di lei.
                    javafx.application.Platform.runLater(() -> opened.reversed().forEach(
                            SessioneLungaSmoke::closeLikeUser));
                    pause(0.05, () -> {
                        if (opened.stream().anyMatch(Stage::isShowing)) {
                            fail("la finestra «" + kind.name() + "» non si è chiusa");
                            return;
                        }
                        openCloseDialog(kind, n - 1, closed, types, then);
                    });
                }));
    }

    /** Le finestre (non i menu né i suggerimenti) mostrate dopo quelle di {@code before}. */
    private static List<Stage> opened(List<javafx.stage.Window> before) {
        List<Stage> out = new ArrayList<>();
        for (javafx.stage.Window w : javafx.stage.Window.getWindows()) {
            if (w instanceof Stage s && s.isShowing() && !before.contains(w)) {
                out.add(s);
            }
        }
        return out;
    }

    /** Chiude come il pulsante × della barra; se la finestra non ha un pulsante che annulla, la nasconde. */
    private static void closeLikeUser(Stage w) {
        javafx.event.Event.fireEvent(w, new javafx.stage.WindowEvent(w, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST));
        if (w.isShowing()) {
            w.hide();
        }
    }

    /**
     * Il budget della crescita dell'heap dopo le schede o le finestre di un
     * tipo: {@link #HEAP_BUDGET_MB} ogni cento, e mai meno di quello (con
     * poche aperture la crescita è fatta di ciò che si carica una volta).
     */
    private void heapBudget(String what, long grown) {
        double budget = HEAP_BUDGET_MB * Math.max(1.0, tabs / 100.0);
        if (grown / 1048576.0 >= budget) {
            failures.add(String.format(Locale.ROOT, "l'heap cresce di %.1f MB dopo %d %s: il budget è meno di %.1f MB",
                    grown / 1048576.0, tabs, what, budget));
        }
    }

    // ------------------------------------------------------------ le schede che non sono editor SQL

    /** Apre e chiude gli altri tipi di scheda, un tipo alla volta. */
    private void others() {
        if (kinds == null) {
            finish();
            return;
        }
        List<Kind> all;
        try {
            all = kinds.apply(profile);
        } catch (RuntimeException e) {
            fail("altre schede non preparate: " + e);
            return;
        }
        // Con -Dsessione.altre=<tipo>,<tipo> solo quei tipi: per cercare una perdita senza rifare tutto.
        String only = System.getProperty("sessione.altre", "");
        if (!only.isBlank()) {
            List<String> names = List.of(only.split(","));
            all = all.stream().filter(k -> names.contains(k.name())).toList();
        }
        memory("altre.tipi", all.size());
        nextKind(all, 0, new int[1]);
    }

    private void nextKind(List<Kind> all, int index, int[] total) {
        if (index == all.size()) {
            memory("altre.vive", total[0]);
            finish();
            return;
        }
        Kind kind = all.get(index);
        String name = "altre." + kind.name();
        java.util.Set<String> types = new java.util.TreeSet<>(kind.watched());
        // Riscaldamento: classi caricate e cache piene; dice anche quali classi dell'app guardare.
        openCloseOther(kind, 3, new ArrayList<>(), types, () -> pause(1.0, () -> {
            int threads = threads();
            java.util.Map<String, Long> instances = histogram();
            java.util.Map<String, Long> bytes = histogramBytes();
            // Dopo i conteggi: restano in memoria fino alla fine, e non devono contare come crescita.
            long heap = heapAfterGc();
            List<WeakReference<Object>> closed = new ArrayList<>();
            long start = System.nanoTime();
            openCloseOther(kind, tabs, closed, types, () -> pause(1.0, () -> {
                // Un secondo di attesa, come per gli editor: le animazioni di chiusura tengono le ultime schede.
                memory(name + ".secondi", (System.nanoTime() - start) / 1e9 - 1.0);
                long after = heapAfterGc();
                int alive = (int) closed.stream().filter(r -> r.get() != null).count();
                memory(name + ".aperte_e_chiuse", tabs);
                memory(name + ".vive", alive);
                memory(name + ".heap_mb", after / 1048576.0);
                memory(name + ".crescita_heap_mb", (after - heap) / 1048576.0);
                memory(name + ".crescita_thread", threads() - threads);
                total[0] += alive;
                if (alive > 0) {
                    failures.add(alive + " tra schede «" + kind.name() + "» chiuse e loro contenuti ancora vivi, su "
                            + tabs + " schede");
                    closed.stream().map(WeakReference::get).filter(o -> o != null).map(o -> o.getClass().getName())
                            .distinct().forEach(c -> System.out.println("MEMORIA-INFO " + name + ".viva " + c));
                    dump();
                }
                heapBudget("schede «" + kind.name() + "»", after - heap);
                if (threads() - threads > THREAD_SLACK) {
                    failures.add((threads() - threads) + " thread in più dopo " + tabs + " schede «" + kind.name()
                            + "»");
                    threadNames();
                }
                java.util.Map<String, Long> now = histogram();
                for (String type : types) {
                    long grown = now.getOrDefault(type, 0L) - instances.getOrDefault(type, 0L);
                    String simple = type.substring(type.lastIndexOf('.') + 1);
                    memory(name + ".crescita_istanze." + simple, grown);
                    if (grown > 0 && !now.isEmpty()) {
                        failures.add(grown + " istanze in più di " + simple + " dopo " + tabs + " schede «"
                                + kind.name() + "» chiuse");
                    }
                }
                growers(name, instances, now);
                heavier(name, bytes, histogramBytes());
                // Con -Dsessione.dumpAltre=<cartella> l'heap dopo ogni tipo che lo fa crescere di 20 MB o più.
                String dumps = System.getProperty("sessione.dumpAltre", "");
                if (!dumps.isBlank() && after - heap >= DUMP_MB * 1048576L) {
                    dumpTo(java.nio.file.Path.of(dumps, kind.name() + ".hprof").toString());
                }
                nextKind(all, index + 1, total);
            }));
        }));
    }

    /**
     * Apre e chiude {@code n} schede del tipo dato, una alla volta, come il
     * pulsante ×. Tiene un riferimento debole alla scheda e al suo contenuto.
     */
    private void openCloseOther(Kind kind, int n, List<WeakReference<Object>> closed, java.util.Set<String> types,
            Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        List<Tab> before = openTabs.get();
        try {
            kind.open().run();
        } catch (RuntimeException e) {
            fail("la scheda «" + kind.name() + "» non si è aperta: " + e);
            return;
        }
        until("la scheda «" + kind.name() + "»", () -> {
            Tab tab = addedTab(before);
            return tab != null && tab.getContent() != null && kind.ready().test(tab);
        }, () -> pause(OTHER_DWELL, () -> {
            // Qualche fotogramma con la scheda mostrata, poi la chiusura.
            Tab tab = addedTab(before);
            if (tab == null) {
                fail("la scheda «" + kind.name() + "» è sparita prima della chiusura");
                return;
            }
            closed.add(new WeakReference<>(tab));
            if (kind.ownContent()) {
                closed.add(new WeakReference<>(tab.getContent()));
            }
            watch(types, tab);
            watch(types, tab.getContent());
            if (!close.test(tab) || openTabs.get().contains(tab)) {
                fail("la scheda «" + kind.name() + "» non si è chiusa");
                return;
            }
            pause(0.02, () -> openCloseOther(kind, n - 1, closed, types, then));
        }));
    }

    /** Le cinque classi, array compresi, che occupano almeno 1 MB in più: dicono di che cosa è fatta la crescita. */
    private static void heavier(String name, java.util.Map<String, Long> before, java.util.Map<String, Long> after) {
        after.entrySet().stream()
                .map(e -> java.util.Map.entry(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0L)))
                .filter(e -> e.getValue() >= 1048576L).sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(5).forEach(e -> System.out.printf(Locale.ROOT, "MEMORIA-INFO %s.pesa %s +%.1f MB%n", name,
                        e.getKey(), e.getValue() / 1048576.0));
    }

    /** Le classi dell'app si guardano anche per numero di istanze. */
    private static void watch(java.util.Set<String> types, Object o) {
        if (o != null && o.getClass().getName().startsWith("deer.client.")) {
            types.add(o.getClass().getName());
        }
    }

    /** La scheda aperta dopo quelle di {@code before}, o null. */
    private Tab addedTab(List<Tab> before) {
        for (Tab t : openTabs.get()) {
            if (!before.contains(t)) {
                return t;
            }
        }
        return null;
    }

    private void openCloseWindows(int n, List<WeakReference<Object>> closed, Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        Object window = openWindow.get();
        closed.add(new WeakReference<>(window));
        // Qualche fotogramma con la finestra mostrata, poi la chiusura.
        pause(0.3, () -> {
            if (!closeWindow.test(window)) {
                fail("la finestra non si è chiusa");
                return;
            }
            pause(0.05, () -> openCloseWindows(n - 1, closed, then));
        });
    }

    private void executions() {
        List<SqlEditorTab> before = editors();
        open.accept(profile, SQL);
        until("l'editor delle esecuzioni", () -> added(before) != null && rows(added(before)) > 0, () -> {
            SqlEditorTab tab = added(before);
            long heap = heapAfterGc();
            java.util.Map<String, Long> bytes = histogramBytes();
            long start = System.nanoTime();
            repeat(tab, executions, () -> {
                memory("esecuzioni.secondi", (System.nanoTime() - start) / 1e9);
                long after = heapAfterGc();
                memory("esecuzioni.crescita_heap_mb", (after - heap) / 1048576.0);
                memory("esecuzioni.thread", threads());
                growers("esecuzioni", bytes, histogramBytes());
                close.test(tab);
                rest();
            });
        });
    }

    /** Esegue la query {@code n} volte, aspettando ogni volta la fine. */
    private void repeat(SqlEditorTab tab, int n, Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        tab.code().selectAll();
        tab.runCurrent();
        long started = System.nanoTime();
        boolean[] seen = {tab.isRunning()};
        until("la fine di un'esecuzione", () -> {
            if (tab.isRunning()) {
                seen[0] = true;
                return false;
            }
            // Se l'esecuzione è stata così breve da non vederla, basta che il tempo passi.
            return seen[0] || System.nanoTime() - started > 200_000_000L;
        }, () -> repeat(tab, n - 1, then));
    }

    /** Cinque connessioni aperte, ognuna con il suo editor, e nessun input: la CPU del processo. */
    private void rest() {
        List<ConnectionProfile> five = new ArrayList<>();
        try {
            for (int i = 1; i <= 5; i++) {
                five.add(copy(base, "riposo" + i, "Riposo " + i));
            }
        } catch (Exception e) {
            fail("profili di riposo non salvati: " + e.getMessage());
            return;
        }
        List<SqlEditorTab> before = editors();
        five.forEach(p -> open.accept(p, SQL));
        until("cinque editor con il risultato", () -> {
            List<SqlEditorTab> now = editors();
            now.removeAll(before);
            return now.size() >= 5 && now.stream().allMatch(t -> rows(t) > 0);
        }, () -> {
            // Prima il fuoco fuori dall'editor (nessun cursore che lampeggia), poi dentro.
            Node tree = stage.getScene().getRoot().lookup(".tree-view");
            if (tree != null) {
                tree.requestFocus();
            }
            pause(2, () -> idle("riposo", () -> {
                SqlEditorTab last = editors().getLast();
                last.code().requestFocus();
                pause(2, () -> idle("riposo_editor", this::restInField));
            }));
        });
    }

    /**
     * Il riposo con il fuoco in un campo di testo di JavaFX (non RichTextFX)
     * della finestra principale: il suo cursore lampeggia con un'animazione
     * di JavaFX, che finché gira tiene acceso l'impulso.
     */
    private void restInField() {
        Node field = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".text-field")) {
            if (n instanceof javafx.scene.control.TextField t && t.isEditable() && !t.isDisabled()
                    && t.isFocusTraversable() && visible(t)) {
                field = n;
                break;
            }
        }
        if (field == null) {
            System.out.println("MEMORIA-INFO riposo_campo nessun campo di testo nella finestra principale");
            restWithWindows(0);
            return;
        }
        field.requestFocus();
        pause(2, () -> idle("riposo_campo", () -> restWithWindows(0)));
    }

    private static boolean visible(Node n) {
        for (Node p = n; p != null; p = p.getParent()) {
            if (!p.isVisible()) {
                return false;
            }
        }
        return n.getScene() != null;
    }

    /**
     * Il riposo con una finestra aperta, per quelle di {@link #REST_WINDOWS}:
     * dice se una finestra lasciata aperta tiene acceso l'impulso (un timer,
     * un indicatore che gira, il cursore di un campo).
     */
    private void restWithWindows(int index) {
        if (windowKinds == null || index == REST_WINDOWS.size()) {
            windows();
            return;
        }
        String wanted = REST_WINDOWS.get(index);
        WindowKind kind = windowKinds.stream().filter(k -> k.name().equals(wanted)).findFirst().orElse(null);
        if (kind == null) {
            restWithWindows(index + 1);
            return;
        }
        List<javafx.stage.Window> before = List.copyOf(javafx.stage.Window.getWindows());
        RuntimeException[] failed = new RuntimeException[1];
        javafx.application.Platform.runLater(() -> {
            try {
                kind.open().run();
            } catch (RuntimeException e) {
                failed[0] = e;
            }
        });
        until("la finestra «" + kind.name() + "» per il riposo", () -> failed[0] != null || !opened(before).isEmpty(),
                () -> pause(2, () -> {
                    List<Stage> opened = opened(before);
                    if (failed[0] != null || opened.isEmpty()) {
                        fail("la finestra «" + kind.name() + "» non si è aperta: " + failed[0]);
                        return;
                    }
                    idle("riposo_finestra." + kind.name(), opened.getLast(), Math.max(1, restSeconds / 2), () -> {
                        javafx.application.Platform.runLater(() -> opened.reversed().forEach(
                                SessioneLungaSmoke::closeLikeUser));
                        pause(0.3, () -> restWithWindows(index + 1));
                    });
                }));
    }

    /**
     * Misura {@code restSeconds} secondi senza input: CPU del processo, i
     * thread che si svegliano di più e quanti impulsi fa JavaFX al secondo
     * (zero se nulla si anima).
     */
    private void idle(String name, Runnable then) {
        idle(name, stage, restSeconds, then);
    }

    /**
     * @param focused la finestra che ha il fuoco durante il riposo
     * @param rest per quanti secondi
     */
    private void idle(String name, Stage focused, int rest, Runnable then) {
        jdk.jfr.Recording jfr = RiposoJfr.start();
        long cpu = processCpuNanos();
        long wall = System.nanoTime();
        java.util.Map<Long, Long> threadCpu = threadCpu();
        java.util.Map<String, Long> switches = voluntarySwitches();
        java.util.Map<String, Long> contextSwitches = WindowsProcess.contextSwitches();
        MacProcess.Usage macBefore = MacProcess.usage();
        int[] pulses = {0};
        Runnable counter = () -> pulses[0]++;
        stage.getScene().addPostLayoutPulseListener(counter);
        // Con il fuoco in un'area RichTextFX il cursore deve lampeggiare, poi restare acceso (QuietCaret).
        int[] blinks = {0};
        javafx.beans.value.ChangeListener<Number> blink = (o, a, b) -> blinks[0]++;
        org.fxmisc.richtext.CaretNode caret =
                focused.getScene().getFocusOwner() instanceof org.fxmisc.richtext.GenericStyledArea<?, ?, ?> area
                        ? area.getCaretSelectionBind().getUnderlyingCaret() : null;
        if (caret != null) {
            caret.opacityProperty().addListener(blink);
        }
        // Senza la finestra attiva nessun nodo ha il fuoco: se qualcuno usa il computer durante la prova
        // il cursore si ferma, e il fallimento deve dirlo.
        boolean[] inactive = {!focused.isFocused()};
        javafx.beans.value.ChangeListener<Boolean> focus = (o, a, b) -> inactive[0] |= !b;
        focused.focusedProperty().addListener(focus);
        System.out.println("MEMORIA-INFO " + name + ".fuoco " + describe(focused.getScene().getFocusOwner()));
        // Non una PauseTransition: un'animazione in corso terrebbe acceso l'impulso di JavaFX.
        later(rest, () -> {
            long usedCpu = processCpuNanos() - cpu;
            double seconds = (System.nanoTime() - wall) / 1e9;
            stage.getScene().removePostLayoutPulseListener(counter);
            focused.focusedProperty().removeListener(focus);
            RiposoJfr.stop(jfr, name, seconds);
            String why = inactive[0] ? " (la finestra della prova ha perso il fuoco: corsa da ripetere)" : "";
            System.out.println("MEMORIA-INFO " + name + ".finestra_attiva " + !inactive[0]);
            if (usedCpu >= 0) {
                memory(name + ".cpu_percento_di_un_core", 100.0 * usedCpu / 1e9 / seconds);
            }
            memory(name + ".impulsi_al_secondo", pulses[0] / seconds);
            // Il cursore di un campo di testo lampeggia con un'animazione, a 60 impulsi al secondo, ma solo
            // per i primi dieci secondi (QuietFieldCaret): in un riposo lungo gli impulsi sono al più quelli.
            if (name.equals("riposo_campo") && seconds >= 20 && pulses[0] > 60 * 12) {
                failures.add(String.format(Locale.ROOT, "con il fuoco in un campo di testo %d impulsi in %.0f secondi: "
                        + "il cursore lampeggia ancora dopo dieci secondi fermo%s", pulses[0], seconds, why));
            }
            if (caret != null) {
                caret.opacityProperty().removeListener(blink);
                memory(name + ".cambi_del_cursore_al_secondo", blinks[0] / seconds);
                if (blinks[0] == 0) {
                    failures.add("il cursore dell'editor non lampeggia a riposo" + why);
                }
                // Dopo 10 secondi fermo smette di lampeggiare, ma resta acceso (QuietCaret.TIMEOUT).
                if (seconds > 12 && (!caret.isVisible() || caret.getOpacity() < 1)) {
                    failures.add("il cursore dell'editor è spento dopo il lampeggio" + why);
                }
            }
            java.util.Map<String, Long> switched = voluntarySwitches();
            if (!switches.isEmpty() && !switched.isEmpty()) {
                memory(name + ".risvegli_al_secondo", switchesBetween(switches, switched) / seconds);
            }
            java.util.Map<String, Long> contextSwitched = WindowsProcess.contextSwitches();
            if (!contextSwitches.isEmpty() && !contextSwitched.isEmpty()) {
                memory(name + ".cambi_di_contesto_al_secondo",
                        switchesBetween(contextSwitches, contextSwitched) / seconds);
            }
            MacProcess.Usage macAfter = MacProcess.usage();
            if (macBefore != null && macAfter != null) {
                memory(name + ".risvegli_dal_riposo_al_secondo",
                        (macAfter.idleWakeups() - macBefore.idleWakeups()) / seconds);
                memory(name + ".risvegli_da_interruzione_al_secondo",
                        (macAfter.interruptWakeups() - macBefore.interruptWakeups()) / seconds);
            }
            topThreads(name, threadCpu, threadCpu());
            memory(name + ".thread", threads());
            memory(name + ".heap_mb", heapAfterGc() / 1048576.0);
            nativeMemory(name);
            String dump = System.getProperty("sessione.dumpRiposo");
            if (dump != null && !dump.isBlank() && name.equals("riposo")) {
                dumpTo(dump);
            }
            then.run();
        });
    }

    private static String describe(Node n) {
        return n == null ? "nessuno" : n.getClass().getSimpleName() + n.getStyleClass();
    }

    private void finish() {
        // Con -Dsessione.dumpFine=<file> l'heap alla fine, da confrontare con quello di -Dsessione.dumpRiposo.
        String end = System.getProperty("sessione.dumpFine", "");
        if (!end.isBlank()) {
            heapAfterGc();
            dumpTo(end);
        }
        failures.forEach(f -> System.out.println("MEMORIA problema: " + f));
        System.out.println("MEMORIA esito=" + (failures.isEmpty() ? "OK" : "FALLITO"));
        done.accept(failures.isEmpty());
    }

    private void fail(String what) {
        failures.add(what);
        finish();
    }

    private List<SqlEditorTab> editors() {
        List<SqlEditorTab> out = new ArrayList<>();
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e && !out.contains(e)) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    /** L'editor aperto dopo quelli di {@code before}, o null. */
    private SqlEditorTab added(List<SqlEditorTab> before) {
        for (SqlEditorTab t : editors()) {
            if (!before.contains(t)) {
                return t;
            }
        }
        return null;
    }

    private static int rows(SqlEditorTab tab) {
        if (tab.getContent() == null) {
            return 0;
        }
        return tab.getContent().lookup(".results .table-view") instanceof TableView<?> t ? t.getItems().size() : 0;
    }

    /**
     * L'heap in uso dopo il GC, in byte. Prima dei tre GC che contano libera le
     * texture delle immagini sparite: JavaFX le tiene in una {@code WeakHashMap}
     * (in {@code SWResourceFactory} con il disegno software), che le lascia
     * andare solo quando disegna un'altra immagine, e solo quelle i cui
     * riferimenti sono già in coda. Quindi un GC, l'attesa della coda
     * ({@link #gcAndAwaitReferences}) e il disegno di un punto. Senza, le
     * ultime immagini grandi mostrate (le figure del manuale, 3,75 MB l'una)
     * contano come crescita.
     */
    private long heapAfterGc() {
        if (!gcAndAwaitReferences(REFERENCES_TIMEOUT_MS)) {
            failures.add("i riferimenti liberati dal GC non sono arrivati in coda in " + REFERENCES_TIMEOUT_MS
                    + " ms: la misura dell'heap non vale");
        }
        if (javafx.application.Platform.isFxApplicationThread()) {
            new javafx.scene.image.ImageView(new javafx.scene.image.WritableImage(1, 1)).snapshot(null, null);
        }
        for (int i = 0; i < 3; i++) {
            System.gc();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    /**
     * Fa un GC e aspetta che i riferimenti deboli che ha liberato siano nelle
     * loro code. {@code System.gc()} torna prima: in coda li mette dopo il
     * thread «Reference Handler», che su una macchina carica può tardare.
     *
     * <p>Due sentinelle, una dopo l'altra. Il thread prende i riferimenti
     * liberati a blocchi, e finisce un blocco prima di prendere il successivo.
     * La prima sentinella in coda dice che il blocco del primo GC è stato
     * preso; la seconda, creata dopo, sta in un blocco successivo: quando è in
     * coda, quello del primo GC è finito.
     *
     * @param timeoutMillis quanto aspetta al massimo, in tutto
     * @return falso se le sentinelle non arrivano in tempo
     */
    static boolean gcAndAwaitReferences(long timeoutMillis) {
        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        long deadline = System.nanoTime() + timeoutMillis * 1_000_000;
        try {
            for (int i = 0; i < 2; i++) {
                WeakReference<Object> sentinel = new WeakReference<>(new Object(), queue);
                System.gc();
                if (queue.remove(Math.max(1, (deadline - System.nanoTime()) / 1_000_000)) != sentinel) {
                    return false;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    /** Il tempo di CPU di ogni thread vivo, in ns. */
    private static java.util.Map<Long, Long> threadCpu() {
        var mx = ManagementFactory.getThreadMXBean();
        java.util.Map<Long, Long> out = new java.util.HashMap<>();
        for (long id : mx.getAllThreadIds()) {
            long t = mx.getThreadCpuTime(id);
            if (t >= 0) {
                out.put(id, t);
            }
        }
        return out;
    }

    /** I cinque thread che hanno usato più CPU durante il riposo: dicono chi si sveglia. */
    private static void topThreads(String name, java.util.Map<Long, Long> before, java.util.Map<Long, Long> after) {
        var mx = ManagementFactory.getThreadMXBean();
        after.entrySet().stream()
                .map(e -> java.util.Map.entry(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0L)))
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(5).forEach(e -> {
                    var info = mx.getThreadInfo(e.getKey());
                    String thread = info == null ? "?" : info.getThreadName().replace(' ', '_');
                    System.out.printf(Locale.ROOT, "MEMORIA-INFO %s.cpu_ms %s %.1f%n", name, thread, e.getValue() / 1e6);
                });
    }

    // ------------------------------------------------------------ istanze nell'heap

    /** Le righe di {@code jcmd <pid> GC.class_histogram} (solo oggetti vivi: fa un GC completo). */
    private static List<String[]> histogramRows() {
        String text = diagnostic("gcClassHistogram");
        List<String[]> rows = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String[] f = line.strip().split("\\s+");
            if (f.length >= 4 && f[0].endsWith(":")) {
                rows.add(f);
            }
        }
        return rows;
    }

    /** Per classe, quante istanze vive. */
    private static java.util.Map<String, Long> histogram() {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        histogramRows().forEach(f -> out.merge(f[3], Long.parseLong(f[1]), Long::sum));
        return out;
    }

    /** Per classe, quanti byte occupano le istanze vive. */
    private static java.util.Map<String, Long> histogramBytes() {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        histogramRows().forEach(f -> out.merge(f[3], Long.parseLong(f[2]), Long::sum));
        return out;
    }

    /**
     * Confronta le istanze prima e dopo le schede: quelle delle classi di
     * {@link #WATCHED} non devono crescere. Scrive anche le classi
     * dell'applicazione che crescono di più, per cercare chi trattiene.
     */
    private void compare(String name, java.util.Map<String, Long> before, java.util.Map<String, Long> after) {
        if (after.isEmpty()) {
            System.out.println("MEMORIA-INFO " + name + ".istanze non disponibili");
            return;
        }
        for (String type : WATCHED) {
            long grown = after.getOrDefault(type, 0L) - before.getOrDefault(type, 0L);
            String simple = type.substring(type.lastIndexOf('.') + 1);
            memory(name + ".istanze." + simple, after.getOrDefault(type, 0L));
            memory(name + ".crescita_istanze." + simple, grown);
            if (grown > 0) {
                failures.add(grown + " istanze in più di " + simple + " dopo " + tabs + " schede chiuse (" + name + ")");
            }
        }
        growers(name, before, after);
    }

    /** Le dieci classi dell'applicazione e delle sue librerie che crescono di più (istanze o byte). */
    private void growers(String name, java.util.Map<String, Long> before, java.util.Map<String, Long> after) {
        after.entrySet().stream().filter(e -> !e.getKey().startsWith("["))
                .map(e -> java.util.Map.entry(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0L)))
                .filter(e -> e.getValue() >= Math.max(10, tabs / 2))
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(10)
                .forEach(e -> System.out.printf(Locale.ROOT, "MEMORIA-INFO %s.cresce %s +%d%n", name, e.getKey(),
                        e.getValue()));
    }

    private static void threadNames() {
        var mx = ManagementFactory.getThreadMXBean();
        java.util.Map<String, Integer> names = new java.util.TreeMap<>();
        for (var info : mx.getThreadInfo(mx.getAllThreadIds())) {
            if (info != null) {
                names.merge(info.getThreadName().replaceAll("\\d+", "N").replace(' ', '_'), 1, Integer::sum);
            }
        }
        names.forEach((n, c) -> System.out.println("MEMORIA-INFO thread " + n + " " + c));
    }

    // ------------------------------------------------------------ memoria nativa

    /**
     * La memoria nativa della JVM per categoria, come
     * {@code jcmd <pid> VM.native_memory summary}: serve
     * {@code -XX:NativeMemoryTracking=summary}. Conta ciò che alloca la JVM
     * (heap, classi, thread, codice compilato, GC), non ciò che allocano le
     * librerie native (GTK, Prism, i driver): quello è la differenza con RSS.
     */
    private static void nativeMemory(String name) {
        long rss = residentMb();
        if (rss >= 0) {
            memory(name + ".rss_mb", rss);
        }
        WindowsProcess.Memory windows = WindowsProcess.memory();
        if (windows != null) {
            memory(name + ".working_set_mb", windows.workingSet() / 1048576.0);
            memory(name + ".privata_mb", windows.privateBytes() / 1048576.0);
        }
        MacProcess.Usage mac = MacProcess.usage();
        if (mac != null) {
            memory(name + ".footprint_mb", mac.footprint() / 1048576.0);
        }
        String text = diagnostic("vmNativeMemory", "summary");
        java.util.regex.Matcher total = java.util.regex.Pattern.compile(
                "Total: reserved=(\\d+)KB, committed=(\\d+)KB").matcher(text);
        if (!total.find()) {
            System.out.println("MEMORIA-INFO " + name + ".nmt spento (serve -XX:NativeMemoryTracking=summary)");
            return;
        }
        memory(name + ".nmt.totale_mb", Long.parseLong(total.group(2)) / 1024.0);
        java.util.regex.Matcher category = java.util.regex.Pattern.compile(
                "(?m)^-\\s+([A-Za-z][A-Za-z ]*?) \\(reserved=(\\d+)KB, committed=(\\d+)KB").matcher(text);
        while (category.find()) {
            double mb = Long.parseLong(category.group(3)) / 1024.0;
            if (mb >= 1.0) {
                memory(name + ".nmt." + category.group(1).strip().toLowerCase(Locale.ROOT).replace(' ', '_') + "_mb",
                        mb);
            }
        }
    }

    /** Un comando diagnostico della JVM, quelli di {@code jcmd}, chiesto da dentro; vuoto se non c'è. */
    private static String diagnostic(String command, String... args) {
        try {
            Object out = ManagementFactory.getPlatformMBeanServer().invoke(
                    new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), command,
                    new Object[] {args}, new String[] {String[].class.getName()});
            return out == null ? "" : out.toString();
        } catch (javax.management.JMException | RuntimeException e) {
            return "";
        }
    }

    /**
     * Per ogni thread del processo, quante volte ha lasciato la CPU da solo
     * (un'attesa finita: un risveglio), da {@code /proc}; vuoto fuori da Linux.
     */
    private static java.util.Map<String, Long> voluntarySwitches() {
        java.util.Map<String, Long> out = new java.util.HashMap<>();
        java.nio.file.Path tasks = java.nio.file.Path.of("/proc/self/task");
        if (!java.nio.file.Files.isDirectory(tasks)) {
            return out;
        }
        try (var dirs = java.nio.file.Files.newDirectoryStream(tasks)) {
            for (java.nio.file.Path t : dirs) {
                try {
                    for (String line : java.nio.file.Files.readAllLines(t.resolve("status"))) {
                        if (line.startsWith("voluntary_ctxt_switches:")) {
                            out.put(t.getFileName().toString(), Long.parseLong(line.replaceAll("\\D", "")));
                        }
                    }
                } catch (java.io.IOException | RuntimeException e) {
                    // Il thread è finito tra l'elenco e la lettura.
                }
            }
        } catch (java.io.IOException e) {
            return java.util.Map.of();
        }
        return out;
    }

    /** I risvegli tra due letture: un thread finito nel frattempo non conta, uno nuovo conta da zero. */
    private static long switchesBetween(java.util.Map<String, Long> before, java.util.Map<String, Long> after) {
        long total = 0;
        for (var e : after.entrySet()) {
            total += Math.max(0, e.getValue() - before.getOrDefault(e.getKey(), 0L));
        }
        return total;
    }

    /**
     * Thread vivi, senza i lavoratori dei {@code ForkJoinPool}: sono i carrier dei thread virtuali (le attività in
     * background) e del pool comune, nascono su richiesta fino al numero di core e non sono una perdita. Su una
     * macchina con più core ne nascono di più.
     */
    private static int threads() {
        int count = 0;
        for (java.lang.management.ThreadInfo info : ManagementFactory.getThreadMXBean()
                .getThreadInfo(ManagementFactory.getThreadMXBean().getAllThreadIds())) {
            if (info != null && !isPoolWorker(info.getThreadName())) {
                count++;
            }
        }
        return count;
    }

    static boolean isPoolWorker(String name) {
        return name.startsWith("ForkJoinPool") && name.contains("-worker-");
    }

    private static long processCpuNanos() {
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            return os.getProcessCpuTime();
        }
        return -1;
    }

    private static long residentMb() {
        MacProcess.Usage mac = MacProcess.usage();
        if (mac != null) {
            return mac.resident() / 1048576;
        }
        try {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
                if (line.startsWith("VmRSS:")) {
                    return Long.parseLong(line.replaceAll("\\D", "")) / 1024;
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            return -1;
        }
        return -1;
    }

    private static String gcNames() {
        return String.join(",", ManagementFactory.getGarbageCollectorMXBeans().stream().map(b -> b.getName())
                .toList()).replace(' ', '_');
    }

    /** Con {@code -Dsessione.dump=<file.hprof>} scrive l'heap, per cercare chi tiene le schede. */
    private static void dump() {
        String path = System.getProperty("sessione.dump");
        if (path == null || path.isBlank()) {
            return;
        }
        dumpTo(path);
    }

    private static void dumpTo(String path) {
        try {
            ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).dumpHeap(path, true);
            System.out.println("MEMORIA-INFO dump " + path);
        } catch (java.io.IOException | RuntimeException e) {
            System.out.println("MEMORIA-INFO dump non riuscito: " + e.getMessage());
        }
    }

    private static void memory(String metric, double value) {
        System.out.printf(Locale.ROOT, "MEMORIA %s %.2f%n", metric, value);
    }

    /** Aspetta su un thread a parte, senza animazioni, poi torna sul thread JavaFX. */
    private static void later(int seconds, Runnable r) {
        Thread.ofPlatform().daemon().name("sessione-lunga-riposo").start(() -> {
            try {
                Thread.sleep(seconds * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            javafx.application.Platform.runLater(r);
        });
    }

    private static void pause(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    /** Controlla la condizione a ogni fotogramma; dopo 60 secondi rinuncia. */
    private void until(String what, BooleanSupplier condition, Runnable then) {
        long deadline = System.nanoTime() + 60_000_000_000L;
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (condition.getAsBoolean()) {
                    stop();
                    then.run();
                } else if (System.nanoTime() > deadline) {
                    stop();
                    fail("tempo scaduto aspettando " + what);
                }
            }
        }.start();
    }
}

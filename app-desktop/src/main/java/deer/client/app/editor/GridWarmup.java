package deer.client.app.editor;

import deer.client.app.FramePacing;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.event.EventHandler;
import javafx.scene.Scene;
import javafx.scene.input.InputEvent;
import javafx.stage.Window;

/**
 * Scalda la griglia dei risultati nei momenti liberi.
 *
 * <p>Le prime aperture di un risultato costano il doppio o il triplo delle
 * successive: le classi ci sono, ma il codice che dispone tabella e celle è
 * ancora interpretato o compilato in fretta. Qui una griglia finta, in una
 * scena che non si mostra mai, riceve più volte righe inventate di ogni tipo e
 * fa CSS e layout: la JVM compila bene quel codice prima che serva davanti a
 * chi aspetta.
 *
 * <p>Niente database e nessun dato vero. Il lavoro è diviso in passi, uno per
 * volta sul thread JavaFX: {@link #afterPrepared} li comincia dopo che la prima
 * scheda SQL ha preparato la sua griglia ({@link GridPreparation}), che
 * paga le classi e gli stili mai visti, e li distanzia aspettando che l'utente
 * sia fermo. Chi non apre mai una scheda SQL non paga niente.
 */
public final class GridWarmup {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(GridWarmup.class);
    private static final double WIDTH = 1200;
    private static final double HEIGHT = 520;
    /** Quante volte si mostra il risultato inventato: oltre, il guadagno misurato è di un millisecondo. */
    static final int ROUNDS = 48;
    private static final int COLUMNS = GridPreparation.COLUMNS;
    private static final int FEWER_COLUMNS = 12;

    /** Spegne il riscaldamento: {@code -Ddeerclient.gridwarmup=off}. */
    public static final String PROPERTY = "deerclient.gridwarmup";
    /** Quanto si aspetta dopo la preparazione della prima griglia prima del primo passo. */
    static final long AFTER_PREPARED_MS = 1_000;
    /** Quanto deve essere passato dall'ultimo tasto o movimento del mouse. */
    static final long AFTER_INPUT_MS = 500;
    /** Ogni quanto si guarda se c'è un momento libero: un passo alla volta. */
    private static final long TICK_MS = 40;

    /** Ogni quanto si riguarda quando il momento libero non c'è. */
    private static final long BUSY_TICK_MS = 250;

    /** Gli editor che stanno eseguendo; sul thread JavaFX. Una scheda chiusa a metà non resta qui. */
    private static final Set<Object> RUNNING = Collections.newSetFromMap(new WeakHashMap<>());
    /** Vero da quando il riscaldamento della sessione è partito: basta una volta. */
    private static boolean scheduled;
    /** Vero quando il riscaldamento della sessione è finito; per le prove. */
    private static boolean finished;
    /** Quanto è durato in tutto e il suo passo più lungo, in ms; per le prove. */
    private static double totalMillis;
    private static double longestMillis;

    private final List<Runnable> steps = new ArrayList<>();
    private ResultsView view;
    private int step;

    /**
     * @param stylesheets i fogli di stile della finestra: la griglia finta si veste come quella vera
     */
    public GridWarmup(List<String> stylesheets) {
        List<String> sheets = List.copyOf(stylesheets);
        // La vista con le sue barre e i suoi menu.
        steps.add(() -> view = new ResultsView());
        // In una scena che non ha finestra, vestita come quella vera.
        steps.add(() -> {
            Scene scene = new Scene(view, WIDTH, HEIGHT);
            scene.getStylesheets().setAll(sheets);
            view.resize(WIDTH, HEIGHT);
            view.applyCss();
        });
        steps.add(() -> view.layout());
        // Poche colonne e poche righe in più alla volta: skin, intestazioni e celle si creano in passi brevi.
        for (int columns : new int[] {1, 3, 6, 9, 12, 16, COLUMNS}) {
            show(1, columns, 0);
        }
        for (int rows : new int[] {2, 4, 6, 9, 12, 15, 18, 21}) {
            show(rows, COLUMNS, 0);
        }
        // I tre casi veri: la query rieseguita, le colonne diverse, le colonne in più.
        for (int n = 0; n < ROUNDS; n++) {
            int columns = n % 6 == 4 ? FEWER_COLUMNS : COLUMNS;
            int shift = n % 6 == 2 || n % 6 == 3 ? 3 : 0;
            show(ROWS, columns, shift);
        }
    }

    /** Le righe a regime: più di quante ne stanno in vista. */
    private static final int ROWS = 60;

    /** Un risultato in tre passi, perché nessuno tenga fermo a lungo il thread JavaFX. */
    private void show(int rows, int columns, int shift) {
        steps.add(() -> view.show(result(rows, columns, shift), () -> { }));
        steps.add(() -> view.applyCss());
        steps.add(() -> view.layout());
    }

    /**
     * Vero se adesso si può fare un passo: la griglia della prima scheda è
     * preparata da un po' e l'utente è fermo.
     *
     * @param nowMs adesso
     * @param preparedMs quando la prima griglia si è preparata
     * @param lastInputMs l'ultimo evento di tastiera o di mouse
     */
    static boolean idle(long nowMs, long preparedMs, long lastInputMs) {
        return nowMs - preparedMs >= AFTER_PREPARED_MS && nowMs - lastInputMs >= AFTER_INPUT_MS;
    }

    /** Vero quando il riscaldamento della sessione è finito, o non ci sarà; per le prove. */
    public static boolean finished() {
        return finished || "off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
    }

    /** Quanto lavoro ha fatto in tutto sul thread JavaFX, in ms; per le prove. */
    public static double totalMillis() {
        return totalMillis;
    }

    /** Quanto è durato il passo più lungo, in ms: di tanto può aspettare un tasto; per le prove. */
    public static double longestMillis() {
        return longestMillis;
    }

    /**
     * Un editor esegue o ha finito: mentre una query è in corso non si fanno
     * passi, perché il suo risultato non deve mettersi in coda dietro a uno.
     *
     * @param editor chi esegue
     * @param now vero se esegue adesso
     */
    static void running(Object editor, boolean now) {
        if (now) {
            RUNNING.add(editor);
        } else {
            RUNNING.remove(editor);
        }
    }

    /** Vero mentre almeno un editor esegue. */
    static boolean busy() {
        return !RUNNING.isEmpty();
    }

    /**
     * Scalda la griglia nei momenti liberi, una volta per sessione: un passo
     * ogni {@value #TICK_MS} ms, solo se da {@value #AFTER_INPUT_MS} ms non
     * arrivano tasti né mouse in nessuna finestra, sullo schermo niente si
     * muove e nessuna query è in corso. Da chiamare sul thread JavaFX quando la
     * prima griglia si è preparata.
     *
     * @param stylesheets gli stili della finestra di quella griglia
     */
    static void afterPrepared(List<String> stylesheets) {
        if (scheduled || "off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"))) {
            return;
        }
        scheduled = true;
        new Session(new GridWarmup(stylesheets)).start();
    }

    /** Il riscaldamento della sessione: quando fare un passo, e con quale orologio. */
    private static final class Session {
        private final GridWarmup warmup;
        private final long prepared = nowMs();
        private long lastInput = prepared;
        private final EventHandler<InputEvent> seen = e -> lastInput = nowMs();
        private final ListChangeListener<Window> windows = change -> {
            while (change.next()) {
                change.getRemoved().forEach(w -> w.removeEventFilter(InputEvent.ANY, seen));
                change.getAddedSubList().forEach(w -> w.addEventFilter(InputEvent.ANY, seen));
            }
        };
        /** Un orologio fuori da JavaFX: un'animazione terrebbe vivi i fotogrammi per tutta l'attesa. */
        private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().daemon().name("griglia-riscaldo").factory());

        Session(GridWarmup warmup) {
            this.warmup = warmup;
        }

        void start() {
            Window.getWindows().forEach(w -> w.addEventFilter(InputEvent.ANY, seen));
            Window.getWindows().addListener(windows);
            later(TICK_MS);
        }

        private void later(long ms) {
            clock.schedule(() -> Platform.runLater(this::tick), ms, TimeUnit.MILLISECONDS);
        }

        private void tick() {
            if (busy() || FramePacing.moving() || !idle(nowMs(), prepared, lastInput)) {
                later(BUSY_TICK_MS);
                return;
            }
            long t0 = System.nanoTime();
            boolean more = false;
            try {
                more = warmup.next();
            } catch (RuntimeException e) {
                LOG.warn("Il riscaldamento della griglia si ferma: {}", e.toString());
            }
            double ms = (System.nanoTime() - t0) / 1e6;
            totalMillis += ms;
            longestMillis = Math.max(longestMillis, ms);
            if (more) {
                later(TICK_MS);
            } else {
                end();
            }
        }

        private void end() {
            clock.shutdown();
            Window.getWindows().removeListener(windows);
            Window.getWindows().forEach(w -> w.removeEventFilter(InputEvent.ANY, seen));
            finished = true;
            LOG.debug("Griglia scaldata: {} passi, {} ms in tutto, il più lungo {} ms", warmup.steps.size(),
                    Math.round(totalMillis), Math.round(longestMillis));
        }

        private static long nowMs() {
            return System.nanoTime() / 1_000_000;
        }
    }

    /** Quanti passi sono. */
    public int steps() {
        return steps.size();
    }

    /**
     * Fa il passo successivo, sul thread JavaFX.
     *
     * @return falso quando non ce ne sono più
     */
    public boolean next() {
        if (step >= steps.size()) {
            view = null;
            return false;
        }
        steps.get(step++).run();
        return true;
    }

    /** Righe inventate: intero, testo, decimale, data e ora, testo con NULL, booleano. */
    static ExecutionResult.Rows result(int rows, int cols, int shift) {
        List<ColumnInfo> columns = new ArrayList<>(cols);
        for (int k = 0; k < cols; k++) {
            int c = k + shift;
            columns.add(switch (c % 6) {
                case 0 -> new ColumnInfo("a" + c, "INTEGER", Types.INTEGER);
                case 1 -> new ColumnInfo("b" + c, "VARCHAR", Types.VARCHAR);
                case 2 -> new ColumnInfo("c" + c, "NUMERIC", Types.NUMERIC);
                case 3 -> new ColumnInfo("d" + c, "TIMESTAMP", Types.TIMESTAMP);
                case 4 -> new ColumnInfo("e" + c, "VARCHAR", Types.VARCHAR);
                default -> new ColumnInfo("f" + c, "BOOLEAN", Types.BOOLEAN);
            });
        }
        List<List<Object>> data = new ArrayList<>(rows);
        for (int r = 0; r < rows; r++) {
            List<Object> row = new ArrayList<>(cols);
            for (int c = shift; c < cols + shift; c++) {
                row.add(switch (c % 6) {
                    case 0 -> (Object) (long) (r * 7919);
                    case 1 -> "testo " + r;
                    case 2 -> new BigDecimal(r * 13 + ".50");
                    case 3 -> "2026-01-" + (r % 28 + 10) + " 10:" + (r % 50 + 10) + ":00";
                    case 4 -> r % 3 == 0 ? null : "nota " + r;
                    default -> r % 2 == 0;
                });
            }
            data.add(row);
        }
        return new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ofMillis(1), List.of(), columns, data,
                false);
    }
}

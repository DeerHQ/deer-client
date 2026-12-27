package deer.client.app.editor;

import deer.client.app.Fx;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.event.EventHandler;
import javafx.scene.Scene;
import javafx.scene.input.InputEvent;
import javafx.scene.input.MouseEvent;

/**
 * Quando e quanto preparare la griglia di una scheda nuova prima del suo primo
 * risultato. Il lavoro è a pezzi piccoli, uno per fotogramma o più se sono brevi, e
 * si fa solo a scheda ferma: il testo è entrato e colorato, e da
 * {@value #QUIET_MS} ms non arrivano tasti, clic o rotella. La prima volta non
 * si aspettano quei {@value #QUIET_MS} ms: si comincia al fotogramma dopo, e ci si ferma al
 * primo tasto, così chi esegue subito trova già fatta una parte. Ogni pezzo si
 * misura, e da quanto è durato si decide quanto fare in quello dopo.
 *
 * <p>Ogni pezzo lascia la griglia com'era: tra l'uno e l'altro chi guarda vede
 * sempre la griglia vuota, e un risultato vero può arrivare in qualunque
 * momento. Se arriva prima della fine la preparazione smette lì. Se la scheda
 * si chiude o la griglia non si vede si ferma; riprende con {@link #start()}, che
 * chiama chi la rimette a schermo.
 */
final class GridPreparation {
    /** Le colonne del risultato inventato: quelle di un risultato comune. */
    static final int COLUMNS = 20;
    /** Le righe del risultato inventato: più di quante ne stanno in vista. */
    static final int ROWS = 60;
    /** Da quanto l'utente deve essere fermo, e ogni quanto si riguarda. */
    private static final long QUIET_MS = 250;
    /** Quante volte si aspetta una scheda occupata prima di rinunciare: niente risvegli per sempre. */
    private static final int MAX_WAITS = 120;

    /** A che punto è la griglia da preparare. */
    enum State {
        /** Si può fare un pezzo. */
        FREE,
        /** La scheda sta facendo altro: si riprova tra poco. */
        BUSY,
        /** La griglia non si vede: si smette finché qualcuno non richiama {@link #start()}. */
        AWAY,
        /** C'è già un risultato: non serve più. */
        USED
    }

    /**
     * Un pezzo: le righe da mostrare e le colonne da {@code from} compresa a
     * {@code to} esclusa.
     */
    record Step(int rows, int from, int to) {}

    /** Ciò che la griglia sa fare per prepararsi, sul thread JavaFX. */
    interface Grid {
        State state();

        Scene scene();

        /** Costruisce una colonna da mettere da parte; falso se ci sono già tutte. */
        boolean makeColumn();

        /** Righe e colonne in vista: le celle fuori vista non entrano nella scena. */
        Plan plan();

        /** Mostra il pezzo, fa CSS e layout e torna vuota, tutto in questo giro. */
        void show(Step step);

        /** La preparazione è finita, o un risultato vero è arrivato prima: da qui non lavora più. */
        void ended();
    }

    /**
     * Quanto fare in ogni pezzo. Prima la sola intestazione, poi le righe con
     * una colonna, poi le altre colonne in vista, poche per volta, e in fondo le
     * intestazioni delle colonne fuori vista: il primo risultato le veste tutte,
     * anche quelle che non si vedono. Un pezzo
     * breve fa crescere il successivo, uno lungo lo dimezza; dopo
     * {@value #MAX_SLOW} pezzi lunghi di seguito ci si ferma.
     */
    static final class Plan {
        /** Sotto questa durata il pezzo dopo raddoppia. */
        static final double SHORT_MS = 8;
        /** Sopra questa il pezzo dopo si dimezza. */
        static final double LONG_MS = 16;
        /** Un pezzo così lungo è lento: la macchina non ce la fa, o è occupata. */
        static final double SLOW_MS = 35;
        static final int MAX_SLOW = 4;
        /** Da quante intestazioni fuori vista si comincia: senza righe una colonna costa poco. */
        static final int HEADERS = 4;

        private final int visibleRows;
        private final int visibleColumns;
        private int rows;
        private int from;
        private int to = 1;
        private int size = 1;
        private int slow;
        /** Vero quando restano solo le intestazioni fuori vista. */
        private boolean headers;
        private boolean over;

        Plan(int visibleRows, int visibleColumns) {
            this.visibleRows = Math.clamp(visibleRows, 1, ROWS);
            this.visibleColumns = Math.clamp(visibleColumns, 1, COLUMNS);
        }

        /** Il pezzo da fare adesso, o {@code null} se è finita. */
        Step next() {
            return over ? null : new Step(headers ? 0 : rows >= visibleRows ? ROWS : rows, from, to);
        }

        /** Dice quanto è durato il pezzo dato da {@link #next()}. */
        void done(double millis) {
            slow = millis > SLOW_MS ? slow + 1 : 0;
            if (millis < SHORT_MS) {
                size *= 2;
            } else if (millis > LONG_MS) {
                size = Math.max(1, size / 2);
            }
            if (slow >= MAX_SLOW) {
                over = true;
            } else if (rows < visibleRows) {
                rows = Math.min(visibleRows, rows + size);
                if (rows == visibleRows) {
                    // Una colonna in più tocca tutte le righe: si riparte da una.
                    size = 1;
                }
            } else if (to < visibleColumns) {
                from = to;
                to = Math.min(visibleColumns, to + size);
            } else if (to < COLUMNS) {
                size = headers ? size : HEADERS;
                headers = true;
                from = to;
                to = Math.min(COLUMNS, to + size);
            } else {
                over = true;
            }
        }
    }

    /** Quanto del fotogramma va alle colonne da mettere da parte. */
    private static final long COLUMNS_NANOS = 8_000_000;

    private static volatile long lastNanos = -1;
    private static volatile long lastLongestNanos = -1;

    private final Grid grid;
    private final EventHandler<InputEvent> input = this::input;
    private Scene watched;
    private long lastInput;
    private Plan plan;
    private boolean columnsMade;
    private boolean scheduled;
    /** Vero dalla prima volta che la griglia è stata disposta. */
    private boolean begun;
    private boolean finished;
    private int waits;
    private long total;
    private long longest;

    GridPreparation(Grid grid) {
        this.grid = grid;
    }

    /** Comincia, o riprende da dov'era. Non fa niente se è finita o già in attesa. */
    void start() {
        if (!finished && !scheduled) {
            waits = 0;
            if (begun) {
                later();
                return;
            }
            begun = true;
            // Da adesso, non dal primo giro: un tasto premuto intanto deve contare.
            listen(grid.scene());
            scheduled = true;
            Fx.rightAfterFrame(this::turn);
        }
    }

    /** Vero se la griglia è pronta, per intero o fin dove questa macchina permette. */
    boolean finished() {
        return finished;
    }

    /** Quanto è durata in tutto l'ultima preparazione finita, in ms, o -1; per le prove. */
    static double lastMillis() {
        return lastNanos < 0 ? -1 : lastNanos / 1e6;
    }

    /** Il pezzo più lungo dell'ultima preparazione finita, in ms, o -1; per le prove. */
    static double lastLongestMillis() {
        return lastLongestNanos < 0 ? -1 : lastLongestNanos / 1e6;
    }

    private void input(InputEvent e) {
        // Il mouse che passa non conta: un pezzo è più corto di un fotogramma o poco più.
        if (e.getEventType() == MouseEvent.MOUSE_MOVED || e.getEventType() == MouseEvent.MOUSE_ENTERED
                || e.getEventType() == MouseEvent.MOUSE_EXITED || e.getEventType() == MouseEvent.MOUSE_ENTERED_TARGET
                || e.getEventType() == MouseEvent.MOUSE_EXITED_TARGET) {
            return;
        }
        lastInput = System.nanoTime();
    }

    /** Non con un'animazione: terrebbe acceso un fotogramma dopo l'altro solo per aspettare. */
    private void later() {
        scheduled = true;
        CompletableFuture.delayedExecutor(QUIET_MS, TimeUnit.MILLISECONDS, Platform::runLater).execute(this::turn);
    }

    private void turn() {
        scheduled = false;
        State state = grid.state();
        if (state == State.USED) {
            end();
            return;
        }
        if (state == State.AWAY) {
            watch(null);
            return;
        }
        if (watched != grid.scene()) {
            // La scheda è tornata davanti, o è passata in un'altra finestra.
            listen(grid.scene());
        }
        if (state == State.BUSY) {
            if (++waits < MAX_WAITS) {
                later();
            } else {
                watch(null);
            }
            return;
        }
        if (System.nanoTime() - lastInput < TimeUnit.MILLISECONDS.toNanos(QUIET_MS)) {
            later();
            return;
        }
        waits = 0;
        boolean more = false;
        try {
            more = work();
        } finally {
            if (more) {
                scheduled = true;
                Fx.rightAfterFrame(this::turn);
            } else {
                end();
            }
        }
    }

    private void end() {
        finished = true;
        watch(null);
        grid.ended();
    }

    /**
     * Vero se dopo un pezzo durato {@code last} ne sta un altro nello stesso fotogramma, in cui se ne
     * sono già andati {@code spent}: il prossimo può essere il doppio. Uno per fotogramma, quando sono
     * brevi, lascerebbe la griglia a metà a chi esegue subito.
     */
    static boolean another(double spent, double last) {
        return spent + 2 * last <= Plan.SHORT_MS;
    }

    /** Il lavoro di un fotogramma; falso se era l'ultimo. */
    private boolean work() {
        long t0 = System.nanoTime();
        if (!columnsMade) {
            while (System.nanoTime() - t0 < COLUMNS_NANOS) {
                if (!grid.makeColumn()) {
                    columnsMade = true;
                    break;
                }
            }
            spent(System.nanoTime() - t0);
            return true;
        }
        if (plan == null) {
            plan = grid.plan();
        }
        double millis;
        do {
            long start = System.nanoTime();
            grid.show(plan.next());
            millis = (System.nanoTime() - start) / 1e6;
            plan.done(millis);
        } while (plan.next() != null && another((System.nanoTime() - t0) / 1e6, millis));
        spent(System.nanoTime() - t0);
        if (plan.next() != null) {
            return true;
        }
        lastNanos = total;
        lastLongestNanos = longest;
        return false;
    }

    private void spent(long nanos) {
        total += nanos;
        longest = Math.max(longest, nanos);
    }

    /** Guarda i tasti di {@code scene} da adesso, come se l'utente fosse fermo da abbastanza. */
    private void listen(Scene scene) {
        watch(scene);
        lastInput = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(QUIET_MS);
    }

    private void watch(Scene scene) {
        if (watched != null) {
            watched.removeEventFilter(InputEvent.ANY, input);
        }
        watched = scene;
        if (scene != null) {
            scene.addEventFilter(InputEvent.ANY, input);
        }
    }
}

package deer.client.app;

import deer.client.core.perf.FxWatchdog;
import deer.client.core.perf.PerfTrace;
import deer.client.core.perf.Phase;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le fasi di un'esecuzione dopo il risultato: griglia mostrata, primo pulse,
 * interfaccia di nuovo libera e frame disegnato. Con il registro spento
 * ({@link PerfTrace}) non fa nulla e non aggancia nulla.
 */
public final class PerfFrames {
    private static final Logger LOG = LoggerFactory.getLogger(PerfFrames.class);
    private static volatile FxWatchdog watchdog;
    /** Falso se il thread del disegno di JavaFX non accetta più lavori da qui: la fase «disegnato» manca. */
    private static volatile boolean renderJobs = true;

    private PerfFrames() {}

    /**
     * Accende il cane da guardia del thread JavaFX ({@link FxWatchdog}) se lo
     * chiedono {@code deerclient.fxwatchdog=on} o il registro delle fasi
     * acceso, oppure se {@code force} è vero. Da chiamare sul thread JavaFX;
     * una seconda chiamata rende il cane già acceso.
     *
     * @return il cane acceso, o null se nessuno lo chiede
     */
    public static FxWatchdog startWatchdog(boolean force) {
        if (watchdog == null && (force || FxWatchdog.requested())) {
            // Il cane si spegne da sé quando JavaFX, chiuso, rifiuta un compito.
            watchdog = new FxWatchdog(Platform::runLater, Thread.currentThread(), FxWatchdog.PERIOD,
                    FxWatchdog.THRESHOLD);
        }
        return watchdog;
    }

    /** Il cane da guardia acceso, o null. */
    public static FxWatchdog watchdog() {
        return watchdog;
    }

    /**
     * Il risultato è appena stato mostrato in {@code node}: scrive
     * {@link Phase#SHOWN}, poi {@link Phase#FIRST_FRAME} al primo pulse con il
     * layout fatto, {@link Phase#INTERACTIVE} quando il thread JavaFX ha
     * svuotato la coda dopo quel pulse e {@link Phase#DRAWN} quando il thread
     * del disegno ha finito il frame di quel pulse.
     */
    public static void afterShow(long id, Node node) {
        if (id == 0 || !PerfTrace.enabled()) {
            return;
        }
        PerfTrace.mark(id, Phase.SHOWN);
        Scene scene = node == null ? null : node.getScene();
        if (scene == null && Fx.mainWindow() != null) {
            // Una scheda appena aperta non è ancora nella scena: il pulse è comunque di tutta l'app.
            scene = Fx.mainWindow().getScene();
        }
        if (scene == null) {
            // Fuori da una scena non c'è un pulse da aspettare: resta l'uscita dalla coda.
            Platform.runLater(() -> {
                PerfTrace.mark(id, Phase.INTERACTIVE);
                afterDrawing(id);
            });
            return;
        }
        Scene target = scene;
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            PerfTrace.mark(id, Phase.FIRST_FRAME);
            target.removePostLayoutPulseListener(listener[0]);
            Platform.runLater(() -> {
                PerfTrace.mark(id, Phase.INTERACTIVE);
                afterDrawing(id);
            });
        };
        target.addPostLayoutPulseListener(listener[0]);
        // Un pulse si chiede: senza cambi visibili JavaFX non ne farebbe.
        Platform.requestNextPulse();
    }

    /**
     * Scrive {@link Phase#DRAWN} quando il thread del disegno di JavaFX
     * (QuantumRenderer) arriva a un lavoro messo in coda adesso.
     *
     * <p>JavaFX non ha un'API pubblica per la fine del disegno. Il pulse,
     * sul thread JavaFX, fa CSS e layout e alla fine consegna il disegno di
     * ogni scena sporca al thread del disegno, che è uno solo e prende i
     * lavori in ordine. Il disegno comprende la consegna dell'immagine alla
     * finestra ({@code present}, o la copia dei pixel con la pipeline
     * software). Da chiamare sul thread JavaFX dopo il pulse, cioè da un
     * {@code runLater} chiesto dentro il pulse: il lavoro va in coda dopo il
     * disegno di quel pulse, e quando parte il disegno è finito.
     *
     * <p>{@code Toolkit.addRenderJob} è un'API interna di JavaFX. Funziona
     * perché JavaFX sta nel classpath, quindi nel modulo senza nome, come
     * l'app. Se un giorno non funziona più, la fase manca e lo scrive il log
     * una volta sola.
     */
    private static void afterDrawing(long id) {
        if (!renderJobs) {
            return;
        }
        try {
            com.sun.javafx.tk.Toolkit.getToolkit()
                    .addRenderJob(new com.sun.javafx.tk.RenderJob(() -> PerfTrace.mark(id, Phase.DRAWN)));
        } catch (RuntimeException | LinkageError e) {
            renderJobs = false;
            LOG.warn("Registro delle fasi: la fase «disegnato» non si può misurare ({})", e.toString());
        }
    }
}

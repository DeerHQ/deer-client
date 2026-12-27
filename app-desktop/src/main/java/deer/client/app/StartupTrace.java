package deer.client.app;

import javafx.application.Platform;
import javafx.scene.Scene;

/**
 * Le fasi dell'avvio, per chi le misura. Con
 * {@code -Ddeerclient.avvio.fasi=true} ogni fase scrive sullo standard
 * output una riga {@code AVVIO <fase> <millisecondi dall'epoca>}: chi lancia
 * il processo toglie l'ora in cui l'ha
 * lanciato, e ha il tempo dalla nascita del processo, JVM compresa. Spento,
 * non scrive e non misura nulla.
 *
 * <p>Le fasi, nell'ordine: {@code main}, {@code toolkit} (JavaFX partito),
 * {@code contesto} (impostazioni, connessioni, plugin), {@code finestra}
 * (la finestra costruita), {@code mostrata}, {@code fotogramma} (il primo
 * disegno, con le schede della sessione ma senza editor),
 * {@code schede} (la scheda scelta ha il suo editor) e
 * {@code ferma} (il thread JavaFX di nuovo libero: il primo tasto non
 * aspetta).
 *
 * <p>Con {@code -Ddeerclient.avvio.esci=true} l'applicazione si chiude da
 * sola dopo l'ultima fase, senza salvare la sessione: le misure ripetute
 * partono sempre dalla stessa cartella.
 */
public final class StartupTrace {
    /** Accende le righe {@code AVVIO}. */
    public static final String PROPERTY = "deerclient.avvio.fasi";
    /** Chiude l'applicazione dopo l'ultima fase. */
    public static final String EXIT = "deerclient.avvio.esci";
    private static final boolean ON = Boolean.getBoolean(PROPERTY);

    private StartupTrace() {}

    /** Vero se le fasi si scrivono. */
    public static boolean on() {
        return ON;
    }

    /** Segna una fase, se le fasi sono accese. Da qualsiasi thread. */
    public static void mark(String phase) {
        if (ON) {
            System.out.println("AVVIO " + phase + " " + System.currentTimeMillis());
            System.out.flush();
        }
    }

    /**
     * Esegue {@code then} dopo il prossimo disegno della scena: un impulso
     * intero, CSS e layout compresi, e poi il thread JavaFX di nuovo libero.
     */
    public static void afterNextFrame(Scene scene, Runnable then) {
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            scene.removePostLayoutPulseListener(listener[0]);
            Platform.runLater(then);
        };
        scene.addPostLayoutPulseListener(listener[0]);
        Platform.requestNextPulse();
    }

    private static boolean drawn;
    private static boolean restored;
    private static boolean closing;

    /**
     * La finestra è mostrata: segna {@code mostrata} e, al primo disegno,
     * {@code fotogramma}. Dal thread JavaFX, prima di ripristinare la sessione.
     */
    static void shown(Scene scene) {
        if (!ON) {
            return;
        }
        mark("mostrata");
        afterNextFrame(scene, () -> {
            mark("fotogramma");
            drawn = true;
            settle(scene);
        });
    }

    /**
     * La scheda scelta della sessione ha il suo editor, o non ce ne sono:
     * segna {@code schede}. Conta solo la prima volta, quella dell'avvio. Dal
     * thread JavaFX.
     */
    static void restored(Scene scene) {
        if (!ON || restored || scene == null) {
            return;
        }
        restored = true;
        mark("schede");
        settle(scene);
    }

    /** Dopo il primo disegno e dopo le schede, ancora un disegno: poi il thread JavaFX è libero. */
    private static void settle(Scene scene) {
        if (drawn && restored && !closing) {
            closing = true;
            afterNextFrame(scene, StartupTrace::finished);
        }
    }

    /** L'ultima fase: se è stato chiesto, l'applicazione esce senza salvare la sessione. */
    public static void finished() {
        mark("ferma");
        if (ON && Boolean.getBoolean(EXIT)) {
            // Non Platform.exit: la chiusura ordinata salverebbe la sessione e cambierebbe la cartella di prova.
            Runtime.getRuntime().halt(0);
        }
    }
}

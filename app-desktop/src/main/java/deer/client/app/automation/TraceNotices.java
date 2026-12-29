package deer.client.app.automation;

import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * Che cosa mostrare dopo i clic sulla «Traccia JDBC». Le richieste
 * riunite in una scrittura sola hanno lo stesso future, e chi ci si aggancia
 * più volte non è chiamato nell'ordine dei clic. Si usa dal thread JavaFX.
 */
final class TraceNotices {
    private CompletableFuture<?> reported;
    private long texts;

    /** Vero solo la prima volta per una scrittura: il suo errore si mostra una volta sola. */
    boolean newWrite(CompletableFuture<?> done) {
        boolean first = done != reported;
        reported = done;
        return first;
    }

    /**
     * Prende il turno per il testo di un clic.
     *
     * @return dice se nel frattempo non è arrivato un clic con un altro testo
     */
    BooleanSupplier nextText() {
        long mine = ++texts;
        return () -> mine == texts;
    }

    /** Invalida un testo in attesa quando la connessione o la spunta cambiano. */
    void forgetText() {
        texts++;
    }
}

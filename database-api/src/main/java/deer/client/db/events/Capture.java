package deer.client.db.events;

import java.util.List;

/**
 * Ciò che si è letto da una destinazione.
 *
 * @param events gli eventi, dal più vecchio
 * @param processed quanti ne ha visti la destinazione, almeno quanti sono in elenco
 * @param dropped quanti il server ha scartato senza registrarli, per quanto ne sa
 * @param truncated vero se l'elenco non ha tutto ciò che la destinazione ha ricevuto
 */
public record Capture(List<CapturedEvent> events, long processed, long dropped, boolean truncated) {
    public static final Capture EMPTY = new Capture(List.of(), 0, 0, false);

    public Capture {
        events = List.copyOf(events);
    }

    /** Vero se i totali sull'elenco non coprono tutto ciò che è successo. */
    public boolean incomplete() {
        return dropped > 0 || truncated || processed > events.size();
    }
}

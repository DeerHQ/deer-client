package deer.client.app.shell;

import java.lang.ref.WeakReference;

/**
 * Quale scheda mostrare quando i file si leggono in sottofondo. Un file
 * lento può arrivare dopo un altro chiesto più tardi, o quando l'utente è già
 * passato a un'altra scheda: la sua scheda si aggiunge lo stesso, ma non
 * toglie dallo schermo quella che si sta usando. Si usa dal thread JavaFX.
 *
 * @param <T> la scheda
 */
public final class OpenTurns<T> {
    /**
     * Un'apertura chiesta.
     *
     * @param from la scheda scelta in quel momento, o {@code null}; chiusa, un disco lento non la tiene
     *     in memoria
     */
    public record Turn<T>(long number, WeakReference<T> from) {}

    private long last;
    /** Le aperture fino a questa non servono più. */
    private long left;

    /** L'utente chiede un file mentre è scelta {@code selected}. */
    public Turn<T> begin(T selected) {
        return new Turn<>(++last, selected == null ? null : new WeakReference<>(selected));
    }

    /** Si cambia workspace: ciò che era stato chiesto in quello di prima non si apre in quello nuovo. */
    public void leave() {
        left = last;
    }

    /** Vero se il file chiesto si apre ancora: non si è cambiato workspace. */
    public boolean wanted(Turn<T> turn) {
        return turn.number() > left;
    }

    /** Vero se il file arrivato va mostrato: è l'ultimo chiesto e nel frattempo non si è cambiata scheda. */
    public boolean shows(Turn<T> turn, T selected) {
        // Senza schede la prima aggiunta è scelta da sé: non è una scelta dell'utente.
        return turn.number() == last && (turn.from() == null || selected != null && turn.from().get() == selected);
    }
}

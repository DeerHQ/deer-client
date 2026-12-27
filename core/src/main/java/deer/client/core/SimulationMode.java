package deer.client.core;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * La modalità «Simulazione» di una connessione: accesa, nessuna
 * istruzione dell'editor arriva al database di quella connessione, e le
 * risposte le dà un mondo simulato locale. Vale per tutte le schede della
 * connessione.
 *
 * <p>Lo stato è uno per processo, per identificatore di profilo, e non si
 * salva: all'avvio la simulazione è sempre spenta e si accende solo per
 * scelta dell'utente. Lo fa rispettare la sessione del database, che con la
 * simulazione accesa rifiuta ogni istruzione sulla connessione dell'editor;
 * l'interfaccia lo mostra e manda le istruzioni al mondo simulato.
 */
public final class SimulationMode {
    private static final Set<String> ON = ConcurrentHashMap.newKeySet();
    private static final List<BiConsumer<String, Boolean>> LISTENERS = new CopyOnWriteArrayList<>();

    private SimulationMode() {}

    /**
     * Un rifiuto dovuto alla simulazione: le eccezioni dei moduli lo
     * implementano, così l'interfaccia le riconosce.
     */
    public interface Refusal {}

    /** Il testo del rifiuto, uguale ovunque. */
    public static final String REFUSAL = "Simulazione attiva: nessuna istruzione arriva al database";

    /** Vero se la simulazione è accesa per il profilo. */
    public static boolean isOn(String profileId) {
        return profileId != null && ON.contains(profileId);
    }

    /** Accende o spegne la simulazione del profilo; avvisa chi ascolta solo se cambia. */
    public static void set(String profileId, boolean on) {
        if (profileId == null) {
            return;
        }
        boolean changed = on ? ON.add(profileId) : ON.remove(profileId);
        if (changed) {
            LISTENERS.forEach(l -> l.accept(profileId, on));
        }
    }

    /** I profili con la simulazione accesa. */
    public static Set<String> active() {
        return Set.copyOf(ON);
    }

    /** Ascolta i cambiamenti: riceve il profilo e il nuovo stato, sul thread di chi cambia. */
    public static void addListener(BiConsumer<String, Boolean> listener) {
        LISTENERS.add(listener);
    }

    /** Toglie un ascoltatore. */
    public static void removeListener(BiConsumer<String, Boolean> listener) {
        LISTENERS.remove(listener);
    }

    /** Per le prove: tutto spento. */
    public static void reset() {
        for (String id : Set.copyOf(ON)) {
            set(id, false);
        }
    }
}

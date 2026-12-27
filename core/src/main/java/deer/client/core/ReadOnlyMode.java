package deer.client.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * L'interruttore globale «Solo lettura»: acceso, nessuna azione che scrive
 * arriva a un database, su tutte le connessioni insieme. Lo fanno rispettare
 * i punti da cui passano le scritture (la sessione del database,
 * l'amministrazione, le attività pianificate e la riga di comando); l'interfaccia lo mostra e avvisa prima, quando può.
 *
 * <p>Lo stato è uno per processo. Con {@link #open(Path)} si legge da
 * {@code read-only.json} nella cartella di configurazione e ogni cambiamento
 * si scrive lì: così vale anche per la riga di comando lanciata dalla stessa
 * cartella e al prossimo avvio. In questo processo il cambiamento vale subito,
 * dalla memoria: chi ha un'interfaccia può scrivere il file fuori dal suo
 * thread, con {@link #open(Path, Saver)}.
 */
public final class ReadOnlyMode {
    private static final Logger LOG = LoggerFactory.getLogger(ReadOnlyMode.class);
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE = "read-only.json";

    /**
     * Ciò che si salva.
     *
     * @param on l'interruttore è acceso
     * @param withPresentation la modalità presentazione accende anche la sola lettura
     */
    public record State(boolean on, boolean withPresentation) {
        public static State defaults() {
            return new State(false, true);
        }
    }

    /**
     * Un rifiuto dovuto all'interruttore: le eccezioni dei moduli lo
     * implementano, così l'interfaccia le riconosce e mostra l'avviso giusto.
     */
    public interface Refusal {
        /** Che cosa è stato fermato, come codice breve: {@code sql}, {@code admin}, {@code script}… */
        String action();
    }

    /** Come si scrive lo stato nel file: subito, o più tardi nell'ordine delle richieste. */
    @FunctionalInterface
    public interface Saver {
        void save(JsonFileStore<State> file, State state) throws IOException;
    }

    private static volatile State state = State.defaults();
    private static volatile JsonFileStore<State> store;
    private static volatile Saver saver = JsonFileStore::write;
    private static final List<Consumer<Boolean>> LISTENERS = new CopyOnWriteArrayList<>();

    private ReadOnlyMode() {}

    /**
     * Legge lo stato salvato nella cartella di configurazione; da qui in poi
     * ogni modifica si scrive lì. Un file illeggibile vale come spento.
     *
     * @return lo stato letto
     */
    public static State open(Path configDir) {
        return open(configDir, JsonFileStore::write);
    }

    /** Come {@link #open(Path)}, con chi scrive il file a ogni modifica. */
    public static synchronized State open(Path configDir, Saver writer) {
        store = new JsonFileStore<>(configDir.resolve(FILE), State.class);
        saver = writer;
        State read;
        try {
            read = store.read().orElse(State.defaults());
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, sola lettura spenta: {}", FILE, e.getMessage());
            read = State.defaults();
        }
        boolean was = state.on();
        state = read;
        if (was != read.on()) {
            fire(read.on());
        }
        return read;
    }

    /** Vero se lo stato in memoria è già quello di questa cartella di configurazione. */
    public static boolean opened(Path configDir) {
        JsonFileStore<State> file = store;
        return file != null && file.file().equals(configDir.resolve(FILE));
    }

    /** Vero se l'interruttore è acceso. */
    public static boolean isOn() {
        return state.on();
    }

    /** Lo stato intero. */
    public static State state() {
        return state;
    }

    /** Accende o spegne l'interruttore, lo salva e avvisa chi ascolta. */
    public static void set(boolean on) {
        State next;
        synchronized (ReadOnlyMode.class) {
            if (state.on() == on) {
                return;
            }
            next = new State(on, state.withPresentation());
            state = next;
            save(next);
        }
        fire(on);
    }

    /** Sceglie se la modalità presentazione accende anche la sola lettura, e lo salva. */
    public static synchronized void setWithPresentation(boolean with) {
        if (state.withPresentation() != with) {
            state = new State(state.on(), with);
            save(state);
        }
    }

    /** Chiama {@code listener} a ogni cambiamento, dal thread di chi cambia. */
    public static void addListener(Consumer<Boolean> listener) {
        LISTENERS.add(listener);
    }

    public static void removeListener(Consumer<Boolean> listener) {
        LISTENERS.remove(listener);
    }

    /** Per le prove: spento, senza file e senza ascoltatori. */
    public static synchronized void reset() {
        state = State.defaults();
        store = null;
        saver = JsonFileStore::write;
        LISTENERS.clear();
    }

    private static void save(State s) {
        JsonFileStore<State> file = store;
        if (file == null) {
            return;
        }
        try {
            saver.save(file, s);
        } catch (IOException e) {
            LOG.warn("{} non scritto: {}", FILE, e.getMessage());
        }
    }

    private static void fire(boolean on) {
        for (Consumer<Boolean> l : LISTENERS) {
            l.accept(on);
        }
    }
}

package deer.client.app.shell;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Gli avvisi e gli errori scritti nel log durante questa sessione, in
 * memoria: li raccoglie {@link ErrorLogAppender}, li mostra
 * {@link ErrorLogWindow}. Si tengono gli ultimi {@link #MAX_EVENTS}. I
 * messaggi del log non contengono mai password né URL con credenziali.
 */
public final class ErrorLog {
    /** Quanti eventi si tengono al massimo. */
    public static final int MAX_EVENTS = 500;
    private static final Deque<Event> EVENTS = new ArrayDeque<>();
    private static final List<Consumer<Event>> LISTENERS = new ArrayList<>();

    private ErrorLog() {}

    /**
     * Un evento del log.
     *
     * @param time quando
     * @param level {@code WARN} o {@code ERROR}
     * @param logger chi l'ha scritto
     * @param thread il thread
     * @param message il messaggio
     * @param details l'eccezione con la sua pila, o vuoto
     */
    public record Event(Instant time, String level, String logger, String thread, String message, String details) {

        /** Il testo completo dell'evento, da copiare. */
        public String text() {
            return time + " " + level + " [" + thread + "] " + logger + " - " + message
                    + (details.isEmpty() ? "" : "\n" + details);
        }

        /** Vero per gli errori, falso per gli avvisi. */
        public boolean error() {
            return "ERROR".equals(level);
        }
    }

    /** Aggiunge un evento; il più vecchio esce se sono troppi. */
    public static void add(Event e) {
        List<Consumer<Event>> copy;
        synchronized (ErrorLog.class) {
            EVENTS.addLast(e);
            while (EVENTS.size() > MAX_EVENTS) {
                EVENTS.removeFirst();
            }
            copy = List.copyOf(LISTENERS);
        }
        copy.forEach(l -> l.accept(e));
    }

    /** Gli eventi, dal più vecchio. */
    public static synchronized List<Event> events() {
        return List.copyOf(EVENTS);
    }

    /** Quanti errori (non avvisi) ci sono. */
    public static synchronized long errorCount() {
        return EVENTS.stream().filter(Event::error).count();
    }

    /** Svuota l'elenco. */
    public static void clear() {
        synchronized (ErrorLog.class) {
            EVENTS.clear();
        }
        List<Consumer<Event>> copy;
        synchronized (ErrorLog.class) {
            copy = List.copyOf(LISTENERS);
        }
        copy.forEach(l -> l.accept(null));
    }

    /** Chiama {@code listener} a ogni evento nuovo, da qualsiasi thread; con {@code null} quando l'elenco si svuota. */
    public static synchronized void addListener(Consumer<Event> listener) {
        LISTENERS.add(listener);
    }

    public static synchronized void removeListener(Consumer<Event> listener) {
        LISTENERS.remove(listener);
    }
}

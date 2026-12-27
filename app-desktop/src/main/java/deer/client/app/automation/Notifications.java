package deer.client.app.automation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Il centro notifiche: gli eventi del lavoro in background (query lunghe
 * finite, attività pianificate, avvisi) restano qui finché l'utente non li
 * cancella, al più {@link #MAX}. Si usa da qualunque thread; chi ascolta
 * viene chiamato sul thread dell'evento.
 */
public final class Notifications {
    /** Eventi tenuti. */
    public static final int MAX = 200;

    /** La gravità. */
    public enum Level {
        INFO, OK, WARNING, ERROR
    }

    /**
     * Un evento.
     *
     * @param at quando
     * @param level la gravità
     * @param title la prima riga
     * @param text il resto
     */
    public record Entry(Instant at, Level level, String title, String text) {}

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static int unread;

    private Notifications() {}

    /** Registra un evento. */
    public static void add(Level level, String title, String text) {
        synchronized (ENTRIES) {
            ENTRIES.addFirst(new Entry(Instant.now(), level, title == null ? "" : title, text == null ? "" : text));
            while (ENTRIES.size() > MAX) {
                ENTRIES.removeLast();
            }
            unread++;
        }
        LISTENERS.forEach(Runnable::run);
    }

    /**
     * Registra un evento e lo mostra per qualche secondo in basso a destra.
     */
    public static void notify(Level level, String title, String text) {
        add(level, title, text);
        deer.client.app.Fx.later(() -> deer.client.app.editor.Toast.popup(title, text));
    }

    /** Gli eventi, dal più recente. */
    public static List<Entry> all() {
        synchronized (ENTRIES) {
            return List.copyOf(ENTRIES);
        }
    }

    /** Quanti eventi non sono ancora stati visti. */
    public static int unread() {
        synchronized (ENTRIES) {
            return unread;
        }
    }

    /** Segna tutto come visto. */
    public static void markRead() {
        synchronized (ENTRIES) {
            unread = 0;
        }
        LISTENERS.forEach(Runnable::run);
    }

    /** Cancella tutto. */
    public static void clear() {
        synchronized (ENTRIES) {
            ENTRIES.clear();
            unread = 0;
        }
        LISTENERS.forEach(Runnable::run);
    }

    /** Chiamato a ogni cambiamento. */
    public static void addListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    /** Toglie un ascoltatore: una finestra chiusa non resta in elenco. */
    public static void removeListener(Runnable listener) {
        LISTENERS.remove(listener);
    }
}

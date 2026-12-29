package deer.client.app.automation;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il centro notifiche: gli eventi del lavoro in background (query lunghe
 * finite, attività pianificate, avvisi) restano qui finché l'utente non li
 * cancella, al più {@link #MAX}. Si usa da qualunque thread; chi ascolta
 * viene chiamato sul thread dell'evento.
 */
public final class Notifications {
    private static final Logger LOG = LoggerFactory.getLogger(Notifications.class);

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

    private record Snapshot(List<Entry> entries, int unread) {
        private Snapshot {
            entries = List.copyOf(entries);
        }
    }

    private record Storage(JsonFileStore<Snapshot> file, WriteBehind writes) {}

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static int unread;
    private static Storage storage;

    private Notifications() {}

    /** Rilegge il centro prima di costruire la finestra, fuori dal thread JavaFX. */
    public static void restore(Path data, WriteBehind writes, boolean ownsSession) {
        var file = new JsonFileStore<>(data.resolve("notifications.json"), Snapshot.class);
        Snapshot state = new Snapshot(List.of(), 0);
        try {
            state = file.read().orElse(state);
        } catch (IOException | RuntimeException e) {
            LOG.warn("Lettura del centro notifiche non riuscita: {}", e.getMessage());
        }
        synchronized (ENTRIES) {
            ENTRIES.clear();
            ENTRIES.addAll(state.entries().subList(0, Math.min(MAX, state.entries().size())));
            unread = Math.clamp(state.unread(), 0, ENTRIES.size());
            // Una seconda istanza non sostituisce la cronologia della prima.
            storage = ownsSession ? new Storage(file, writes) : null;
        }
    }

    /** Scollega il file prima di aspettare tutte le scritture dell'applicazione. */
    public static void stopSaving(WriteBehind writes) {
        synchronized (ENTRIES) {
            if (storage != null && storage.writes() == writes) {
                storage = null;
            }
        }
    }

    /** Chiede la scrittura dello stato intero, nello stesso ordine delle modifiche in memoria. */
    private static void save() {
        Storage target = storage;
        if (target != null) {
            target.writes().save(target.file().file(), new Snapshot(ENTRIES, unread), state -> {
                target.file().write(state);
                return true;
            }).exceptionally(e -> {
                LOG.warn("Scrittura del centro notifiche non riuscita: {}", e.getMessage());
                return null;
            });
        }
    }

    /** Registra un evento. */
    public static void add(Level level, String title, String text) {
        synchronized (ENTRIES) {
            ENTRIES.addFirst(new Entry(Instant.now(), level, title == null ? "" : title, text == null ? "" : text));
            while (ENTRIES.size() > MAX) {
                ENTRIES.removeLast();
            }
            unread = Math.min(unread + 1, ENTRIES.size());
            save();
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
            if (unread != 0) {
                unread = 0;
                save();
            }
        }
        LISTENERS.forEach(Runnable::run);
    }

    /** Cancella tutto. */
    public static void clear() {
        synchronized (ENTRIES) {
            if (!ENTRIES.isEmpty()) {
                ENTRIES.clear();
                unread = 0;
                save();
            }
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

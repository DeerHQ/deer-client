package deer.client.app.admin;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Le note sui piani fissati: perché, con quali misure e quando ricontrollare.
 * Stanno in {@code plan-notes.json} nella cartella dati. Legge e scrive su
 * disco: non si chiama dal thread JavaFX.
 */
public final class PlanNotes {
    /** La nota di un piano di una connessione. */
    public record Note(String connectionId, String queryId, String planId, String reason, String measures,
            LocalDate created, LocalDate review, String query) {
        /** Vero se è arrivata la data in cui ricontrollare il piano. */
        public boolean due(LocalDate today) {
            return review != null && !review.isAfter(today);
        }

        boolean about(String connection, String q, String p) {
            return connectionId.equals(connection) && queryId.equals(q) && planId.equals(p);
        }
    }

    /** Il contenuto del file. */
    public record Book(List<Note> notes) {
        /** Un file senza note è un elenco vuoto. */
        public Book {
            notes = notes == null ? List.of() : List.copyOf(notes);
        }
    }

    private static final Object LOCK = new Object();

    private final JsonFileStore<Book> file;

    /** @param data la cartella dati */
    public PlanNotes(Path data) {
        this.file = new JsonFileStore<>(data.resolve("plan-notes.json"), Book.class);
    }

    public List<Note> all() {
        synchronized (LOCK) {
            try {
                return file.read().map(Book::notes).orElse(List.of());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    public Optional<Note> find(String connection, String queryId, String planId) {
        return all().stream().filter(n -> n.about(connection, queryId, planId)).findFirst();
    }

    /** Le note da ricontrollare a quella data, di ogni connessione. */
    public List<Note> due(LocalDate today) {
        return all().stream().filter(n -> n.due(today)).toList();
    }

    /** Scrive la nota, al posto di quella dello stesso piano. */
    public void save(Note note) {
        change(note.connectionId(), note.queryId(), note.planId(), note);
    }

    public void remove(String connection, String queryId, String planId) {
        change(connection, queryId, planId, null);
    }

    private void change(String connection, String queryId, String planId, Note added) {
        synchronized (LOCK) {
            List<Note> notes = new ArrayList<>(all());
            boolean changed = notes.removeIf(n -> n.about(connection, queryId, planId));
            if (added != null) {
                notes.add(added);
            }
            if (changed || added != null) {
                try {
                    file.write(new Book(notes));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }
}

package deer.client.analysis.composite;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Le attività composte, in {@code composite-tasks.json} nella cartella di configurazione. */
public final class CompositeStore {
    /** Versione del formato del file. */
    public static final int FORMAT = 1;

    /** Il contenuto del file. */
    public record Document(int format, List<CompositeTask> tasks) {}

    private final JsonFileStore<Document> file;

    public CompositeStore(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("composite-tasks.json"), Document.class);
    }

    /** Le attività, in ordine di nome. */
    public synchronized List<CompositeTask> all() throws IOException {
        Optional<Document> doc = file.read();
        if (doc.isEmpty() || doc.get().tasks() == null) {
            return List.of();
        }
        if (doc.get().format() > FORMAT) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, "composite-tasks.json"));
        }
        return doc.get().tasks().stream().sorted(Comparator.comparing(CompositeTask::name,
                String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** L'attività con quel nome. */
    public Optional<CompositeTask> byName(String name) throws IOException {
        return all().stream().filter(t -> t.name().equals(name)).findFirst();
    }

    /** Aggiunge o sostituisce l'attività con lo stesso nome. */
    public synchronized void save(CompositeTask task) throws IOException {
        List<CompositeTask> next = new ArrayList<>(all());
        next.removeIf(t -> t.name().equals(task.name()));
        next.add(task);
        file.write(new Document(FORMAT, next));
    }

    /**
     * Salva un'attività nuova, o una modificata al posto di quella che si chiamava {@code previous}, con una
     * scrittura sola: una rinomina interrotta non perde l'attività.
     *
     * @param previous il nome di prima, o {@code null} per un'attività nuova
     * @throws ExplainedIOException se il nome è di un'altra attività: nel file non cambia niente
     */
    public synchronized void save(String previous, CompositeTask task) throws IOException {
        List<CompositeTask> next = new ArrayList<>(all());
        next.removeIf(t -> t.name().equals(previous));
        if (next.stream().anyMatch(t -> t.name().equals(task.name()))) {
            throw new ExplainedIOException(Explanation.of(CompositeProblem.NAME_TAKEN, task.name()));
        }
        next.add(task);
        file.write(new Document(FORMAT, next));
    }

    /** Elimina l'attività con quel nome. */
    public synchronized void delete(String name) throws IOException {
        List<CompositeTask> next = new ArrayList<>(all());
        next.removeIf(t -> t.name().equals(name));
        file.write(new Document(FORMAT, next));
    }
}

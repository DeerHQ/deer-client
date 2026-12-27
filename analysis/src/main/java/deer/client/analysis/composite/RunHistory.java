package deer.client.analysis.composite;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * La storia delle esecuzioni delle attività, in {@code task-runs.json}
 * nella cartella dati: le più recenti, fino a {@link #KEEP}.
 */
public final class RunHistory {
    /** Esecuzioni tenute. */
    public static final int KEEP = 300;

    /** Il contenuto del file. */
    public record Document(int format, List<RunRecord> runs) {}

    private final JsonFileStore<Document> file;

    public RunHistory(Path dataDir) {
        this.file = new JsonFileStore<>(dataDir.resolve("task-runs.json"), Document.class);
    }

    /** Le esecuzioni, dalla più recente. */
    public synchronized List<RunRecord> all() throws IOException {
        Optional<Document> doc = file.read();
        if (doc.isEmpty() || doc.get().runs() == null) {
            return List.of();
        }
        return doc.get().runs().stream().sorted(Comparator.comparingLong(RunRecord::startedMillis).reversed())
                .toList();
    }

    /** Aggiunge o aggiorna un'esecuzione (stesso id), togliendo le più vecchie. */
    public synchronized void save(RunRecord run) throws IOException {
        List<RunRecord> next = new ArrayList<>(all());
        next.removeIf(r -> r.id().equals(run.id()));
        next.addFirst(run);
        next.sort(Comparator.comparingLong(RunRecord::startedMillis).reversed());
        file.write(new Document(1, next.size() > KEEP ? List.copyOf(next.subList(0, KEEP)) : next));
    }
}

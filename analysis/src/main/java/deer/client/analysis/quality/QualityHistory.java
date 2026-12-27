package deer.client.analysis.quality;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * La storia dei controlli di qualità, in {@code quality-runs.json} nella
 * cartella dati: le esecuzioni più recenti, fino a {@link #KEEP}. È locale:
 * non sta accanto alle regole e non si condivide.
 */
public final class QualityHistory {
    /** Esecuzioni tenute. */
    public static final int KEEP = 300;

    /** Il contenuto del file. */
    public record Document(int format, List<QualityRun> runs) {}

    private final JsonFileStore<Document> file;

    public QualityHistory(Path dataDir) {
        this.file = new JsonFileStore<>(dataDir.resolve("quality-runs.json"), Document.class);
    }

    /** Le esecuzioni, dalla più recente. */
    public synchronized List<QualityRun> all() throws IOException {
        Optional<Document> doc = file.read();
        if (doc.isEmpty() || doc.get().runs() == null) {
            return List.of();
        }
        return doc.get().runs().stream().sorted(Comparator.comparingLong(QualityRun::startedMillis).reversed())
                .toList();
    }

    /** L'ultima esecuzione di un insieme. */
    public synchronized Optional<QualityRun> last(String ruleSet) throws IOException {
        return all().stream().filter(r -> r.ruleSet().equals(ruleSet)).findFirst();
    }

    /** Aggiunge un'esecuzione, togliendo le più vecchie. */
    public synchronized void save(QualityRun run) throws IOException {
        List<QualityRun> next = new ArrayList<>(all());
        next.removeIf(r -> r.id().equals(run.id()));
        next.addFirst(run);
        next.sort(Comparator.comparingLong(QualityRun::startedMillis).reversed());
        file.write(new Document(1, next.size() > KEEP ? List.copyOf(next.subList(0, KEEP)) : next));
    }
}

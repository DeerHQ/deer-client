package deer.client.analysis.schedule;

import deer.client.core.Explained;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Le attività pianificate, in {@code schedules.json} nella cartella di configurazione. Mai segreti. */
public final class ScheduleStore {
    /** Versione del formato del file. */
    public static final int FORMAT = 1;

    /** Il contenuto del file. */
    public record Document(int format, List<ScheduledJob> jobs) {}

    private final JsonFileStore<Document> file;
    private final Clock clock;

    public ScheduleStore(Path configDir) {
        this(configDir, Clock.systemUTC());
    }

    /** Con l'orologio che dice quando una pianificazione si riattiva o cambia orario. */
    ScheduleStore(Path configDir, Clock clock) {
        this.clock = clock;
        this.file = new JsonFileStore<>(configDir.resolve("schedules.json"), Document.class);
    }

    /** Le attività pianificate, in ordine di nome dell'attività. */
    public synchronized List<ScheduledJob> all() throws IOException {
        Optional<Document> doc = read();
        if (doc.isEmpty() || doc.get().jobs() == null) {
            return List.of();
        }
        if (doc.get().format() > FORMAT) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NEWER_VERSION, "schedules.json"));
        }
        return doc.get().jobs().stream().sorted(Comparator.comparing(ScheduledJob::targetName,
                String.CASE_INSENSITIVE_ORDER)).toList();
    }

    /** Legge il file: di una pianificazione che non va bene dice il motivo, non l'errore della libreria JSON. */
    private Optional<Document> read() throws IOException {
        try {
            return file.read();
        } catch (IOException e) {
            if (Explanation.detail(e) instanceof Explanation reason) {
                throw new ExplainedIOException(Explanation.of(FileProblem.IN_FILE, "schedules.json", reason), e);
            }
            throw e;
        }
    }

    /**
     * Aggiunge o sostituisce il job con lo stesso id. L'ultimo avvio registrato
     * non torna indietro: chi salva può averlo letto prima che il job partisse.
     * Se si riattiva o cambia orario le scadenze si contano da adesso, come
     * nell'anteprima: quella passata mentre era spento non si recupera.
     */
    public synchronized void save(ScheduledJob job) throws IOException {
        List<ScheduledJob> next = new ArrayList<>(all());
        Optional<ScheduledJob> old = next.stream().filter(j -> j.id().equals(job.id())).findFirst();
        boolean fromNow = old.filter(job::restartsSchedule).isPresent();
        ScheduledJob dated = fromNow ? job.withCreated(clock.millis()) : job;
        long ran = next.stream().filter(j -> j.id().equals(job.id())).mapToLong(ScheduledJob::lastRunMillis).max()
                .orElse(0);
        next.removeIf(j -> j.id().equals(job.id()));
        next.add(ran > dated.lastRunMillis() ? dated.withLastRun(ran) : dated);
        file.write(new Document(FORMAT, next));
    }

    /**
     * Registra l'avvio sul job com'è adesso nel file: una modifica fatta nel
     * frattempo resta, e un job tolto non torna.
     */
    public synchronized void started(String id, long millis) throws IOException {
        List<ScheduledJob> next = new ArrayList<>(all());
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(id)) {
                next.set(i, next.get(i).withLastRun(millis));
                file.write(new Document(FORMAT, next));
                return;
            }
        }
    }

    /** Toglie il job con quell'id. */
    public synchronized void delete(String id) throws IOException {
        List<ScheduledJob> next = new ArrayList<>(all());
        next.removeIf(j -> j.id().equals(id));
        file.write(new Document(FORMAT, next));
    }
}

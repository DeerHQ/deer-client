package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Le attività salvate: un export di tabelle o una copia tra database,
 * con un nome, da rieseguire quando serve. Stanno in {@code tasks.json}
 * nella cartella di configurazione, senza password: le connessioni si
 * nominano per id.
 */
public final class SavedTasks {
    /** Versione del formato del file. */
    public static final int FORMAT = 2;

    /** Che cosa fa un'attività. */
    public enum Kind {
        /** Export di tabelle in una cartella, un file per tabella. */
        EXPORT,
        /** Copia di tabelle verso un'altra connessione. */
        COPY,
        /** Backup fatto dal server: si rivede e si conferma nella sua finestra. */
        BACKUP
    }

    /**
     * Una tabella, senza dipendere dal nodo del navigator.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null}
     * @param name nome
     */
    public record TableRef(String catalog, String schema, String name) {
        public TableRef {
            Objects.requireNonNull(name, "name");
        }

        /** Dal nodo del navigator. */
        public static TableRef of(MetaNode node) {
            return new TableRef(node.catalog(), node.schema(), node.name());
        }

        /** Il nodo di tabella. */
        public MetaNode node() {
            return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
        }
    }

    /**
     * Le scelte di un backup del server, senza segreti: {@code credential} è il nome di una
     * credenziale che sta nel server.
     */
    public record BackupChoices(String database, String type, String part, String folder, String credential,
            boolean copyOnly, boolean compression, boolean checksum, String certificate, boolean verify) {}

    /**
     * Un'attività.
     *
     * @param name nome scelto dall'utente, unico
     * @param kind export o copia
     * @param sourceProfileId connessione d'origine
     * @param tables tabelle d'origine
     * @param format formato dell'export ({@link ExportFormat#name()}), vuoto per la copia
     * @param folder cartella assoluta dell'export, vuota per la copia
     * @param targetProfileId connessione di destinazione della copia, vuota per l'export
     * @param targetCatalog catalogo di destinazione, vuoto se non serve
     * @param targetSchema schema di destinazione, vuoto se non serve
     * @param createMissing vero per creare le tabelle che mancano nella destinazione
     * @param batchSize righe per blocco della copia
     */
    public record Task(String name, Kind kind, String sourceProfileId, List<TableRef> tables, String format,
            String folder, String targetProfileId, String targetCatalog, String targetSchema, boolean createMissing,
            int batchSize, BackupChoices backup) {
        public Task(String name, Kind kind, String sourceProfileId, List<TableRef> tables, String format,
                String folder, String targetProfileId, String targetCatalog, String targetSchema,
                boolean createMissing, int batchSize) {
            this(name, kind, sourceProfileId, tables, format, folder, targetProfileId, targetCatalog, targetSchema,
                    createMissing, batchSize, null);
        }

        public Task {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(sourceProfileId, "sourceProfileId");
            tables = tables == null ? List.of() : List.copyOf(tables);
            format = format == null ? "" : format;
            folder = folder == null ? "" : folder;
            targetProfileId = targetProfileId == null ? "" : targetProfileId;
            targetCatalog = targetCatalog == null ? "" : targetCatalog;
            targetSchema = targetSchema == null ? "" : targetSchema;
            batchSize = batchSize <= 0 ? 500 : batchSize;
        }

        /** La cartella salvata, indipendente da dove parte il processo che esegue l'attività. */
        public Path exportFolder() throws IOException {
            Path path = Path.of(folder);
            if (!path.isAbsolute()) {
                throw new IOException(I18n.t("tasks.relativeFolder", name));
            }
            return path;
        }
    }

    /** Il contenuto del file. */
    public record Document(int format, List<Task> tasks) {}

    private final JsonFileStore<Document> file;

    public SavedTasks(Path configDir) {
        this.file = new JsonFileStore<>(configDir.resolve("tasks.json"), Document.class);
    }

    /** Come {@link #all}, fuori dal thread che chiede e dopo le modifiche già chieste. */
    public CompletableFuture<List<Task>> allLater(WriteBehind writes) {
        return FileTurns.submit(writes, file.file(), this::all);
    }

    /** Come {@link #save}, fuori dal thread che chiede e nell'ordine delle richieste. */
    public CompletableFuture<Void> saveLater(WriteBehind writes, Task task) {
        return FileTurns.submit(writes, file.file(), () -> {
            save(task);
            return null;
        });
    }

    /** Come {@link #add}, fuori dal thread che chiede e nell'ordine delle richieste. */
    public CompletableFuture<Boolean> addLater(WriteBehind writes, Task task) {
        return FileTurns.submit(writes, file.file(), () -> add(task));
    }

    /** Come {@link #delete}, fuori dal thread che chiede e nell'ordine delle richieste. */
    public CompletableFuture<Boolean> deleteLater(WriteBehind writes, Task task) {
        return FileTurns.submit(writes, file.file(), () -> delete(task));
    }

    /** Le attività, in ordine di nome. */
    public List<Task> all() throws IOException {
        Optional<Document> doc = file.read();
        if (doc.isEmpty() || doc.get().tasks() == null) {
            return List.of();
        }
        if (doc.get().format() > FORMAT) {
            throw new IOException(I18n.t("tasks.newerFile"));
        }
        return doc.get().tasks().stream().sorted(java.util.Comparator.comparing(Task::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /**
     * Aggiunge l'attività, solo se il nome è libero.
     *
     * @return falso se un'altra definizione ha già quel nome, e il file non cambia
     */
    public synchronized boolean add(Task task) throws IOException {
        Optional<Task> old = all().stream().filter(t -> t.name().equals(task.name())).findFirst();
        if (old.isEmpty()) {
            save(task);
        }
        return old.isEmpty() || old.get().equals(task);
    }

    /** Aggiunge o sostituisce l'attività con lo stesso nome. */
    public synchronized void save(Task task) throws IOException {
        List<Task> next = new ArrayList<>(all());
        next.removeIf(t -> t.name().equals(task.name()));
        next.add(task);
        file.write(new Document(format(next), next));
    }

    /**
     * Elimina l'attività, solo se è ancora definita così: una sostituita nel
     * frattempo con lo stesso nome resta.
     *
     * @return falso se non c'era più quella definizione, e il file non cambia
     */
    public synchronized boolean delete(Task task) throws IOException {
        List<Task> next = new ArrayList<>(all());
        if (!next.remove(task)) {
            return false;
        }
        file.write(new Document(format(next), next));
        return true;
    }

    /** Il formato più vecchio che sa leggere queste attività. */
    private static int format(List<Task> tasks) {
        return tasks.stream().anyMatch(t -> t.kind() == Kind.BACKUP) ? FORMAT : 1;
    }

    /**
     * Esegue un'attività con le sessioni già aperte.
     *
     * @param target la sessione di destinazione per la copia, {@code null} per l'export
     * @param progress riceve la tabella che comincia
     * @return un riassunto da mostrare
     */
    public static CompletableFuture<String> run(Task task, DatabaseSession source, DatabaseSession target,
            TransferJobs jobs, ExecutionOptions exec, Consumer<String> progress) {
        List<MetaNode> tables = task.tables().stream().map(TableRef::node).toList();
        return switch (task.kind()) {
            case EXPORT -> {
                try {
                    yield jobs.exportTables(source, tables, ExportFormat.valueOf(task.format()), task.exportFolder(),
                            ExportOptions.defaults(), exec, progress)
                            .thenApply(files -> I18n.t("tasks.summary.export", String.valueOf(files.size()),
                                    String.valueOf(jobs.rows())));
                } catch (IOException e) {
                    yield CompletableFuture.failedFuture(e);
                }
            }
            case BACKUP -> CompletableFuture.failedFuture(
                    new IOException(I18n.t("tasks.backupInteractive", task.name())));
            case COPY -> jobs.copyTables(source, Objects.requireNonNull(target, "target"), tables,
                    task.targetCatalog(), task.targetSchema(), task.createMissing(), task.batchSize(), exec, progress)
                    .thenApply(done -> I18n.t("tasks.summary.copy", String.valueOf(done.size()),
                            String.valueOf(jobs.rows())));
        };
    }
}

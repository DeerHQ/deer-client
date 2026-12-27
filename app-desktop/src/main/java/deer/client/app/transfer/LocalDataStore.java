package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Che cosa c'è dietro le connessioni del motore locale create da
 * Deer Client, in {@code local-data.json} nella configurazione: i file di dati
 * aperti come tabelle e, per ogni query federata, le connessioni d'origine
 * e le copie locali con l'ora in cui sono state prese. Nessuna password:
 * solo identificatori di profilo, percorsi e query.
 *
 * <p>Il thread JavaFX non legge e non scrive il file: usa ciò che è
 * già in memoria, e la coda del file in {@code WriteBehind}.
 *
 * @param dataFiles le connessioni di file di dati
 * @param federations le query federate
 */
public record LocalDataStore(List<DataFiles> dataFiles, List<Federation> federations) {

    /** Mai {@code null}. */
    public LocalDataStore {
        dataFiles = dataFiles == null ? List.of() : List.copyOf(dataFiles);
        federations = federations == null ? List.of() : List.copyOf(federations);
    }

    /**
     * I file di dati di una connessione.
     *
     * @param profileId il profilo del motore
     * @param files i file aperti, con il percorso assoluto
     * @param folder la cartella aperta, vuota se si sono scelti dei file
     */
    public record DataFiles(String profileId, List<String> files, String folder) {
        /** Mai {@code null}. */
        public DataFiles {
            files = files == null ? List.of() : List.copyOf(files);
            folder = folder == null ? "" : folder;
        }
    }

    /**
     * Una query federata.
     *
     * @param profileId il profilo del motore
     * @param sources i profili delle connessioni d'origine
     * @param copies le copie locali prese
     */
    public record Federation(String profileId, List<String> sources, List<Copy> copies) {
        /** Mai {@code null}. */
        public Federation {
            sources = sources == null ? List.of() : List.copyOf(sources);
            copies = copies == null ? List.of() : List.copyOf(copies);
        }

        /** La federazione con una copia in più, o con la copia della stessa tabella sostituita. */
        public Federation withCopy(Copy copy) {
            List<Copy> next = new ArrayList<>(copies.stream().filter(c -> !(c.schema().equalsIgnoreCase(copy.schema())
                    && c.table().equalsIgnoreCase(copy.table()))).toList());
            next.add(copy);
            List<String> src = new ArrayList<>(sources);
            if (!src.contains(copy.sourceProfileId())) {
                src.add(copy.sourceProfileId());
            }
            return new Federation(profileId, src, next);
        }
    }

    /**
     * Una copia locale di una tabella o di una query di un'altra connessione.
     *
     * @param schema lo schema nel motore, il nome della connessione d'origine
     * @param table la tabella nel motore
     * @param sourceProfileId il profilo d'origine
     * @param sql la query letta dall'origine
     * @param rowLimit il massimo di righe, 0 per tutte
     * @param takenAt quando è stata presa, ISO 8601 locale
     * @param rows le righe copiate
     */
    public record Copy(String schema, String table, String sourceProfileId, String sql, int rowLimit, String takenAt,
            long rows) {}

    /** L'ultimo contenuto letto o scritto di ogni file: chi disegna un menu lo legge senza lucchetti. */
    private static final Map<Path, LocalDataStore> KNOWN = new ConcurrentHashMap<>();
    /** La lettura in coda di ogni file, se dopo non è stata chiesta una modifica. */
    private static final Map<Path, CompletableFuture<LocalDataStore>> READING = new HashMap<>();

    /** Il file nella cartella di configurazione. */
    static Path path(AppContext app) {
        return app.platform().directories().config().resolve("local-data.json");
    }

    private static JsonFileStore<LocalDataStore> store(Path file) {
        return new JsonFileStore<>(file, LocalDataStore.class);
    }

    /** Legge il file; vuoto se manca. Non sul thread JavaFX: {@link #known} e {@link #loading}. */
    public static LocalDataStore load(AppContext app) {
        return load(path(app));
    }

    static synchronized LocalDataStore load(Path file) {
        try {
            LocalDataStore read = read(file);
            KNOWN.put(file, read);
            return read;
        } catch (IOException e) {
            KNOWN.remove(file);
            return new LocalDataStore(List.of(), List.of());
        }
    }

    /** Il file, vuoto se manca; se c'è e non si legge, l'errore. */
    private static LocalDataStore read(Path file) throws IOException {
        return store(file).read().orElse(new LocalDataStore(List.of(), List.of()));
    }

    /** Ciò che si sa già del file, senza toccare il disco né aspettare chi lo sta usando. */
    static Optional<LocalDataStore> known(Path file) {
        return Optional.ofNullable(KNOWN.get(file));
    }

    /**
     * Legge il file nella sua coda, dopo le modifiche chieste prima. Finché
     * aspetta, le richieste si uniscono: un file lento non accumula letture.
     */
    static CompletableFuture<LocalDataStore> loading(WriteBehind writes, Path file) {
        synchronized (READING) {
            CompletableFuture<LocalDataStore> waiting = READING.get(file);
            if (waiting == null || waiting.isDone()) {
                waiting = FileTurns.submit(writes, file, () -> load(file));
                READING.put(file, waiting);
            }
            return waiting;
        }
    }

    /**
     * Un passo che cambia il file, nella sua coda: l'ordine è quello delle
     * richieste, e l'app alla chiusura lo aspetta.
     */
    static <T> CompletableFuture<T> changing(WriteBehind writes, Path file, FileTurns.Step<T> step) {
        synchronized (READING) {
            READING.remove(file);
            return FileTurns.submit(writes, file, step);
        }
    }

    /**
     * Cambia il file: legge, applica, scrive. Un file che c'è e non si legge
     * resta com'è: partire da vuoto lo cancellerebbe. Non sul thread JavaFX.
     */
    public static LocalDataStore update(AppContext app, UnaryOperator<LocalDataStore> change) throws IOException {
        return update(path(app), change);
    }

    static synchronized LocalDataStore update(Path file, UnaryOperator<LocalDataStore> change) throws IOException {
        LocalDataStore next = change.apply(read(file));
        store(file).write(next);
        KNOWN.put(file, next);
        return next;
    }

    /** Salva il profilo di una query federata e la ricorda con le sue origini. */
    static void addFederation(ConnectionStore connections, Path file, ConnectionProfile profile,
            List<String> sources) throws IOException {
        addRemembered(connections, file, profile,
                s -> s.with(new Federation(profile.id(), sources, List.of())));
    }

    /**
     * Salva il profilo di una connessione nuova e la ricorda nel file. Se il
     * file non si legge o non si scrive, il profilo appena salvato si toglie:
     * non resta una connessione che non sa che cosa ha dietro.
     */
    static void addRemembered(ConnectionStore connections, Path file, ConnectionProfile profile,
            UnaryOperator<LocalDataStore> change) throws IOException {
        connections.save(profile);
        try {
            update(file, change);
        } catch (IOException | RuntimeException e) {
            try {
                connections.delete(profile.id());
            } catch (IOException | RuntimeException again) {
                e.addSuppressed(again);
            }
            throw e;
        }
    }

    /** La federazione del profilo, se è una query federata. */
    public Optional<Federation> federation(String profileId) {
        return federations.stream().filter(f -> f.profileId().equals(profileId)).findFirst();
    }

    /** I file di dati del profilo, se è una connessione di file di dati. */
    public Optional<DataFiles> dataFiles(String profileId) {
        return dataFiles.stream().filter(f -> f.profileId().equals(profileId)).findFirst();
    }

    /** Con la federazione aggiunta o sostituita. */
    public LocalDataStore with(Federation f) {
        List<Federation> next = new ArrayList<>(federations.stream().filter(x -> !x.profileId().equals(
                f.profileId())).toList());
        next.add(f);
        return new LocalDataStore(dataFiles, next);
    }

    /** Con i file di dati aggiunti o sostituiti. */
    public LocalDataStore with(DataFiles d) {
        List<DataFiles> next = new ArrayList<>(dataFiles.stream().filter(x -> !x.profileId().equals(
                d.profileId())).toList());
        next.add(d);
        return new LocalDataStore(next, federations);
    }
}

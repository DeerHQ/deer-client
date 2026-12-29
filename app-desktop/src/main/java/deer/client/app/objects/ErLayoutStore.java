package deer.client.app.objects;

import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.app.widgets.ErNotation;
import deer.client.app.widgets.ErNote;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le disposizioni dei diagrammi ER sistemate a mano, in
 * {@code er-layouts.json} nella cartella di configurazione: per ogni schema
 * di ogni connessione la notazione, le posizioni delle tabelle spostate e le
 * note. Un diagramma senza disposizione salvata usa quella automatica.
 *
 * <p>Il thread JavaFX legge il file con {@link #loading} e salva con
 * {@link #saveLater}; leggere una disposizione non aspetta chi scrive.
 */
public final class ErLayoutStore {
    private static final Logger LOG = LoggerFactory.getLogger(ErLayoutStore.class);
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE_NAME = "er-layouts.json";

    /**
     * Una posizione: l'angolo in alto a sinistra di una tabella.
     *
     * @param x ascissa nel sistema del diagramma
     * @param y ordinata nel sistema del diagramma
     */
    public record Point(double x, double y) {}

    /**
     * La disposizione di un diagramma.
     *
     * @param tables le posizioni per id della tabella ({@code schema.nome})
     * @param notes le note
     * @param notation la notazione delle relazioni
     */
    public record Layout(Map<String, Point> tables, List<ErNote> notes, ErNotation notation) {
        /** Una disposizione con la notazione predefinita. */
        public Layout(Map<String, Point> tables, List<ErNote> notes) {
            this(tables, notes, ErNotation.CROWS_FOOT);
        }

        /** Copia le collezioni e usa Crow's foot per i file senza notazione. */
        public Layout {
            tables = tables == null ? Map.of() : Map.copyOf(tables);
            notes = notes == null ? List.of() : List.copyOf(notes);
            notation = notation == null ? ErNotation.CROWS_FOOT : notation;
        }

        /** Vero se non c'è nulla da ricordare. */
        public boolean isEmpty() {
            return tables.isEmpty() && notes.isEmpty() && notation == ErNotation.CROWS_FOOT;
        }
    }

    /**
     * Il contenuto del file.
     *
     * @param layouts le disposizioni per chiave del diagramma
     */
    public record Data(Map<String, Layout> layouts) {
        /** Copia la mappa; quella mancante diventa vuota. */
        public Data {
            layouts = layouts == null ? Map.of() : Map.copyOf(layouts);
        }
    }

    private final JsonFileStore<Data> file;
    private static final Map<Path, ErLayoutStore> OPEN = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Il file della cartella di configurazione, letto una volta sola: chi lo
     * apre più volte riceve lo stesso oggetto, così due finestre non si
     * sovrascrivono a vicenda.
     */
    public static ErLayoutStore open(Path configDirectory) {
        return OPEN.computeIfAbsent(configDirectory.resolve(FILE_NAME).toAbsolutePath().normalize(), ErLayoutStore::new);
    }

    private final Map<String, Layout> layouts = new LinkedHashMap<>();
    /** Chi scrive il file: non è il lucchetto di chi legge dalla memoria. */
    private final Object writing = new Object();

    /** Come {@link #open}, fuori dal thread che chiede: subito se il file è già letto. */
    public static CompletableFuture<ErLayoutStore> loading(WriteBehind writes, Path configDirectory) {
        Path file = configDirectory.resolve(FILE_NAME).toAbsolutePath().normalize();
        ErLayoutStore read = OPEN.get(file);
        return read != null ? CompletableFuture.completedFuture(read)
                : FileTurns.submit(writes, file, () -> open(configDirectory));
    }

    /** Legge il file, se c'è; un file illeggibile vale come vuoto. */
    public ErLayoutStore(Path file) {
        this.file = new JsonFileStore<>(file, Data.class);
        try {
            this.file.read().ifPresent(d -> layouts.putAll(d.layouts()));
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, i diagrammi ripartono dalla disposizione automatica: {}", file, e.getMessage());
        }
    }

    /**
     * La chiave del diagramma di uno schema di una connessione.
     *
     * @param catalog catalogo, anche {@code null}
     * @param schema schema, anche {@code null}
     */
    public static String key(String profileId, String catalog, String schema) {
        return profileId + "|" + (catalog == null ? "" : catalog) + "|" + (schema == null ? "" : schema);
    }

    /** La disposizione salvata, se c'è. */
    public synchronized Optional<Layout> layout(String key) {
        return Optional.ofNullable(layouts.get(key));
    }

    /** Salva la disposizione; una vuota toglie quella salvata. */
    public void save(String key, Layout layout) throws IOException {
        if (remember(key, layout)) {
            persist();
        }
    }

    /**
     * La disposizione vale subito in memoria, il file si scrive fuori dal
     * thread che chiede. Le richieste in attesa si uniscono: il file riceve
     * l'ultimo stato, e l'app alla chiusura lo aspetta.
     *
     * @return l'esito della scrittura
     */
    public CompletableFuture<?> saveLater(WriteBehind writes, String key, Layout layout) {
        if (!remember(key, layout)) {
            return CompletableFuture.completedFuture(null);
        }
        return writes.save(file.file(), this, store -> {
            store.persist();
            return true;
        });
    }

    /** Cambia la memoria; falso se non c'è niente da scrivere. */
    private synchronized boolean remember(String key, Layout layout) {
        if (layout == null || layout.isEmpty()) {
            return layouts.remove(key) != null;
        }
        layouts.put(key, layout);
        return true;
    }

    private void persist() throws IOException {
        synchronized (writing) {
            Data now;
            synchronized (this) {
                now = new Data(layouts);
            }
            file.write(now);
        }
    }

    /** Toglie la disposizione salvata: il diagramma torna a quella automatica. */
    public void reset(String key) throws IOException {
        save(key, null);
    }
}

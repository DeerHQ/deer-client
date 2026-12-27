package deer.client.app.grid;

import deer.client.app.save.WriteBehind;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * I filtri della scheda Dati, per tabella, in {@code grid-filters.json} nella
 * cartella di configurazione: le ultime {@link #MAX_HISTORY} condizioni
 * {@code WHERE} e {@code ORDER BY} usate, e il filtro predefinito che si
 * applica quando la tabella si apre. Le condizioni sono testo scritto
 * dall'utente: niente credenziali, niente valori letti dal database.
 */
public final class FilterHistory {
    private static final Logger LOG = LoggerFactory.getLogger(FilterHistory.class);
    /** Il nome del file nella cartella di configurazione. */
    public static final String FILE_NAME = "grid-filters.json";
    /** Le condizioni ricordate al massimo per campo e per tabella. */
    public static final int MAX_HISTORY = 20;

    /**
     * Il filtro predefinito di una tabella.
     *
     * @param where condizione {@code WHERE}, anche vuota
     * @param orderBy ordinamento {@code ORDER BY}, anche vuoto
     */
    public record DefaultFilter(String where, String orderBy) {
        /** Le parti mancanti diventano vuote. */
        public DefaultFilter {
            where = where == null ? "" : where.strip();
            orderBy = orderBy == null ? "" : orderBy.strip();
        }

        /** Vero se non filtra e non ordina. */
        public boolean isEmpty() {
            return where.isEmpty() && orderBy.isEmpty();
        }
    }

    /**
     * Ciò che si ricorda di una tabella.
     *
     * @param where le condizioni usate, la più recente per prima
     * @param orderBy gli ordinamenti usati, il più recente per primo
     * @param defaultFilter il filtro predefinito, o {@code null}
     */
    public record Entry(List<String> where, List<String> orderBy, DefaultFilter defaultFilter) {
        /** Copia le liste; quelle mancanti diventano vuote. */
        public Entry {
            where = where == null ? List.of() : List.copyOf(where);
            orderBy = orderBy == null ? List.of() : List.copyOf(orderBy);
        }
    }

    /**
     * Il contenuto del file.
     *
     * @param tables ciò che si ricorda, per chiave della tabella
     */
    public record Data(Map<String, Entry> tables) {
        /** Copia la mappa; quella mancante diventa vuota. */
        public Data {
            tables = tables == null ? Map.of() : Map.copyOf(tables);
        }
    }

    private static final Map<Path, CompletableFuture<FilterHistory>> OPEN = new ConcurrentHashMap<>();
    private final Path path;
    /** Chi scrive fuori dal thread che chiede; {@code null} scrive subito. */
    private final WriteBehind writes;
    private final JsonFileStore<Data> file;
    private final Map<String, Entry> tables = new LinkedHashMap<>();

    /**
     * Il file della cartella di configurazione, letto una volta sola fuori dal
     * thread che chiede e condiviso da tutte le schede.
     *
     * @param writes chi scrive le modifiche, nell'ordine in cui sono chieste
     */
    public static CompletableFuture<FilterHistory> load(Path configDirectory, WriteBehind writes,
            Executor background) {
        Path file = configDirectory.resolve(FILE_NAME).toAbsolutePath().normalize();
        return OPEN.computeIfAbsent(file,
                f -> CompletableFuture.supplyAsync(() -> new FilterHistory(f, writes), background));
    }

    /** Legge subito il file, se c'è, e scrive subito; un file illeggibile vale come vuoto. */
    public FilterHistory(Path file) {
        this(file, null);
    }

    FilterHistory(Path path, WriteBehind writes) {
        this.path = path;
        this.writes = writes;
        this.file = new JsonFileStore<>(path, Data.class);
        try {
            this.file.read().ifPresent(d -> tables.putAll(d.tables()));
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, la cronologia dei filtri riparte vuota: {}", path, e.getMessage());
        }
    }

    /** La chiave di una tabella di una connessione. */
    public static String key(String profileId, String qualifiedName) {
        return profileId + "|" + qualifiedName;
    }

    /** Le condizioni {@code WHERE} usate sulla tabella, la più recente per prima. */
    public synchronized List<String> whereHistory(String key) {
        Entry e = tables.get(key);
        return e == null ? List.of() : e.where();
    }

    /** Gli ordinamenti usati sulla tabella, il più recente per primo. */
    public synchronized List<String> orderHistory(String key) {
        Entry e = tables.get(key);
        return e == null ? List.of() : e.orderBy();
    }

    /** Il filtro predefinito della tabella, se c'è. */
    public synchronized Optional<DefaultFilter> defaultFilter(String key) {
        Entry e = tables.get(key);
        return e == null || e.defaultFilter() == null || e.defaultFilter().isEmpty() ? Optional.empty()
                : Optional.of(e.defaultFilter());
    }

    /**
     * Ricorda le condizioni appena usate; quelle vuote non si ricordano.
     *
     * @return l'esito della scrittura
     */
    public synchronized CompletableFuture<?> remember(String key, String where, String orderBy) {
        Entry e = tables.getOrDefault(key, new Entry(List.of(), List.of(), null));
        Entry next = new Entry(push(e.where(), where, MAX_HISTORY), push(e.orderBy(), orderBy, MAX_HISTORY),
                e.defaultFilter());
        if (!next.equals(e)) {
            tables.put(key, next);
            return write();
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Imposta il filtro predefinito; uno vuoto lo toglie. In memoria vale subito.
     *
     * @return l'esito della scrittura
     */
    public synchronized CompletableFuture<?> setDefault(String key, DefaultFilter filter) {
        Entry e = tables.getOrDefault(key, new Entry(List.of(), List.of(), null));
        tables.put(key, new Entry(e.where(), e.orderBy(), filter == null || filter.isEmpty() ? null : filter));
        return write();
    }

    /** Lo stato intero, copiato qui: se il file è fermo conta solo il più recente. */
    private CompletableFuture<?> write() {
        Data data = new Data(tables);
        JsonFileStore<Data> store = file;
        if (writes != null) {
            return writes.save(path, data, d -> {
                store.write(d);
                return true;
            });
        }
        try {
            store.write(data);
            return CompletableFuture.completedFuture(null);
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /**
     * La cronologia con {@code value} in testa: senza doppioni (anche con
     * spazi diversi ai lati) e al massimo {@code max} voci. Un valore vuoto
     * lascia la lista com'è.
     */
    public static List<String> push(List<String> history, String value, int max) {
        String v = value == null ? "" : value.strip();
        if (v.isEmpty()) {
            return List.copyOf(history);
        }
        List<String> out = new ArrayList<>();
        out.add(v);
        for (String h : history) {
            if (out.size() >= max) {
                break;
            }
            if (!h.strip().equals(v)) {
                out.add(h);
            }
        }
        return List.copyOf(out);
    }
}

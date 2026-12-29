package deer.client.analysis.keys;

import deer.client.core.JsonFileStore;
import deer.client.db.ForeignKeyDef;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le chiavi esterne virtuali e le impostazioni dei dizionari, per
 * connessione, in {@code virtual-keys.json} nella cartella dei dati
 * dell'applicazione. Nel file ci sono solo nomi di tabelle e colonne.
 *
 * <p>Le letture dalla memoria non aspettano una scrittura in corso:
 * le modifiche cambiano la memoria e il file si scrive a parte, con lo stato
 * più recente.
 */
public final class VirtualKeyStore {
    private static final Logger LOG = LoggerFactory.getLogger(VirtualKeyStore.class);
    /** Il nome del file nella cartella dei dati. */
    public static final String FILE_NAME = "virtual-keys.json";

    /**
     * Il dizionario di una chiave esterna: mostrare, accanto all'identificatore
     * o al suo posto, una colonna descrittiva della riga puntata.
     *
     * @param enabled vero se il dizionario è attivo
     * @param column la colonna descrittiva; vuota per indovinarla
     * @param replace vero per mostrare la descrizione al posto dell'identificatore
     */
    public record Dictionary(boolean enabled, String column, boolean replace) {
        /** La colonna mancante diventa vuota. */
        public Dictionary {
            column = column == null ? "" : column.strip();
        }
    }

    /**
     * Ciò che si ricorda di una connessione.
     *
     * @param keys le chiavi virtuali
     * @param dictionaries i dizionari, per chiave da {@link #dictionaryKey}
     */
    public record Entry(List<VirtualKey> keys, Map<String, Dictionary> dictionaries) {
        /** Copia le collezioni; quelle mancanti diventano vuote. */
        public Entry {
            keys = keys == null ? List.of() : List.copyOf(keys);
            dictionaries = dictionaries == null ? Map.of() : Map.copyOf(dictionaries);
        }
    }

    /**
     * Il contenuto del file.
     *
     * @param connections ciò che si ricorda, per id della connessione
     */
    public record Data(Map<String, Entry> connections) {
        /** Copia la mappa; quella mancante diventa vuota. */
        public Data {
            connections = connections == null ? Map.of() : Map.copyOf(connections);
        }
    }

    private static final Map<Path, VirtualKeyStore> OPEN = new java.util.concurrent.ConcurrentHashMap<>();
    private final JsonFileStore<Data> file;
    private final Map<String, Entry> connections = new LinkedHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    /** Chi scrive il file: non è il lucchetto di chi legge dalla memoria. */
    private final Object writing = new Object();

    /** Il file della cartella dei dati, letto una volta sola e condiviso. */
    public static VirtualKeyStore open(Path dataDirectory) {
        return OPEN.computeIfAbsent(dataDirectory.resolve(FILE_NAME).toAbsolutePath().normalize(),
                VirtualKeyStore::new);
    }

    /** Lo store già letto, senza toccare il disco né aspettare chi lo sta leggendo. */
    public static Optional<VirtualKeyStore> loaded(Path dataDirectory) {
        return Optional.ofNullable(OPEN.get(dataDirectory.resolve(FILE_NAME).toAbsolutePath().normalize()));
    }

    /** Il file di questo store. */
    public Path file() {
        return file.file();
    }

    /** Legge il file, se c'è; un file illeggibile vale come vuoto. */
    public VirtualKeyStore(Path file) {
        this.file = new JsonFileStore<>(file, Data.class);
        try {
            this.file.read().ifPresent(d -> connections.putAll(d.connections()));
        } catch (IOException | RuntimeException e) {
            LOG.warn("{} illeggibile, nessuna chiave virtuale: {}", file, e.getMessage());
        }
    }

    /** Chiamato dopo ogni modifica: chi mostra le chiavi si aggiorna. */
    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    /** Smette di avvisare {@code listener}. */
    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /** Le chiavi virtuali di una connessione. */
    public synchronized List<VirtualKey> keys(String profileId) {
        Entry e = connections.get(profileId);
        return e == null ? List.of() : e.keys();
    }

    /** Aggiunge una chiave virtuale; una uguale già presente non si ripete. */
    public void add(String profileId, VirtualKey key) throws IOException {
        if (addInMemory(profileId, key)) {
            save();
        }
    }

    /**
     * Come {@link #add} senza scrivere il file: chi chiama poi usa {@link #save}.
     *
     * @return falso se c'era già
     */
    public boolean addInMemory(String profileId, VirtualKey key) {
        synchronized (this) {
            Entry e = entry(profileId);
            if (e.keys().contains(key)) {
                return false;
            }
            List<VirtualKey> keys = new ArrayList<>(e.keys());
            keys.add(key);
            connections.put(profileId, new Entry(keys, e.dictionaries()));
        }
        notifyListeners();
        return true;
    }

    /** Toglie una chiave virtuale. */
    public void remove(String profileId, VirtualKey key) throws IOException {
        if (removeInMemory(profileId, key)) {
            save();
        }
    }

    /**
     * Come {@link #remove} senza scrivere il file.
     *
     * @return falso se non c'era
     */
    public boolean removeInMemory(String profileId, VirtualKey key) {
        synchronized (this) {
            Entry e = entry(profileId);
            List<VirtualKey> keys = new ArrayList<>(e.keys());
            if (!keys.remove(key)) {
                return false;
            }
            connections.put(profileId, new Entry(keys, e.dictionaries()));
        }
        notifyListeners();
        return true;
    }

    /**
     * Porta chiavi virtuali e dizionari sui nomi nuovi, senza scrivere il file.
     *
     * @return falso se la rinomina non ne riguarda nessuno
     */
    public boolean renameInMemory(String profileId, ObjectRename rename) {
        synchronized (this) {
            Entry e = entry(profileId);
            Entry now = new Entry(e.keys().stream().map(rename::apply).distinct().toList(),
                    rename.apply(e.dictionaries()));
            if (now.equals(e)) {
                return false;
            }
            connections.put(profileId, now);
        }
        notifyListeners();
        return true;
    }

    /** Scrive il file con ciò che c'è in memoria adesso. */
    public void save() throws IOException {
        synchronized (writing) {
            Data now;
            synchronized (this) {
                now = new Data(connections);
            }
            file.write(now);
        }
    }

    /** La chiave di un dizionario: la tabella e le colonne della chiave esterna. */
    public static String dictionaryKey(String schema, String table, List<String> columns) {
        return (schema == null ? "" : schema) + "." + table + "(" + String.join(",", columns) + ")";
    }

    /** Il dizionario di una chiave esterna, se è stato impostato. */
    public synchronized Optional<Dictionary> dictionary(String profileId, String key) {
        Entry e = connections.get(profileId);
        return e == null ? Optional.empty() : Optional.ofNullable(e.dictionaries().get(key));
    }

    /** Imposta il dizionario di una chiave esterna; {@code null} lo toglie. */
    public void setDictionary(String profileId, String key, Dictionary dictionary) throws IOException {
        setDictionaryInMemory(profileId, key, dictionary);
        save();
    }

    /** Come {@link #setDictionary} senza scrivere il file. */
    public void setDictionaryInMemory(String profileId, String key, Dictionary dictionary) {
        synchronized (this) {
            Entry e = entry(profileId);
            Map<String, Dictionary> map = new LinkedHashMap<>(e.dictionaries());
            if (dictionary == null) {
                map.remove(key);
            } else {
                map.put(key, dictionary);
            }
            connections.put(profileId, new Entry(e.keys(), map));
        }
        notifyListeners();
    }

    private Entry entry(String profileId) {
        return connections.getOrDefault(profileId, new Entry(List.of(), Map.of()));
    }

    private void notifyListeners() {
        listeners.forEach(Runnable::run);
    }

    /** Ciò che si ricorda adesso, per id della connessione. */
    public synchronized Map<String, Entry> entries() {
        return Map.copyOf(connections);
    }

    /**
     * Legge il file, cambiato da fuori (l'importazione o la sincronizzazione
     * del profilo), e lascia la memoria com'è: chi legge le chiavi non aspetta
     * il disco. Poi si usa {@link #replaceInMemory}.
     */
    public Map<String, Entry> read() throws IOException {
        return file.read().map(Data::connections).orElse(Map.of());
    }

    /** Mette in memoria queste chiavi, senza scrivere il file, e avvisa chi ascolta. */
    public void replaceInMemory(Map<String, Entry> next) {
        synchronized (this) {
            connections.clear();
            connections.putAll(next);
        }
        notifyListeners();
    }

    // ------------------------------------------------------------- unione al catalogo

    /** La tabella con, in più, le chiavi virtuali che partono da lei. */
    public static TableInfo withVirtualKeys(TableInfo info, List<VirtualKey> keys, boolean caseSensitive) {
        List<ForeignKeyDef> fks = new ArrayList<>(info.foreignKeys());
        for (VirtualKey k : keys) {
            if (k.from(info.table().schema(), info.table().name(), caseSensitive)) {
                fks.add(k.toForeignKey());
            }
        }
        return fks.size() == info.foreignKeys().size() ? info : new TableInfo(info.table(), info.columns(),
                info.primaryKey(), fks, info.indexes(), info.comment(), info.binaryTextOrder(),
                info.primaryKeyName());
    }

    /** Le tabelle con, in più, le loro chiavi virtuali. */
    public static List<TableInfo> withVirtualKeys(List<TableInfo> infos, List<VirtualKey> keys, boolean caseSensitive) {
        if (keys.isEmpty()) {
            return infos;
        }
        List<TableInfo> out = new ArrayList<>(infos.size());
        for (TableInfo t : infos) {
            out.add(withVirtualKeys(t, keys, caseSensitive));
        }
        return out;
    }

    /** I riferimenti in entrata con, in più, le chiavi virtuali che puntano alla tabella. */
    public static List<ReferenceDef> withVirtualReferences(List<ReferenceDef> references, String schema, String table,
            List<VirtualKey> keys, boolean caseSensitive) {
        List<ReferenceDef> out = new ArrayList<>(references);
        for (VirtualKey k : keys) {
            if (k.to(schema, table, caseSensitive)) {
                out.add(new ReferenceDef(k.schema(), k.table(), k.toForeignKey()));
            }
        }
        return out;
    }
}

package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Ciò che questo computer ricorda della cartella sincronizzata, in
 * {@code sync-state.json} nella cartella dei dati: il suo identificativo,
 * per ogni elemento il valore dell'ultima sincronizzazione e l'ultima
 * versione vista dagli altri, e i conflitti ancora da risolvere.
 *
 * @param format la versione del file
 * @param machine l'identificativo di questo computer, casuale
 * @param records per {@link ProfileItem#id()}, l'ultima sincronizzazione dell'elemento
 * @param conflicts i conflitti da risolvere
 * @param lastSync quando si è sincronizzato l'ultima volta; {@code null} mai
 */
public record SyncState(int format, String machine, Map<String, Record> records, List<Conflict> conflicts,
        Instant lastSync) {
    /** Il nome del file nella cartella dei dati. */
    public static final String FILE_NAME = "sync-state.json";

    public SyncState {
        format = format <= 0 ? 1 : format;
        machine = machine == null || machine.isBlank() ? UUID.randomUUID().toString() : machine;
        records = records == null ? Map.of() : Map.copyOf(records);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
    }

    /**
     * Un elemento all'ultima sincronizzazione.
     *
     * @param localHash l'impronta del valore di questo computer; {@code "-"} se tolto
     * @param localUpdated quando è cambiato qui, o il momento della versione presa da un altro
     * @param localDeleted vero se qui è stato tolto
     * @param label il nome, per la voce di un elemento tolto
     * @param remoteHash l'ultima versione vista dagli altri computer, come impronta e ora
     *     ({@code impronta@millisecondi}); {@code null} se mai vista
     */
    public record Record(String localHash, long localUpdated, boolean localDeleted, String label,
            String remoteHash) {}

    /** Il tipo di conflitto. */
    public enum Kind {
        /** Cambiato qui e altrove dall'ultima sincronizzazione. */
        BOTH_CHANGED,
        /** Tolto su un altro computer: qui resta finché l'utente non decide. */
        DELETED_ELSEWHERE,
        /** Una connessione che arriva con comandi, URL o query d'avvio nuovi: si prende solo con conferma. */
        REVIEW
    }

    /** Quale versione c'è adesso su questo computer. */
    public enum Side {
        LOCAL, REMOTE
    }

    /**
     * Un conflitto da risolvere. Nessuna delle due versioni si perde finché
     * l'utente non sceglie.
     *
     * @param id l'elemento, come {@link ProfileItem#id()}
     * @param category la categoria
     * @param key la chiave nella categoria
     * @param label il nome
     * @param kind il tipo
     * @param applied la versione che c'è adesso su questo computer
     * @param local la versione di questo computer quando è nato il conflitto; {@code null} se qui era tolto
     * @param remote la versione dell'altro computer; {@code null} se là è stato tolto
     * @param localDeleted vero se qui l'elemento era tolto
     * @param remoteDeleted vero se sull'altro computer è stato tolto
     * @param remoteMachine il nome dell'altro computer
     * @param localUpdated quando è cambiata la versione di qui
     * @param remoteUpdated quando è cambiata quella dell'altro
     * @param detected quando si è visto il conflitto
     */
    public record Conflict(String id, String category, String key, String label, Kind kind, Side applied,
            JsonNode local, JsonNode remote, boolean localDeleted, boolean remoteDeleted, String remoteMachine, long localUpdated, long remoteUpdated,
            Instant detected) {}

    /** Lo stato vuoto, con un identificativo nuovo. */
    public static SyncState empty() {
        return new SyncState(1, null, Map.of(), List.of(), null);
    }

    /** Lo stato della cartella dei dati; vuoto se non c'è ancora. */
    public static SyncState load(Path dataDir) throws IOException {
        return new JsonFileStore<>(dataDir.resolve(FILE_NAME), SyncState.class).read().orElseGet(SyncState::empty);
    }

    /** Scrive lo stato. */
    public void save(Path dataDir) throws IOException {
        new JsonFileStore<>(dataDir.resolve(FILE_NAME), SyncState.class).write(this);
    }

    /** Lo stato con questi elementi, conflitti e ora. */
    public SyncState with(Map<String, Record> nextRecords, List<Conflict> nextConflicts, Instant when) {
        return new SyncState(format, machine, new LinkedHashMap<>(nextRecords), new ArrayList<>(nextConflicts),
                when);
    }
}

package deer.client.app.sync;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * @param location la cartella locale a cui appartiene l'identificativo; {@code null} prima della prima associazione
 */
public record SyncState(int format, String machine, Map<String, Record> records, List<Conflict> conflicts,
        Instant lastSync, Location location) {
    /** Il nome del file nella cartella dei dati. */
    public static final String FILE_NAME = "sync-state.json";

    public SyncState {
        format = format <= 0 ? 1 : format;
        machine = machine == null || machine.isBlank() ? UUID.randomUUID().toString() : machine;
        records = records == null ? Map.of() : Map.copyOf(records);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
    }

    /** Il percorso reale e l'identità della cartella dei dati. Restano nel file locale. */
    public record Location(String directory, String fileKey) {}

    /**
     * Un elemento all'ultima sincronizzazione.
     *
     * @param localHash l'impronta del valore di questo computer; {@code "-"} se tolto
     * @param localUpdated quando è cambiato qui, o il momento della versione presa da un altro
     * @param localDeleted vero se qui è stato tolto
     * @param label il nome, per la voce di un elemento tolto
     * @param remoteHash l'ultima versione vista dagli altri computer, come impronta e ora
     *     ({@code impronta@millisecondi}); {@code null} se mai vista
     * @param replaced le versioni che quella di qui sostituisce ({@link ProfileFile.Entry#replaced()})
     */
    public record Record(String localHash, long localUpdated, boolean localDeleted, String label,
            String remoteHash, List<String> replaced) {
        public Record {
            replaced = replaced == null ? List.of() : List.copyOf(replaced);
        }

        /** Le versioni sostituite da una modifica fatta adesso: quelle di prima e quella ricordata qui. */
        List<String> replacedByChange() {
            List<String> all = new ArrayList<>(replaced);
            if (!localHash.isEmpty()) {
                all.add(localHash + "@" + localUpdated);
            }
            return all;
        }
    }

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
     * @param applied la versione che c'è adesso su questo computer; {@code null} se non è nessuna delle due,
     *     perché dopo ne è arrivata o se ne è scritta un'altra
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
            Instant detected) {
        public Conflict {
            // Nei conflitti già scritti un valore ripristinato poteva conservare il tipo dell'eliminazione.
            if (kind == Kind.DELETED_ELSEWHERE && !remoteDeleted && remote != null) {
                kind = Kind.BOTH_CHANGED;
            }
        }

        /** Vero se è la stessa riga dell'elenco, anche riletta dal file. */
        boolean sameAs(Conflict other) {
            return id.equals(other.id) && remoteUpdated == other.remoteUpdated && localUpdated == other.localUpdated
                    && Objects.equals(remoteMachine, other.remoteMachine) && Objects.equals(detected, other.detected);
        }

        /**
         * Vero se, sostituito da {@code next}, si perderebbe una versione ancora da scegliere: quella che qui
         * non c'è. Una connessione da confermare o un elemento tolto li aggiorna invece l'ultima versione arrivata.
         */
        boolean losesWith(Conflict next) {
            if (kind != Kind.BOTH_CHANGED) {
                return false;
            }
            boolean localLost = applied != Side.LOCAL && local != null && !next.holds(local);
            boolean remoteLost = applied != Side.REMOTE && remote != null && !next.holds(remote);
            return localLost || remoteLost;
        }

        private boolean holds(JsonNode value) {
            return value.equals(local) || value.equals(remote);
        }

        /** La riga tenuta accanto a una più recente: vale ancora «c'è la tua» solo se qui non è cambiato niente. */
        Conflict superseded(boolean localStays) {
            return localStays && applied == Side.LOCAL ? this : new Conflict(id, category, key, label, kind, null, local,
                    remote, localDeleted, remoteDeleted, remoteMachine, localUpdated, remoteUpdated, detected);
        }
    }

    /** Lo stato vuoto, con un identificativo nuovo. */
    public static SyncState empty() {
        return new SyncState(1, null, Map.of(), List.of(), null, null);
    }

    /** Lo stato della cartella dei dati; vuoto se non c'è ancora. */
    public static SyncState load(Path dataDir) throws IOException {
        return new JsonFileStore<>(dataDir.resolve(FILE_NAME), SyncState.class).read().orElseGet(SyncState::empty);
    }

    /**
     * Associa l'identificativo alla cartella dei dati prima di pubblicare. Una copia della cartella,
     * o uno stato vecchio senza associazione, mantiene la storia ma scrive con un nuovo identificativo.
     */
    static SyncState loadForSync(Path dataDir) throws IOException {
        SyncState state = load(dataDir);
        Path directory = Files.createDirectories(dataDir).toRealPath();
        BasicFileAttributes attributes = Files.readAttributes(directory, BasicFileAttributes.class);
        Location here = new Location(directory.toString(),
                Objects.toString(attributes.fileKey(), attributes.creationTime().toString()));
        if (here.equals(state.location())) {
            return state;
        }
        SyncState bound = new SyncState(state.format(), null, state.records(), state.conflicts(), state.lastSync(), here);
        bound.save(dataDir);
        return bound;
    }

    /** Scrive lo stato. */
    public void save(Path dataDir) throws IOException {
        new JsonFileStore<>(dataDir.resolve(FILE_NAME), SyncState.class).write(this);
    }

    /** Lo stato con questi elementi, conflitti e ora. */
    public SyncState with(Map<String, Record> nextRecords, List<Conflict> nextConflicts, Instant when) {
        return new SyncState(format, machine, new LinkedHashMap<>(nextRecords), new ArrayList<>(nextConflicts),
                when, location);
    }
}

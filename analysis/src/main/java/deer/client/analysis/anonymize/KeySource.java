package deer.client.analysis.anonymize;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.db.DatabaseException;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;

/**
 * Le tabelle e le chiavi esterne che il sottoinsieme segue: quelle del
 * catalogo e, in più, le chiavi virtuali della connessione
 * ({@link VirtualKeyStore}).
 */
public interface KeySource {
    /** La tabella con colonne, chiave primaria e chiavi esterne (anche virtuali). */
    TableInfo table(TableId id) throws DatabaseException;

    /** Le chiavi esterne di altre tabelle che puntano a questa (anche virtuali). */
    List<ReferenceDef> references(TableId id) throws DatabaseException;

    /**
     * Dal catalogo di una sessione, con le chiavi virtuali date. Le risposte
     * si tengono: ogni tabella si legge una volta. Si chiama fuori dal thread
     * dei metadati della sessione, che fa il lavoro.
     */
    static KeySource of(DatabaseSession session, List<VirtualKey> virtualKeys) {
        List<VirtualKey> keys = List.copyOf(virtualKeys);
        boolean caseSensitive = session.plugin().namesDifferByCase();
        Map<TableId, TableInfo> tables = new HashMap<>();
        Map<TableId, List<ReferenceDef>> refs = new HashMap<>();
        return new KeySource() {
            @Override
            public synchronized TableInfo table(TableId id) throws DatabaseException {
                TableInfo known = tables.get(id);
                if (known == null) {
                    known = VirtualKeyStore.withVirtualKeys(join(session.metadata().tableInfo(id.node())),
                            keys, caseSensitive);
                    tables.put(id, known);
                }
                return known;
            }

            @Override
            public synchronized List<ReferenceDef> references(TableId id) throws DatabaseException {
                List<ReferenceDef> known = refs.get(id);
                if (known == null) {
                    known = VirtualKeyStore.withVirtualReferences(join(session.metadata().references(id.node())),
                            id.schema(), id.name(), keys, caseSensitive);
                    refs.put(id, known);
                }
                return known;
            }
        };
    }

    private static <T> T join(java.util.concurrent.CompletableFuture<T> f) throws DatabaseException {
        try {
            return f.join();
        } catch (CompletionException e) {
            Throwable c = e.getCause() == null ? e : e.getCause();
            throw c instanceof DatabaseException d ? d : new DatabaseException(c.getMessage(), c);
        }
    }
}

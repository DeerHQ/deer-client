package deer.client.db.nosql;

import deer.client.db.DatabaseException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Un archivio di documenti: database, collezioni, documenti JSON, indici.
 * Le scritture passano solo da {@link #execute} con un comando che
 * l'interfaccia ha mostrato e fatto confermare.
 */
public interface DocumentStore extends NoSqlConnection {

    DocumentDialect dialect();

    /** I database visibili all'utente, in ordine di nome. */
    List<String> databases() throws DatabaseException;

    /** Le collezioni del database con il numero stimato di documenti, in ordine di nome. */
    List<CollectionInfo> collections(String database) throws DatabaseException;

    /** Gli indici della collezione. */
    List<IndexInfo> indexes(String database, String collection) throws DatabaseException;

    /**
     * Esegue un comando. Un comando che scrive su una connessione in sola
     * lettura lancia {@link NoSqlReadOnlyException} senza arrivare al server.
     */
    DocumentResult execute(String database, DocumentCommand command) throws DatabaseException;

    /**
     * Passa a {@code sink} ogni documento di una ricerca, senza tenerli tutti
     * in memoria: serve all'export. Si ferma quando {@code cancelled} diventa vero.
     *
     * @return quanti documenti sono passati
     */
    long stream(String database, DocumentCommand find, Consumer<StoredDocument> sink, BooleanSupplier cancelled)
            throws DatabaseException;
}

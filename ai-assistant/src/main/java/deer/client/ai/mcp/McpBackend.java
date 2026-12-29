package deer.client.ai.mcp;

import deer.client.sql.SqlFlavor;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Ciò che il server MCP chiede all'applicazione: le connessioni, il catalogo,
 * le letture, la conferma dell'utente e il log delle query. Il server decide
 * le regole (solo letture, conferma); l'applicazione esegue.
 */
public interface McpBackend {

    /**
     * Una connessione, come la vede l'agente: solo il nome.
     *
     * @param name il nome
     * @param protectedEnvironment vero per UAT e PROD: ogni query chiede conferma, sempre
     * @param alwaysAllowed vero se l'utente ha spuntato «consenti sempre per questa connessione»
     * @param flavor il dialetto, per leggere le istruzioni
     */
    record Connection(String name, boolean protectedEnvironment, boolean alwaysAllowed, SqlFlavor flavor) {}

    /**
     * Una tabella o vista.
     *
     * @param name il nome
     * @param kind {@code TABLE} o {@code VIEW}
     */
    record TableEntry(String name, String kind) {}

    /**
     * Le righe lette.
     *
     * @param columns i nomi delle colonne
     * @param rows le righe come testo; {@code null} per NULL
     * @param truncated vero se ce n'erano altre
     */
    record Rows(List<String> columns, List<List<String>> rows, boolean truncated) {}

    /** Le connessioni configurate. */
    List<Connection> connections();

    /** Una connessione per nome. */
    default Optional<Connection> connection(String name) {
        return connections().stream().filter(c -> c.name().equals(name)).findFirst();
    }

    /** Gli schemi (o i cataloghi) che non sono di sistema; vuoto per i database senza schemi. */
    CompletableFuture<List<String>> schemas(String connection);

    /** Le tabelle e viste di uno schema ({@code null} o vuoto per i database senza schemi). */
    CompletableFuture<List<TableEntry>> tables(String connection, String schema);

    /** La struttura di una tabella: colonne, tipi, nullabilità e chiavi, come testo. */
    CompletableFuture<String> describeTable(String connection, String schema, String table);

    /** Esito della conferma. {@code BUSY} indica che un altro dialogo aspetta una risposta. */
    enum Confirmation { ALLOWED, DENIED, BUSY }

    /** Chiede all'utente, nell'applicazione, se la query può partire. */
    CompletableFuture<Confirmation> confirm(String connection, String sql);

    /** Esegue la lettura, già controllata e consentita, su una connessione in sola lettura. */
    CompletableFuture<Rows> query(String connection, String sql, int maxRows);

    /**
     * Scrive la richiesta nel log delle query dell'applicazione.
     *
     * @param connection la connessione, o vuota se la richiesta non ne ha
     * @param text che cosa l'agente ha chiesto: la query, o lo strumento e gli argomenti
     * @param ok vero se è riuscita
     * @param rows le righe lette, o -1
     * @param error il motivo del fallimento o del rifiuto, vuoto se è riuscita: un testo, o una
     *     {@link deer.client.core.Explanation} da dire nella lingua dell'interfaccia
     */
    void log(String connection, String text, Duration took, boolean ok, long rows, Object error);
}

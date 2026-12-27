package deer.client.db;

import java.io.IOException;
import java.util.List;

/**
 * Riceve le righe di un risultato letto in streaming, una alla volta, senza
 * che il risultato intero stia in memoria. Serve all'esportazione.
 *
 * <p>L'ordine delle chiamate è: {@link #start(List)} una volta, {@link #row(List)}
 * per ogni riga, {@link #end()} una volta se la lettura è finita senza errori.
 * Dopo un errore o un annullamento {@code end()} non viene chiamato: chi
 * scrive un file lo chiude e lo scarta da sé. Le chiamate arrivano sul
 * thread della sessione, mai su quello dell'interfaccia.
 */
public interface RowSink {

    /** Le colonne del risultato, prima di ogni riga. */
    void start(List<ColumnInfo> columns) throws IOException;

    /** Una riga, con i valori già convertiti come nella griglia. */
    void row(List<Object> values) throws IOException;

    /** La lettura è finita: non arriveranno altre righe. */
    void end() throws IOException;
}

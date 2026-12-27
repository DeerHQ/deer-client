package deer.client.transfer;

import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.util.List;

/**
 * Scrive un risultato in streaming, una riga alla volta, senza tenerlo in memoria.
 *
 * <p>L'ordine delle chiamate è sempre {@link #start}, zero o più {@link #row}, {@link #end} e
 * infine {@link #close}. Un {@code close} senza {@code end} interrompe l'export: chiude le risorse
 * ma lascia il file incompleto, ed è il modo di annullare un export in corso.
 */
public interface RowWriter extends AutoCloseable {

    /**
     * Comincia l'export e scrive l'intestazione, se il formato e le opzioni la prevedono.
     *
     * @param columns colonne del risultato, nell'ordine dei valori di ogni riga
     * @throws IOException se la scrittura non riesce
     * @throws IllegalStateException se l'export è già cominciato
     */
    void start(List<ColumnInfo> columns) throws IOException;

    /**
     * Scrive una riga.
     *
     * @param values un valore per colonna, come letto dal driver; {@code null} è il valore SQL
     *     NULL
     * @throws IOException se la scrittura non riesce
     * @throws IllegalArgumentException se i valori non sono tanti quanti le colonne
     * @throws IllegalStateException se l'export non è cominciato o è già finito
     */
    void row(List<Object> values) throws IOException;

    /**
     * Completa il file: chiude le strutture aperte e scrive ciò che resta.
     *
     * @throws IOException se la scrittura non riesce
     * @throws IllegalStateException se l'export non è cominciato o è già finito
     */
    void end() throws IOException;

    /**
     * Chiude la destinazione. Senza un {@link #end} precedente il file resta incompleto.
     *
     * @throws IOException se la chiusura non riesce
     */
    @Override
    void close() throws IOException;
}

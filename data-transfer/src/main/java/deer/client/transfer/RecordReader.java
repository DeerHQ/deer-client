package deer.client.transfer;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/**
 * Un file tabellare letto un record alla volta, come testo: CSV
 * ({@link CsvReader}), Excel ({@link XlsxReader}), JSON ({@link JsonRecordReader}).
 * Il primo record è l'intestazione con i nomi delle colonne.
 */
public interface RecordReader extends Closeable {

    /**
     * Il record successivo.
     *
     * @return i campi, {@code null} per un valore assente; {@code null} alla fine del file
     * @throws IOException se la lettura non riesce o il file non è valido
     */
    List<String> next() throws IOException;

    /**
     * Dove comincia l'ultimo record letto, per i messaggi d'errore: la riga
     * del file, del foglio o la posizione dell'oggetto, contando da 1.
     *
     * @return la posizione, o 0 prima della prima lettura
     */
    long lineNumber();

    /**
     * Vero se il file scrive i NULL in modo esplicito: lì un testo vuoto è proprio un testo vuoto. Falso dove
     * non si sa distinguerli, come in un CSV.
     */
    default boolean writesNulls() {
        return false;
    }
}

package deer.client.db.nosql;

import java.util.List;

/**
 * Una pagina della scansione incrementale delle chiavi: mai l'elenco intero
 * in un colpo solo, che bloccherebbe il server su un database grande.
 *
 * @param keys le chiavi di questa pagina (il motore può ripeterne qualcuna tra pagine)
 * @param cursor il cursore per la pagina dopo
 * @param done vero se la scansione è finita
 * @param binaryKeys le chiavi da mostrare in esadecimale, in sola lettura
 */
public record ScanPage(List<String> keys, String cursor, boolean done, List<String> binaryKeys) {
    public ScanPage {
        keys = List.copyOf(keys);
        binaryKeys = List.copyOf(binaryKeys);
    }

    public ScanPage(List<String> keys, String cursor, boolean done) {
        this(keys, cursor, done, List.of());
    }
}

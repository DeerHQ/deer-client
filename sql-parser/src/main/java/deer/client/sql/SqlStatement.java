package deer.client.sql;

import java.nio.file.Path;

/**
 * Un'istruzione di uno script, senza il terminatore finale.
 *
 * @param text testo dell'istruzione, senza spazi ai bordi
 * @param start posizione del primo carattere nello script
 * @param end posizione dopo l'ultimo carattere nello script
 * @param resultName il nome che lo script dà al suo risultato, {@code null} se non c'è. Chi divide lo
 *     script non lo legge: lo aggiunge chi esegue, con {@link #withResultName(String)}
 * @param folder la cartella del file incluso da cui viene l'istruzione, {@code null} se è dello
 *     script aperto. La aggiunge chi espande le inclusioni, con {@link #withFolder(Path)}
 */
public record SqlStatement(String text, int start, int end, String resultName, Path folder) {
    /** Un'istruzione dello script aperto, senza un nome per il risultato. */
    public SqlStatement(String text, int start, int end) {
        this(text, start, end, null, null);
    }

    /**
     * La stessa istruzione con un nome per il risultato.
     *
     * @param name il nome, o {@code null}
     * @return l'istruzione
     */
    public SqlStatement withResultName(String name) {
        return new SqlStatement(text, start, end, name, folder);
    }

    /**
     * La stessa istruzione con la cartella del file da cui viene.
     *
     * @param from la cartella, o {@code null}
     * @return l'istruzione
     */
    public SqlStatement withFolder(Path from) {
        return new SqlStatement(text, start, end, resultName, from);
    }

    public StatementKind kind() {
        return SqlClassifier.classify(text);
    }
}

package deer.client.db.security;

import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * Le colonne cifrate dal client, con le chiavi in un file di chiavi Java, e
 * la cifratura del database. Le password non finiscono mai in un testo
 * mostrato, in un URL o in un messaggio di errore.
 */
public interface ColumnProtection {
    /** Le proprietà del driver che fanno leggere in chiaro: contengono la password, non si mostrano. */
    Map<String, String> connectionProperties(String keyStore, char[] password);

    /** I nomi delle chiavi di colonna del database. */
    List<String> columnKeys(Connection connection) throws SQLException;

    /**
     * Le istruzioni che creano chiave master e chiave di colonna. Se nel file
     * non c'è la coppia di chiavi {@code alias}, la crea.
     */
    List<AdminStatement> createKeys(Connection connection, String keyStore, char[] password, String alias,
            String masterKey, String columnKey) throws SQLException;

    /**
     * Una colonna da cifrare.
     *
     * @param deterministic vero per poter cercare per uguaglianza
     */
    record Column(String schema, String table, String column, String key, boolean deterministic) {}

    /**
     * Che cosa comporta cifrare la colonna.
     *
     * @param rows le righe della tabella
     * @param extraBytes lo spazio in più, indicativo
     * @param seconds il tempo, indicativo: misurato leggendo un campione
     * @param script le istruzioni; la copia dei valori la fa l'applicazione
     */
    record Estimate(long rows, long extraBytes, long seconds, String script) {}

    /** Controlla i limiti e stima; lancia {@link IllegalArgumentException} se la colonna non si può cifrare. */
    Estimate estimate(Connection connection, Column column) throws SQLException;

    /**
     * Cifra la colonna passando da una copia verificata, in una sola
     * transazione: a un errore o a un annullamento i dati restano com'erano.
     * La connessione deve avere le proprietà di {@link #connectionProperties}.
     *
     * @return le righe copiate
     */
    long encrypt(Connection connection, Column column, LongConsumer copied, BooleanSupplier cancelled)
            throws SQLException;

    /**
     * Mette nei parametri i valori scritti come testo ({@code null} per NULL), con il tipo della colonna protetta
     * a cui l'istruzione li confronta o li assegna.
     *
     * @param sql l'istruzione, con un {@code ?} per valore
     */
    void bind(PreparedStatement statement, String sql, List<String> values) throws SQLException;

    /** L'impronta del certificato di {@code master}, o vuoto. */
    String thumbprint(Connection connection, String certificate) throws SQLException;

    /**
     * Riapre la copia di un certificato su un server di prova e la toglie:
     * vero se l'impronta è quella attesa. I percorsi sono del server di prova.
     */
    boolean verifyCopy(Connection testServer, String file, String keyFile, char[] password, String thumbprint)
            throws SQLException;

    /** Le istruzioni che attivano la cifratura del database con il certificato. */
    List<AdminStatement> encryptDatabase(String database, String certificate);
}

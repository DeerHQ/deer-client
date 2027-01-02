package deer.client.db.security;

import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Le chiavi di un motore: che cosa c'è, come si crea, come si copia. */
public interface KeyVault {
    /**
     * Legge stato di cifratura, chiavi e certificati, senza modificare nulla.
     * Quello che i permessi non lasciano leggere finisce in
     * {@link KeyInventory#problems()}.
     */
    KeyInventory read(Connection connection) throws SQLException;

    /**
     * Una chiave da creare.
     *
     * @param kind il tipo
     * @param database il database in cui crearla, o vuoto per quello della connessione
     * @param name il nome (non serve per la chiave principale)
     * @param password la password che la protegge, o vuota se la protegge la chiave principale
     * @param subject il soggetto di un certificato
     * @param expiry la scadenza di un certificato come {@code aaaa-mm-gg}, o vuota
     * @param certificate il certificato che protegge una chiave simmetrica, o vuoto
     */
    record NewKey(KeyKind kind, String database, String name, String password, String subject, String expiry,
            String certificate) {}

    /**
     * Le istruzioni che creano la chiave; le password sono coperte nel testo
     * mostrato. Lancia {@link IllegalArgumentException} se mancano dati.
     */
    List<AdminStatement> create(NewKey key);

    /**
     * Le istruzioni che copiano in file del server un certificato o la chiave
     * principale. Lancia {@link IllegalArgumentException} se mancano dati.
     *
     * @param file il file della copia, sul server
     * @param keyFile il file della chiave privata di un certificato, sul server
     * @param password la password che protegge la copia
     */
    List<AdminStatement> backup(SecurityKey key, String file, String keyFile, String password);

    /** Le colonne protette e la cifratura del database, se il motore le ha. */
    default java.util.Optional<ColumnProtection> columnProtection() {
        return java.util.Optional.empty();
    }
}

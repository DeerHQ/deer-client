package deer.client.db.backup;

import deer.client.core.Explanation;
import deer.client.db.admin.AdminStatement;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Il backup fatto dal server con un'istruzione SQL: i file finiscono sul
 * server (o a un indirizzo di archiviazione), mai sul computer dell'utente.
 */
public interface ServerBackup {
    /** Che cosa si copia. */
    enum Type { FULL, DIFFERENTIAL, LOG, FILE, FILEGROUP }

    /**
     * Le scelte dell'utente.
     *
     * @param part il file logico o il gruppo di file, per {@link Type#FILE} e {@link Type#FILEGROUP}
     * @param destination percorso sul server, o indirizzo {@code https://}
     * @param credential credenziale già presente nel server per l'indirizzo; vuota se non serve
     * @param certificate certificato già presente nel server per la cifratura; vuoto senza cifratura
     */
    record Request(String database, Type type, String part, String destination, String credential,
            boolean copyOnly, boolean compression, boolean checksum, String certificate, boolean verify) {
        /** Vero se la destinazione è un indirizzo di archiviazione. */
        public boolean url() {
            return destination.strip().toLowerCase(java.util.Locale.ROOT).startsWith("https://");
        }
    }

    /**
     * Ciò che il server rende noto prima di partire.
     *
     * @param folders cartelle viste dal server, la predefinita per prima
     * @param sizeMegabytes spazio occupato dai file del database: il backup non lo supera
     * @param fullExists c'è un backup completo da cui partire
     * @param logAllowed il modello di recupero consente il backup del log
     */
    record Overview(List<String> databases, List<String> files, List<String> filegroups, List<String> certificates,
            List<String> folders, long sizeMegabytes, String edition, boolean fullExists, boolean logAllowed,
            boolean available, boolean compressionSupported) {}

    /** L'istruzione di backup e, se chiesta, quella di verifica. */
    List<AdminStatement> statements(Request request);

    /** Legge dal server database, file, certificati, cartelle e stato del database scelto. */
    Overview overview(Connection connection, String database) throws SQLException;

    /** Perché la richiesta non può partire; vuoto se può. */
    List<Explanation> problems(Overview overview, Request request);

    /** Se quella cartella esiste sul server; vuoto se non si può sapere. */
    default Optional<Boolean> folderExists(Connection connection, String folder) {
        return Optional.empty();
    }

    /** La percentuale del backup o della verifica in corso su quel database, se il server la dice. */
    Optional<Integer> percent(Connection connection, String database) throws SQLException;
}

package deer.client.db.admin;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * I file che il server tiene come righe di una tabella, sfogliati e trasferiti a flusso: mai tutto il file in
 * memoria. {@code running} riceve l'istruzione in corso, per annullarla da un altro thread.
 */
public interface FileStore {
    /**
     * @param id l'identificativo della riga
     * @param path il percorso dentro la tabella
     * @param folder vero per una cartella
     * @param size i byte, 0 per le cartelle
     */
    record Entry(String id, String path, boolean folder, long size, String created, String written) {
        public String name() {
            return path.substring(Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/')) + 1);
        }
    }

    /** Perché la funzione non c'è su questo server; vuoto se c'è. */
    Optional<deer.client.core.Explanation> unavailable(Connection connection) throws SQLException;

    List<Entry> list(Connection connection, String schema, String table) throws SQLException;

    /**
     * Carica un file in una cartella ({@code null} è la radice); se {@code replace} non è {@code null} ne
     * sovrascrive il contenuto. Un'istruzione sola: annullata o fallita non lascia niente.
     */
    void upload(Connection connection, String schema, String table, Entry folder, Entry replace, String name,
            InputStream data, long length, Consumer<Statement> running) throws SQLException;

    void download(Connection connection, String schema, String table, Entry file, OutputStream out,
            Consumer<Statement> running) throws SQLException, IOException;

    void delete(Connection connection, String schema, String table, Entry entry) throws SQLException;

    /** Quanti file della tabella sono aperti da fuori; 0 se il server non lo dice. */
    int openHandles(Connection connection, String schema, String table) throws SQLException;

    /** Il file da scrivere nella cartella scelta: un nome che uscirebbe dalla cartella si rifiuta. */
    static Path target(Path folder, String name) {
        Path file = name.isBlank() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.equals(".")
                || name.equals("..") ? null : folder.resolve(name).normalize();
        if (file == null || !folder.normalize().equals(file.getParent())) {
            throw new IllegalArgumentException(name);
        }
        return file;
    }
}

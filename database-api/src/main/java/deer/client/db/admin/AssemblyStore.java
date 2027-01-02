package deer.client.db.admin;

import deer.client.core.Explanation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Assembly registrati nel server da un file dell'utente, ed esportati tali e quali. Nessuno allenta la sicurezza. */
public interface AssemblyStore {
    /**
     * @param statement l'istruzione da mostrare ed eseguire su conferma
     * @param notes firma, attendibilità e perché il server rifiuterebbe il file, con la correzione
     * @param trustScript lo script per dichiararlo attendibile, da aprire nell'editor; vuoto se non serve
     */
    record Check(String statement, List<Explanation> notes, String trustScript) {}

    /** Le verifiche prima di registrare ({@code update} falso) o aggiornare un assembly. */
    Check check(Connection connection, String name, byte[] content, boolean update) throws SQLException;

    /** Il contenuto registrato, byte per byte. */
    byte[] content(Connection connection, String name) throws SQLException;
}

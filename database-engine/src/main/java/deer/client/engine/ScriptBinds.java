package deer.client.engine;

import java.sql.CallableStatement;
import java.sql.SQLException;

/** I parametri di uno script legati a un'istruzione: si impostano prima e le uscite si leggono subito dopo. */
public interface ScriptBinds {
    /** L'istruzione con un {@code ?} per parametro. */
    String sql();

    void set(CallableStatement statement) throws SQLException;

    void read(CallableStatement statement) throws SQLException;
}

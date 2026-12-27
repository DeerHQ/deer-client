package deer.client.db;

import java.sql.SQLException;

/**
 * Un errore del database o del collegamento, con un messaggio da mostrare.
 * Il messaggio non contiene mai credenziali.
 */
public class DatabaseException extends Exception {
    private static final long serialVersionUID = 1L;
    private final String sqlState;
    private final int vendorCode;

    public DatabaseException(String message) {
        this(message, null, 0, null);
    }

    public DatabaseException(String message, Throwable cause) {
        this(message, null, 0, cause);
    }

    public DatabaseException(String message, String sqlState, int vendorCode, Throwable cause) {
        super(message, cause);
        this.sqlState = sqlState;
        this.vendorCode = vendorCode;
    }

    public static DatabaseException of(SQLException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return new DatabaseException(message.strip(), e.getSQLState(), e.getErrorCode(), e);
    }

    public String sqlState() {
        return sqlState;
    }

    public int vendorCode() {
        return vendorCode;
    }
}

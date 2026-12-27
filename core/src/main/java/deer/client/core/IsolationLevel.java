package deer.client.core;

import java.sql.Connection;

/** Livello di isolamento delle transazioni di una connessione. */
public enum IsolationLevel {
    /** Quello predefinito del driver: non si imposta nulla. */
    DEFAULT(-1),
    /** Letture sporche permesse. */
    READ_UNCOMMITTED(Connection.TRANSACTION_READ_UNCOMMITTED),
    /** Solo dati confermati. */
    READ_COMMITTED(Connection.TRANSACTION_READ_COMMITTED),
    /** Le righe già lette non cambiano. */
    REPEATABLE_READ(Connection.TRANSACTION_REPEATABLE_READ),
    /** Le transazioni si comportano come se fossero in fila. */
    SERIALIZABLE(Connection.TRANSACTION_SERIALIZABLE);

    private final int jdbcLevel;

    IsolationLevel(int jdbcLevel) {
        this.jdbcLevel = jdbcLevel;
    }

    /**
     * La costante di {@link Connection}.
     *
     * @return per esempio {@link Connection#TRANSACTION_SERIALIZABLE}; -1 per {@link #DEFAULT}
     */
    public int jdbcLevel() {
        return jdbcLevel;
    }

    /**
     * Il livello che corrisponde a una costante JDBC.
     *
     * @param level la costante letta da {@link Connection#getTransactionIsolation()}
     * @return il livello, {@link #DEFAULT} se la costante non è nota
     */
    public static IsolationLevel ofJdbc(int level) {
        for (IsolationLevel l : values()) {
            if (l.jdbcLevel == level) {
                return l;
            }
        }
        return DEFAULT;
    }
}

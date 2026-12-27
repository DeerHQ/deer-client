package deer.client.driver.oracle;

import deer.client.db.MetaNode;
import deer.client.db.ServerMessage;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * L'output di {@code DBMS_OUTPUT} per l'editor, e le righe stimate di una
 * tabella. Le righe si leggono a blocchi con {@code DBMS_OUTPUT.GET_LINES}
 * dentro un blocco anonimo che le unisce in un CLOB: così basta JDBC
 * standard, senza le classi del driver per i parametri di tipo array.
 */
final class OracleServerOutput {
    /** Righe chieste a ogni chiamata di {@code GET_LINES}. */
    static final int BATCH = 1000;
    /** Righe lette al massimo dopo un'istruzione. */
    static final int MAX_LINES = 20_000;

    /** Accende il buffer, senza limite di dimensione. */
    static final String ENABLE = "BEGIN DBMS_OUTPUT.ENABLE(NULL); END;";

    /**
     * Il blocco che legge fino a {@code ?} messaggi e restituisce il testo e quanti erano. Davanti a ogni messaggio
     * c'è la sua lunghezza, {@code 12:}, perché un messaggio può contenere degli a capo. Si conta con
     * {@code LENGTH2}: un CLOB, come Java, conta due unità per un carattere supplementare, {@code LENGTH} una.
     */
    static final String GET_LINES = """
            DECLARE
              l DBMS_OUTPUT.CHARARR;
              n INTEGER := ?;
              buf CLOB;
              prefix VARCHAR2(10);
            BEGIN
              DBMS_OUTPUT.GET_LINES(l, n);
              DBMS_LOB.CREATETEMPORARY(buf, TRUE);
              FOR i IN 1 .. n LOOP
                prefix := TO_CHAR(NVL(LENGTH2(l(i)), 0)) || ':';
                DBMS_LOB.WRITEAPPEND(buf, LENGTH(prefix), prefix);
                IF l(i) IS NOT NULL THEN
                  DBMS_LOB.WRITEAPPEND(buf, LENGTH2(l(i)), l(i));
                END IF;
              END LOOP;
              ? := buf;
              ? := n;
            END;""";

    private OracleServerOutput() {}

    static void enable(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute(ENABLE);
        }
    }

    static List<ServerMessage> read(Connection connection) throws SQLException {
        List<ServerMessage> out = new ArrayList<>();
        try (CallableStatement cs = connection.prepareCall(GET_LINES)) {
            while (out.size() < MAX_LINES) {
                cs.setInt(1, BATCH);
                cs.registerOutParameter(2, Types.CLOB);
                cs.registerOutParameter(3, Types.INTEGER);
                cs.execute();
                int n = cs.getInt(3);
                String text = cs.getString(2);
                out.addAll(lines(text, n));
                if (n < BATCH) {
                    break;
                }
            }
        }
        return out;
    }

    /**
     * I messaggi di un blocco letto.
     *
     * @param text il testo del blocco, come lo scrive {@link #GET_LINES}
     * @param n quanti messaggi contiene
     * @return i messaggi, ognuno con i suoi a capo
     */
    static List<ServerMessage> lines(String text, int n) {
        List<ServerMessage> out = new ArrayList<>();
        if (n <= 0 || text == null) {
            return out;
        }
        int at = 0;
        for (int i = 0; i < n; i++) {
            int colon = text.indexOf(':', at);
            int end = colon + 1 + Integer.parseInt(text, at, colon, 10);
            out.add(new ServerMessage(ServerMessage.Kind.OUTPUT, text.substring(colon + 1, end)));
            at = end;
        }
        return out;
    }

    static OptionalLong tableRows(Connection connection, MetaNode table) throws SQLException {
        String owner = table.schema() == null || table.schema().isEmpty() ? null : table.schema();
        try (PreparedStatement ps = connection.prepareStatement("SELECT num_rows FROM all_tables "
                + "WHERE owner IN (NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')), UPPER(?)) "
                + "AND table_name IN (?, UPPER(?))")) {
            ps.setString(1, owner);
            ps.setString(2, owner);
            ps.setString(3, table.name());
            ps.setString(4, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(n);
                }
            }
        }
        return OptionalLong.empty();
    }
}

package deer.client.driver.postgresql;

import deer.client.db.BulkInsert;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * L'importazione con {@code COPY … FROM STDIN}.
 *
 * <p>{@code COPY} non è sempre un {@code INSERT} più veloce: ignora le regole,
 * non scrive nelle viste aggiornabili, è rifiutato con la sicurezza per riga,
 * mette il valore del file in una colonna {@code GENERATED ALWAYS AS IDENTITY}
 * e conta come un'istruzione sola per {@code statement_timeout}. In questi
 * casi, con un tipo che {@link CopyText} non scrive e su un server che non è
 * PostgreSQL 12 o successivo, {@link #open} non rende nulla.
 *
 * <p>Le classi del driver si chiamano per nome, come in
 * {@link PostgresResultTypes}.
 */
final class PostgresCopy implements BulkInsert {
    /** I byte mandati al driver per volta. */
    private static final int CHUNK = 1 << 16;

    /** Una riga per colonna della tabella, e nessuna se {@code COPY} qui non va bene. */
    private static final String CHECK = "SELECT a.attname, t.typname FROM pg_catalog.pg_class c "
            + "JOIN pg_catalog.pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped "
            + "JOIN pg_catalog.pg_type t ON t.oid = a.atttypid "
            + "AND t.typnamespace = 'pg_catalog'::pg_catalog.regnamespace "
            + "WHERE c.oid = pg_catalog.to_regclass(?) AND c.relkind IN ('r', 'p') "
            + "AND NOT c.relhasrules AND NOT c.relrowsecurity "
            + "AND a.attidentity <> 'a' AND a.attgenerated = '' "
            + "AND pg_catalog.current_setting('statement_timeout') = '0' "
            + "AND pg_catalog.current_setting('client_encoding') = 'UTF8' "
            + "AND pg_catalog.version() LIKE 'PostgreSQL %' "
            + "AND pg_catalog.version() !~* '(greenplum|redshift|-yb-)'";

    /** I metodi del driver, cercati una volta per class loader. */
    private record Driver(Class<?> connection, Method copyApi, Method cancelQuery, Method copyIn, Method write,
            Method end, Method cancel, Method active) {
        static Driver find(ClassLoader loader) throws ReflectiveOperationException {
            Class<?> conn = Class.forName("org.postgresql.PGConnection", false, loader);
            Class<?> manager = Class.forName("org.postgresql.copy.CopyManager", false, loader);
            Class<?> in = Class.forName("org.postgresql.copy.CopyIn", false, loader);
            return new Driver(conn, conn.getMethod("getCopyAPI"), conn.getMethod("cancelQuery"),
                    manager.getMethod("copyIn", String.class),
                    in.getMethod("writeToCopy", byte[].class, int.class, int.class), in.getMethod("endCopy"),
                    in.getMethod("cancelCopy"), in.getMethod("isActive"));
        }
    }

    private final Driver driver;
    private final Object connection;
    private final Object copy;
    private final CopyText.Kind[] kinds;
    private final CopyText text = new CopyText();

    private PostgresCopy(Driver driver, Object connection, Object copy, CopyText.Kind[] kinds) {
        this.driver = driver;
        this.connection = connection;
        this.copy = copy;
        this.kinds = kinds;
    }

    static Optional<BulkInsert> open(Connection connection, String table, List<String> columns,
            UnaryOperator<String> quote) throws SQLException {
        if (connection.getMetaData().getDatabaseMajorVersion() < 12) {
            return Optional.empty();
        }
        Driver driver;
        try {
            // Il driver sta nel class loader della connessione, non per forza in quello del plugin.
            driver = Driver.find(connection.unwrap(Connection.class).getClass().getClassLoader());
        } catch (ReflectiveOperationException e) {
            return Optional.empty();
        }
        CopyText.Kind[] kinds = kinds(connection, table, columns);
        if (kinds == null) {
            return Optional.empty();
        }
        String sql = "COPY " + table + " (" + String.join(", ", columns.stream().map(quote).toList())
                + ") FROM STDIN";
        Object pg = connection.unwrap(driver.connection());
        Object copy = call(driver.copyIn(), call(driver.copyApi(), pg), sql);
        return Optional.of(new PostgresCopy(driver, pg, copy, kinds));
    }

    /** Come si scrive ogni colonna, o {@code null} se per una {@code COPY} non va bene. */
    private static CopyText.Kind[] kinds(Connection connection, String table, List<String> columns)
            throws SQLException {
        Map<String, String> types = new HashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(CHECK)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    types.put(rs.getString(1), rs.getString(2));
                }
            }
        }
        CopyText.Kind[] kinds = new CopyText.Kind[columns.size()];
        for (int i = 0; i < kinds.length; i++) {
            String type = types.get(columns.get(i));
            kinds[i] = type == null ? null : CopyText.Kind.of(type);
            if (kinds[i] == null) {
                return null;
            }
        }
        return kinds;
    }

    @Override
    public boolean row(List<Object> values) throws SQLException {
        if (!text.row(kinds, values)) {
            return false;
        }
        if (text.length() >= CHUNK) {
            send();
        }
        return true;
    }

    private void send() throws SQLException {
        call(driver.write(), copy, text.bytes(), 0, text.length());
        text.clear();
    }

    @Override
    public long finish() throws SQLException {
        if (text.length() > 0) {
            send();
        }
        return (Long) call(driver.end(), copy);
    }

    @Override
    public void cancel() throws SQLException {
        call(driver.cancelQuery(), connection);
    }

    @Override
    public void close() {
        try {
            if ((Boolean) call(driver.active(), copy)) {
                call(driver.cancel(), copy);
            }
        } catch (SQLException e) {
            // Il server risponde sempre con un errore a un caricamento abbandonato: chi chiama annulla la transazione.
        }
    }

    private static Object call(Method method, Object target, Object... args) throws SQLException {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SQLException sql) {
                throw sql;
            }
            throw new SQLException("COPY non riuscito nel driver", e.getCause());
        } catch (IllegalAccessException e) {
            throw new SQLException("COPY non raggiungibile nel driver", e);
        }
    }
}

package deer.client.driver.duckdb;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.concurrent.locks.Lock;

/**
 * DuckDB JDBC 2.0.1.0 legge gli ENUM con l'UTF-8 modificato di JNI, che perde
 * i caratteri supplementari. Il cast nativo usato da getString per i tipi
 * composti conserva il testo. Lo si usa sullo stesso blocco di righe, con
 * gli stessi lucchetti e la stessa cache del driver, fino a una sua correzione.
 */
final class DuckDbEnumText {
    private static final ClassValue<Access> ACCESS = new ClassValue<>() {
        @Override
        protected Access computeValue(Class<?> metadata) {
            try {
                return new Access(metadata.getClassLoader());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    };

    private DuckDbEnumText() {}

    static String read(ResultSet row, int column, Class<?> metadata) throws SQLException {
        try {
            Access access = ACCESS.get(metadata);
            return access.text(row.unwrap(access.resultType), column - 1);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof SQLException sql) {
                throw sql;
            }
            throw unreadable(e.getCause());
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw unreadable(e);
        }
    }

    private static SQLException unreadable(Throwable cause) {
        return new ExplainedSQLException(Explanation.of(DuckDbProblem.ENUM_READ), cause);
    }

    private static final class Access {
        private final Class<? extends ResultSet> resultType;
        private final Field connection;
        private final Field connectionRef;
        private final Field connectionLock;
        private final Field resultRef;
        private final Field resultLock;
        private final Field chunk;
        private final Field rowIndex;
        private final Field strings;
        private final Method castResult;

        private Access(ClassLoader loader) throws ReflectiveOperationException {
            resultType = Class.forName("org.duckdb.DuckDBResultSet", false, loader).asSubclass(ResultSet.class);
            connection = field(resultType, "conn");
            connectionRef = field(connection.getType(), "connRef");
            connectionLock = field(connection.getType(), "connRefLock");
            resultRef = field(resultType, "resultRef");
            resultLock = field(resultType, "resultRefLock");
            chunk = field(resultType, "currentChunk");
            rowIndex = field(resultType, "chunkIdx");
            strings = field(chunk.getType().componentType(), "string_data");
            Class<?> nativeDriver = Class.forName("org.duckdb.DuckDBNative", false, loader);
            castResult = nativeDriver.getDeclaredMethod("duckdb_jdbc_cast_result_to_strings",
                    ByteBuffer.class, ByteBuffer.class, long.class);
            castResult.setAccessible(true);
        }

        private String text(ResultSet row, int column) throws ReflectiveOperationException, SQLException {
            Object vector = ((Object[]) chunk.get(row))[column];
            String[] values = (String[]) strings.get(vector);
            if (values == null) {
                values = castChunk(row, column, vector);
            }
            return values[rowIndex.getInt(row) - 1];
        }

        private String[] castChunk(ResultSet row, int column, Object vector)
                throws ReflectiveOperationException, SQLException {
            Connection conn = (Connection) connection.get(row);
            Lock connLock = (Lock) connectionLock.get(conn);
            Lock rowsLock = (Lock) resultLock.get(row);
            connLock.lock();
            try {
                rowsLock.lock();
                try {
                    if (conn.isClosed() || row.isClosed()) {
                        throw unreadable(null);
                    }
                    String[] values = (String[]) strings.get(vector);
                    if (values == null) {
                        values = (String[]) castResult.invoke(null, resultRef.get(row), connectionRef.get(conn),
                                (long) column);
                        strings.set(vector, values);
                    }
                    return values;
                } finally {
                    rowsLock.unlock();
                }
            } finally {
                connLock.unlock();
            }
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
    }
}

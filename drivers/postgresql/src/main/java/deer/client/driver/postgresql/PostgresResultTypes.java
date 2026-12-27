package deer.client.driver.postgresql;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * I nomi dei tipi delle colonne di un risultato, senza il catalogo.
 *
 * <p>{@code ResultSetMetaData.getColumnTypeName} di pgJDBC, per dire
 * {@code serial} al posto di {@code int4}, chiede a {@code pg_attribute} e
 * {@code pg_attrdef} se la colonna si incrementa da sola: una query al
 * server la prima volta che una connessione vede una tabella. Il tipo vero
 * della colonna sta già nella descrizione del risultato che il server ha
 * mandato (l'OID), e la connessione ne conosce il nome: qui si legge quello.
 * Il nome è quello di {@code getColumnTypeName}, salvo {@code int2},
 * {@code int4} e {@code int8} dove quello direbbe {@code smallserial},
 * {@code serial} e {@code bigserial}.
 *
 * <p>Le classi del driver si chiamano per nome: il plugin non si compila
 * contro pgJDBC, che è una dipendenza della sola esecuzione. Se il driver
 * caricato non ha questi metodi, chi chiama riceve un errore e legge i
 * metadati nel modo di sempre.
 */
final class PostgresResultTypes {
    private PostgresResultTypes() {}

    /** I tre metodi del driver, cercati una volta sola. */
    private record Driver(Class<?> resultSet, Method columnOid, Class<?> connection, Method typeInfo,
            Method typeName) {
        static Driver find(ClassLoader loader) throws ReflectiveOperationException {
            Class<?> rs = Class.forName("org.postgresql.jdbc.PgResultSet", false, loader);
            Class<?> conn = Class.forName("org.postgresql.core.BaseConnection", false, loader);
            Class<?> types = Class.forName("org.postgresql.core.TypeInfo", false, loader);
            return new Driver(rs, rs.getMethod("getColumnOID", int.class), conn, conn.getMethod("getTypeInfo"),
                    types.getMethod("getPGType", int.class));
        }
    }

    private static volatile Driver driver;

    /** Un nome per colonna, nell'ordine del risultato. */
    static List<String> names(ResultSet rs) throws SQLException {
        try {
            Connection jdbc = rs.getStatement().getConnection();
            Driver d = driver;
            if (d == null || !jdbc.isWrapperFor(d.connection())) {
                // Il driver sta nel class loader della connessione, non per forza in quello del plugin.
                Connection real = jdbc.unwrap(Connection.class);
                d = Driver.find(real.getClass().getClassLoader());
                driver = d;
            }
            Object pg = rs.unwrap(d.resultSet());
            Object types = d.typeInfo().invoke(jdbc.unwrap(d.connection()));
            int count = rs.getMetaData().getColumnCount();
            List<String> out = new ArrayList<>(count);
            for (int i = 1; i <= count; i++) {
                Object name = d.typeName().invoke(types, d.columnOid().invoke(pg, i));
                if (!(name instanceof String s) || s.isEmpty()) {
                    throw new SQLException("tipo sconosciuto per la colonna " + i);
                }
                out.add(s);
            }
            return out;
        } catch (InvocationTargetException e) {
            throw new SQLException("tipi del risultato non letti dal driver", e.getCause());
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new SQLException("tipi del risultato non letti dal driver", e);
        }
    }
}

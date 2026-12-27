package deer.client.driver.clickhouse;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Il modello dello schema chiede le chiavi al driver una volta per lo schema,
 * con la tabella {@code null}, e non una volta per tabella. Il driver
 * qui è finto: dà tre tabelle e nessuna colonna, e annota le chiamate. Che il
 * driver vero dia con la tabella {@code null} le stesse chiavi lo prova
 * {@code LiveCatalogScaleTest} sul motore vero.
 */
class ClickHouseModelloSchemaTest {
    @Test
    void leChiaviSiChiedonoUnaVoltaPerLoSchema() throws Exception {
        List<String> calls = new ArrayList<>();
        var model = new ClickHousePlugin().schemaModel(connection(calls), null, "negozio");
        assertEquals(3, model.size());
        assertEquals(List.of("getTables", "getColumns", "getPrimaryKeys null", "getImportedKeys null"), calls);
    }

    /** Una connessione finta: tre tabelle, e risultati vuoti per tutto il resto. */
    private static Connection connection(List<String> calls) {
        DatabaseMetaData md = (DatabaseMetaData) Proxy.newProxyInstance(DatabaseMetaData.class.getClassLoader(),
                new Class<?>[] {DatabaseMetaData.class}, (p, m, a) -> switch (m.getName()) {
                    case "getTables" -> {
                        calls.add("getTables");
                        yield rows(List.of(table("t1"), table("t2"), table("t3")));
                    }
                    case "getColumns" -> {
                        calls.add("getColumns");
                        yield rows(List.of());
                    }
                    case "getPrimaryKeys", "getImportedKeys" -> {
                        calls.add(m.getName() + " " + a[2]);
                        yield rows(List.of());
                    }
                    default -> throw new UnsupportedOperationException(m.getName());
                });
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (p, m, a) -> switch (m.getName()) {
                    case "getMetaData" -> md;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    private static Map<String, Object> table(String name) {
        return Map.of("TABLE_NAME", name, "TABLE_TYPE", "TABLE", "REMARKS", "");
    }

    /** Un risultato con le righe date, letto per nome di colonna. */
    private static ResultSet rows(List<Map<String, Object>> rows) {
        Iterator<Map<String, Object>> it = rows.iterator();
        Object[] current = new Object[1];
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class},
                (p, m, a) -> switch (m.getName()) {
                    case "next" -> {
                        boolean more = it.hasNext();
                        current[0] = more ? it.next() : null;
                        yield more;
                    }
                    case "getString" -> {
                        @SuppressWarnings("unchecked")
                        Object v = ((Map<String, Object>) current[0]).get((String) a[0]);
                        yield v == null ? null : v.toString();
                    }
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }
}

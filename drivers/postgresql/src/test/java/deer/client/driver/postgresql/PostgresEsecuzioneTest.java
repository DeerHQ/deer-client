package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ServerMessage;
import java.sql.SQLWarning;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/** Stime e output del server di PostgreSQL, senza un server: il piano JSON e la catena di avvisi. */
class PostgresEsecuzioneTest {

    @Test
    void dUnaModificaContaIlNodoSottoModifyTable() {
        String json = """
                [{"Plan": {"Node Type": "ModifyTable", "Operation": "Update", "Plan Rows": 0,
                  "Plans": [{"Node Type": "Seq Scan", "Relation Name": "ordini", "Plan Rows": 3310,
                  "Filter": "(importo > 10)"}]}}]""";
        assertEquals(OptionalLong.of(3310), PostgresExecution.estimatedRows(json));
    }

    @Test
    void dUnaLetturaContaIlNodoInCima() {
        String json = "[{\"Plan\": {\"Node Type\": \"Seq Scan\", \"Plan Rows\": 1.2e3}}]";
        assertEquals(OptionalLong.of(1200), PostgresExecution.estimatedRows(json));
        assertEquals(OptionalLong.empty(), PostgresExecution.estimatedRows("[]"));
        assertEquals(OptionalLong.empty(), PostgresExecution.estimatedRows(null));
    }

    @Test
    void raiseNoticeArrivaDallaCatenaDegliAvvisiEIlDdlETransazionale() throws Exception {
        PostgresPlugin plugin = new PostgresPlugin();
        assertTrue(plugin.transactionalDdl());
        SQLWarning notice = new SQLWarning("ciao dal blocco", "00000");
        var statement = (java.sql.Statement) java.lang.reflect.Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {java.sql.Statement.class},
                (proxy, method, args) -> method.getName().equals("getWarnings") ? notice : null);
        assertEquals(List.of(new ServerMessage(ServerMessage.Kind.NOTICE, "ciao dal blocco")),
                plugin.serverOutput(null, statement));
        assertEquals("SELECT * FROM t\nLIMIT 50", plugin.limitQuery("SELECT * FROM t;", 50));
    }
}

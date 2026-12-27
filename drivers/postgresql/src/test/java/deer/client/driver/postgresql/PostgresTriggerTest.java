package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import org.junit.jupiter.api.Test;

/** «Elimina» su un trigger: PostgreSQL e CockroachDB vogliono {@code ON tabella}. */
class PostgresTriggerTest {
    private static final MetaNode TRIGGER =
            new MetaNode(MetaKind.TRIGGER, "tocca", null, "public", null, null, "clienti", true);

    @Test
    void ilDropDiUnTriggerNominaLaTabella() {
        for (PostgresPlugin plugin : new PostgresPlugin[] {new PostgresPlugin(), new CockroachPlugin()}) {
            assertEquals("DROP TRIGGER \"tocca\" ON \"public\".\"clienti\";", plugin.dropSql(TRIGGER, false));
            assertEquals("DROP TRIGGER \"tocca\" ON \"public\".\"clienti\" CASCADE;",
                    plugin.dropSql(TRIGGER, true));
        }
    }

    @Test
    void ilTriggerDiEventoNonHaTabella() {
        MetaNode event = new MetaNode(MetaKind.TRIGGER, "guardia", null, null, null, null, "ddl_command_end", true);
        assertEquals("DROP EVENT TRIGGER \"guardia\";", new PostgresPlugin().dropSql(event, false));
    }
}

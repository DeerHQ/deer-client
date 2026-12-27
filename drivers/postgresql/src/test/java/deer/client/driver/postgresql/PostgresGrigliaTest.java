package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ValueKind;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class PostgresGrigliaTest {

    @Test
    void ilTestoDiUnEnumeratoVaAlServerSenzaTipoQuelloDiUnVarcharNo() {
        PostgresPlugin pg = new PostgresPlugin();
        for (String type : List.of("umore", "\"altro\".\"umore\"")) {
            assertTrue(pg.untypedText(column(Types.VARCHAR, type)), type);
        }
        assertTrue(pg.untypedText(column(Types.DISTINCT, "dominio")), "un dominio può essere su un enumerato");
        for (String type : List.of("varchar", "text", "name")) {
            assertFalse(pg.untypedText(column(Types.VARCHAR, type)), type);
        }
        assertFalse(pg.untypedText(column(Types.CHAR, "bpchar")));
        assertFalse(pg.untypedText(column(Types.INTEGER, "int4")));
    }

    private static ColumnDef column(int jdbcType, String type) {
        return new ColumnDef("c", type, jdbcType, 0, 0, true, null, false, "", 1);
    }

    @Test
    void gliArraySiRiconosconoDalNomeDelTipoConIlTrattino() {
        PostgresPlugin pg = new PostgresPlugin();
        assertEquals(ValueKind.ARRAY, pg.valueKind(Types.OTHER, "_text"));
        assertEquals(ValueKind.ARRAY, pg.valueKind(Types.ARRAY, "_int4"));
        assertEquals(ValueKind.UUID, pg.valueKind(Types.OTHER, "uuid"));
        assertEquals(ValueKind.INTERVAL, pg.valueKind(Types.OTHER, "interval"));
        assertEquals(ValueKind.JSON, pg.valueKind(Types.OTHER, "jsonb"));
        assertEquals(ValueKind.PLAIN, pg.valueKind(Types.VARCHAR, "varchar"));
    }

    @Test
    void iTipiEnumeratiSiLeggonoDaPgEnumConParametri() {
        String sql = PostgresPlugin.ENUM_VALUES_SQL;
        assertTrue(sql.contains("pg_enum") && sql.contains("enumsortorder"));
        assertEquals(3, sql.chars().filter(c -> c == '?').count(), "tabella e schema sono parametri");
    }

    @Test
    void laQueryDelleDescrizioniUsaIlDialetto() {
        String sql = new PostgresPlugin().lookupQuery(new MetaNode(MetaKind.TABLE, "clienti", null, "vendite", null,
                null, "", false), List.of("id"), "nome", 3);
        assertEquals("SELECT \"id\", \"nome\" FROM \"vendite\".\"clienti\" WHERE \"id\" IN (?, ?, ?)", sql);
    }
}

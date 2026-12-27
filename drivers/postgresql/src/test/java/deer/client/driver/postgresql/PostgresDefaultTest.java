package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import java.sql.Types;
import org.junit.jupiter.api.Test;

/** Un predefinito letto dal catalogo e lo stesso scritto a mano, senza database. */
class PostgresDefaultTest {
    private final PostgresPlugin plugin = new PostgresPlugin();

    private boolean same(String type, String read, String written) {
        return plugin.sameDefault(new ColumnDef("c", type, Types.OTHER, 0, 0, true, read, false, "", 1), written);
    }

    @Test
    void ilCastAlTipoDellaColonnaNonConta() {
        assertTrue(same("varchar", "'nuovo'::character varying", "'nuovo'"));
        assertTrue(same("varchar", "'nuovo'::character varying", "'nuovo'::varchar"));
        assertTrue(same("bpchar", "'ab'::bpchar", "'ab'"));
        assertTrue(same("text", "'l''altro'::text", "'l''altro'"));
        assertTrue(same("int4", "'-1'::integer", "-1"));
        assertTrue(same("timestamp", "'2020-01-01 10:00:00'::timestamp without time zone", "'2020-01-01 10:00:00'"));
        assertTrue(same("varchar", "NULL::character varying", "null"));
        assertTrue(same("bool", "false", "FALSE"));
        assertTrue(same("varchar", null, ""));
    }

    @Test
    void ilTestoTraGliApiciEUnAltroTipoContano() {
        assertFalse(same("varchar", "'MILANO'::character varying", "'milano'"));
        assertFalse(same("varchar", "'a::b'::character varying", "'a'"));
        assertFalse(same("varchar", "'1'::character varying", "1"));
        assertFalse(same("varchar", "'now'::text", "'now'"));
        assertFalse(same("varchar", "'a'::character varying", null));
        assertFalse(same("varchar", "('a'::text || 'b'::text)", "'a'"));
    }
}

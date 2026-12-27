package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le istruzioni per le colonne con una sequenza propria o calcolate, senza database. */
class PostgresGenerationTest {
    private final PostgresPlugin plugin = new PostgresPlugin();
    private final MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "dest", null, null, "", false);

    private static ColumnDef id(String type, String defaultValue, String generation) {
        return new ColumnDef("id", type, Types.INTEGER, 10, 0, false, defaultValue, true, "", 1, generation);
    }

    @Test
    void unaTabellaNuovaHaLaSuaSequenza() {
        ColumnDef c = id("int4", "nextval('ordini_id_seq'::regclass)", "SERIAL");
        assertEquals("CREATE TABLE \"dest\".\"ordini\" (\n    \"id\" serial NOT NULL,\n    PRIMARY KEY (\"id\")\n);\n",
                plugin.createTableSql(new TableInfo(ordini, List.of(c), List.of("id"), List.of(), List.of(), "")));
        assertEquals("\"id\" bigserial NOT NULL", plugin.columnDefinition(id("int8", null, "SERIAL")));
        assertEquals("\"id\" smallserial NOT NULL", plugin.columnDefinition(id("int2", null, "SERIAL")));
        assertEquals("\"id\" int4 GENERATED ALWAYS AS IDENTITY NOT NULL",
                plugin.columnDefinition(id("int4", null, "GENERATED ALWAYS AS IDENTITY")));
    }

    @Test
    void dueColonneConLaPropriaSequenzaNonCambiano() {
        assertEquals("", plugin.alterColumnSql(ordini, id("int4", "nextval('dest.ordini_id_seq'::regclass)", "SERIAL"),
                id("int4", "nextval('ordini_id_seq'::regclass)", "SERIAL")));
    }

    @Test
    void ilTipoPiuGrandeCambiaAncheLaSequenzaDellaDestinazione() {
        assertEquals("""
                ALTER TABLE "dest"."ordini" ALTER COLUMN "id" TYPE int8 USING "id"::int8;
                ALTER SEQUENCE dest."Vecchia_id_seq" AS bigint INCREMENT BY 1 NO MINVALUE NO MAXVALUE START WITH 1 \
                CACHE 1 NO CYCLE;""",
                plugin.alterColumnSql(ordini, id("int4", "nextval('dest.\"Vecchia_id_seq\"'::regclass)", "SERIAL"),
                        id("int8", "nextval('ordini_id_seq'::regclass)", "SERIAL")));
    }

    @Test
    void senzaSequenzaProprieLeIstruzioniSonoQuelleDiPrima() {
        assertEquals("\"id\" int4 DEFAULT nextval('comune'::regclass) NOT NULL",
                plugin.columnDefinition(id("int4", "nextval('comune'::regclass)", "")));
        assertEquals("ALTER TABLE \"dest\".\"ordini\" ALTER COLUMN \"id\" SET DEFAULT 2;",
                plugin.alterColumnSql(ordini, id("int4", "1", ""), id("int4", "2", "")));
    }

    /** Com'è letta dal solo driver, dove la formula è il predefinito, se {@code generation} è vuoto. */
    private static ColumnDef totale(String type, String formula, String generation) {
        return new ColumnDef("totale", type, Types.INTEGER, 10, 0, true, formula, false, "", 4, true, generation);
    }

    @Test
    void unaColonnaCalcolataNonDiventaUnPredefinito() {
        String expected = "\"totale\" int4 GENERATED ALWAYS AS ((prezzo * pezzi)) STORED";
        assertEquals(expected, plugin.columnDefinition(totale("int4", "(prezzo * pezzi)", "")));
        assertEquals(expected, plugin.columnDefinition(totale("int4", "(prezzo * pezzi)",
                "GENERATED ALWAYS AS ((prezzo * pezzi)) STORED")));
        assertTrue(plugin.writesComputed(totale("int4", "10", "")));
        assertFalse(plugin.writesComputed(totale("int4", null, "")), "senza formula non si sa che cosa scrivere");
    }

    @Test
    void unaColonnaCalcolataSiCambiaDoveSiPuoESeNoSiRifa() {
        ColumnDef plain = new ColumnDef("totale", "int4", Types.INTEGER, 10, 0, false, "10", false, "", 4);
        ColumnDef ten = totale("int4", "10", "");
        String drop = "ALTER TABLE \"dest\".\"ordini\" DROP COLUMN \"totale\";\n";
        String add = "ALTER TABLE \"dest\".\"ordini\" ADD COLUMN \"totale\" int4 GENERATED ALWAYS AS (";
        assertEquals(drop + add + "10) STORED;", plugin.alterColumnSql(ordini, plain, ten));
        assertEquals(drop + add + "11) STORED;", plugin.alterColumnSql(ordini, ten, totale("int4", "11", "")));
        assertEquals("", plugin.alterColumnSql(ordini, ten, totale("int4", "10",
                "GENERATED ALWAYS AS (10) STORED")));
        assertEquals("ALTER TABLE \"dest\".\"ordini\" ALTER COLUMN \"totale\" TYPE int8;",
                plugin.alterColumnSql(ordini, ten, totale("int8", "10", "")));
        assertEquals("""
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale" DROP EXPRESSION;
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale" SET NOT NULL;
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale" SET DEFAULT 10;""",
                plugin.alterColumnSql(ordini, ten, plain));
    }

    /** {@code DROP EXPRESSION} non vale per una colonna virtuale, ma i valori restano, anche con un altro tipo. */
    @Test
    void unaColonnaVirtualeCheDiventaNormaleTieneISuoiValori() {
        ColumnDef plain = new ColumnDef("totale", "int8", Types.BIGINT, 19, 0, false, "10", false, "", 4);
        assertEquals("""
                ALTER TABLE "dest"."ordini" ADD COLUMN "totale_new" int8;
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale_new" TYPE int8 USING "totale"::int8;
                ALTER TABLE "dest"."ordini" DROP COLUMN "totale";
                ALTER TABLE "dest"."ordini" RENAME COLUMN "totale_new" TO "totale";
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale" SET NOT NULL;
                ALTER TABLE "dest"."ordini" ALTER COLUMN "totale" SET DEFAULT 10;""",
                plugin.alterColumnSql(ordini, totale("int4", "10", "GENERATED ALWAYS AS (10) VIRTUAL"), plain));
    }

    @Test
    void unaFormulaSiRifaSeCambiaIlTipoDiCioCheUsa() {
        ColumnDef c = totale("int4", "(prezzo * pezzi)", "");
        assertTrue(plugin.recreatesColumn(c, c, List.of("prezzo")));
        assertFalse(plugin.recreatesColumn(c, c, List.of("nota", "prezz")));
    }

    @Test
    void unIdentityRiceveUnNumeroSceltoSoloSeLoSiChiede() {
        assertEquals(" OVERRIDING SYSTEM VALUE", plugin.explicitValuesClause(List.of(
                id("int4", null, "GENERATED ALWAYS AS IDENTITY (INCREMENT BY 2)"))));
        assertEquals("", plugin.explicitValuesClause(List.of(id("int4", null, "GENERATED BY DEFAULT AS IDENTITY"),
                id("int4", null, "SERIAL"), totale("int4", "10", "GENERATED ALWAYS AS (10) STORED"))));
    }

    @Test
    void ilNomeDellaSequenzaSiAccorciaComeFaIlServer() {
        assertEquals("ordini_id_seq", PostgresGeneration.sequenceName("ordini", "id"));
        assertEquals("t".repeat(29) + "_" + "c".repeat(29) + "_seq",
                PostgresGeneration.sequenceName("t".repeat(60), "c".repeat(60)));
    }
}

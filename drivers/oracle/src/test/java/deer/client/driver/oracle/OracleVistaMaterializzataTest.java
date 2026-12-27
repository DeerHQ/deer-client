package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ExplainedArgumentException;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** «Salva» del sorgente di una vista materializzata: si toglie, si ricrea e si completa. */
class OracleVistaMaterializzataTest {
    private static final MetaNode VIEW = new MetaNode(MetaKind.MATERIALIZED_VIEW, "AGENDA", null, "ADA", null, null,
            "", false);
    private static final String ORIGINAL = """
            CREATE MATERIALIZED VIEW "ADA"."AGENDA" ("ID")
              REFRESH COMPLETE ON DEMAND
              AS SELECT id

            FROM clienti WHERE nota <> 'a;

            b';

            CREATE INDEX "ADA"."NOMI" ON "ADA"."AGENDA" ("ID");
            CREATE OR REPLACE TRIGGER "ADA"."T" before insert on agenda for each row begin null; end;
            /
            ALTER TRIGGER "ADA"."T" ENABLE;
            GRANT SELECT ON "ADA"."AGENDA" TO "LETTORI";
            """;

    private final OraclePlugin plugin = new OraclePlugin();

    @Test
    void siSostituisceConTuttoCioCheHaEQuellaDiPrimaPuoTornare() {
        var swap = plugin.sourceSwap(VIEW, ORIGINAL.replace("SELECT id", "SELECT id + 1"),
                SourceDefinition.of(ORIGINAL)).orElseThrow();

        assertEquals(6, swap.statements().size(), () -> String.join("\n---\n", swap.statements()));
        assertEquals("DROP MATERIALIZED VIEW \"ADA\".\"AGENDA\"", swap.drop());
        // La riga vuota nella query non la divide, e quella dentro il testo resta.
        assertTrue(swap.create().endsWith("SELECT id + 1\n\nFROM clienti WHERE nota <> 'a;\n\nb'"), swap.create());
        assertTrue(swap.complete().get(1).endsWith("begin null; end;"), swap.complete().get(1));
        assertEquals("GRANT SELECT ON \"ADA\".\"AGENDA\" TO \"LETTORI\"", swap.complete().getLast());
        assertTrue(swap.restore().text().contains("SELECT id\n"));
        assertEquals(swap.complete(), swap.restore().complete());
        assertTrue(swap.restore().before().contains("ALTER SESSION SET CURRENT_SCHEMA = \"ADA\""));
    }

    @Test
    void loScriptSiPuoEseguireAMano() {
        var swap = plugin.sourceSwap(VIEW, ORIGINAL, SourceDefinition.of(ORIGINAL)).orElseThrow();

        String script = swap.script();
        assertTrue(script.contains("DROP MATERIALIZED VIEW \"ADA\".\"AGENDA\";\nCREATE"), script);
        assertTrue(script.contains("begin null; end;\n/\nALTER TRIGGER \"ADA\".\"T\" ENABLE;\n"), script);
        assertTrue(script.endsWith("END;\n/\n"), script);
    }

    @Test
    void unTestoCheCreaAltroNonToccaNulla() {
        for (String other : List.of("", "CREATE TABLE agenda (id int)", ORIGINAL.replace("\"AGENDA\" (", "\"ALTRA\" ("),
                ORIGINAL.replace("\"ADA\".\"AGENDA\" (", "BOB.AGENDA ("))) {
            assertThrows(ExplainedArgumentException.class,
                    () -> plugin.sourceSwap(VIEW, other, SourceDefinition.of(ORIGINAL)), other);
        }
        assertThrows(ExplainedArgumentException.class,
                () -> plugin.sourceSwap(VIEW, ORIGINAL, SourceDefinition.of("-- definizione non disponibile")));
        assertTrue(plugin.sourceSwap(VIEW, "-- prova\ncreate materialized view agenda as select 1 id from dual",
                SourceDefinition.of(ORIGINAL)).isPresent());
    }

    @Test
    void iVincoliDelServerNonSiRicreano() {
        assertFalse(OracleMaterializedView.ofUser("SYS_C001", "P", false, true, null));
        assertFalse(OracleMaterializedView.ofUser("SYS_C_SNAP$_25NP_PK", "P", true, true, null));
        assertFalse(OracleMaterializedView.ofUser("SYS_C002", "C", false, true, "\"U\" IS NOT NULL"));
        assertTrue(OracleMaterializedView.ofUser("SYS_C003", "P", false, false, null));
        assertTrue(OracleMaterializedView.ofUser("NOME_CK", "C", true, true, "\"U\" IS NOT NULL"));
        assertTrue(OracleMaterializedView.ofUser("SYS_C004", "C", false, true, "id > 0"));
        assertTrue(OracleMaterializedView.ofUser("SYS_C005", "U", false, true, null));
    }
}

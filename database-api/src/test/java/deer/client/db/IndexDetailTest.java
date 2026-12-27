package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import org.junit.jupiter.api.Test;

/** Che cosa si legge dal {@code CREATE INDEX} scritto da un server. */
class IndexDetailTest {

    private static IndexDetail postgres(String sql, int columns) {
        return IndexDetail.parse("postgresql", SqlFlavor.POSTGRESQL, sql, columns, "btree");
    }

    @Test
    void unIndiceDiSoleColonneNonHaAltro() {
        assertTrue(postgres("CREATE UNIQUE INDEX i ON public.t USING btree (zona, \"Nota\")", 2).plain());
        assertTrue(postgres("CREATE INDEX i ON a.public.t USING btree (zona ASC)", 1).plain());
        assertTrue(IndexDetail.parse("sqlite", SqlFlavor.SQLITE, "create index i on [t ON x](`a`, -- WHERE\n b)", 2, "")
                .plain());
    }

    @Test
    void laCondizioneSiSeparaDallaForma() {
        IndexDetail partial = postgres("CREATE UNIQUE INDEX i ON ONLY public.t USING btree (zona) WHERE (NOT attivo)",
                1);
        assertEquals(new IndexDetail("postgresql", "", "", "(NOT attivo)"), partial);
        assertEquals(new IndexDetail("postgresql", "", "USING btree (zona DESC, (a || ' WHERE '::text)) INCLUDE (b)",
                "\"WHERE\" = ' WHERE ('::text"), postgres("CREATE INDEX \"i ON x\" ON \"s ON\".\"t WHERE\" USING btree "
                + "(zona DESC,   (a || ' WHERE '::text)) INCLUDE (b) WHERE \"WHERE\" = ' WHERE ('::text;", 2));
        assertEquals("USING gin (parole gin_trgm_ops)", postgres(
                "CREATE INDEX i ON public.t USING gin (parole gin_trgm_ops)", 1).body());
        assertEquals("(lower(zona))", IndexDetail.parse("sqlite", SqlFlavor.SQLITE,
                "CREATE INDEX i ON t(lower(zona)) -- fine", 1, "").body());
    }

    @Test
    void unTestoCheNonSiCapisceNonDiventaUnIndiceOrdinario() {
        assertNull(postgres(null, 1));
        assertNull(postgres("CREATE INDEX i ON public.t", 1));
        assertNull(postgres("CREATE INDEX i ON public.t USING btree (zona", 1));
        assertNull(postgres("CREATE INDEX i ON public.t USING btree (zona) WHERE", 1));
        assertEquals("USING btree (zona)", postgres("CREATE INDEX i ON t USING btree (zona)", 2).body(),
                "le colonne del testo non sono quelle del catalogo");
    }

    @Test
    void iNomiDelloSchemaPassanoNellAltroSchema() {
        IndexDetail d = new IndexDetail("postgresql", "", "USING btree (progetti.pulita(nota))",
                "stato = 'progetti.x'::\"progetti\".stato AND progetti > 0");
        assertEquals(new IndexDetail("postgresql", "", "USING btree (\"uffici\".pulita(nota))",
                "stato = 'progetti.x'::\"uffici\".stato AND progetti > 0"), d.moved("progetti", "uffici"));
        assertEquals("USING btree (pulita(nota))", d.moved("progetti", null).body());
        assertEquals(d, d.moved(null, "uffici"));
    }
}

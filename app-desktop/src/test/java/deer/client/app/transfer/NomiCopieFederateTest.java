package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il nome locale proposto per una copia della query federata. */
class NomiCopieFederateTest {

    @Test
    void ilNomeNonHaSchemaNeVirgoletteETieneIPunti() {
        assertEquals("clienti.oggi", FederatedCopy.tableName("\"public\".\"clienti.oggi\""));
        assertEquals("ordini.oggi", FederatedCopy.tableName("\"public\".\"ordini.oggi\""));
        assertEquals("clienti", FederatedCopy.tableName("\"clienti\""));
        assertEquals("clienti", FederatedCopy.tableName(" public.clienti "));
        assertEquals("a\"b", FederatedCopy.tableName("\"s.1\".\"a\"\"b\""));
        assertEquals("vendite 2026", FederatedCopy.tableName("`negozio`.`vendite 2026`"));
        assertEquals("a.b]c", FederatedCopy.tableName("[dbo].[a.b]]c]"));
        assertEquals("clienti", FederatedCopy.tableName("\"db\".\"s\" . \"clienti\""));
    }

    @Test
    void unNomeScrittoAMetaValePerCioCheCe() {
        assertEquals("", FederatedCopy.tableName(""));
        assertEquals("", FederatedCopy.tableName("public."));
        assertEquals("cli", FederatedCopy.tableName("public.\"cli"));
    }

    @Test
    void laCopiaDiUnAltraOrigineNonSiSostituisceELaStessaSi() {
        var copies = List.of(copy("clienti", "a", "SELECT * FROM public.clienti"),
                copy("clienti_2", "a", "SELECT * FROM vendite.clienti"));
        assertEquals("clienti", name(copies, "Pg", "a", "SELECT * FROM public.clienti"));
        assertEquals("clienti_3", name(copies, "pg", "a", "SELECT * FROM altro.clienti"));
        assertEquals("clienti_3", name(copies, "pg", "b", "SELECT * FROM public.clienti"));
        assertEquals("clienti", name(copies, "altro", "b", "SELECT * FROM public.clienti"));
    }

    @Test
    void ilNomePropostoSegueModalitaESchemaESiFermaSuUnoScrittoAMano() {
        var copies = List.of(copy("clienti", "a", "SELECT * FROM clienti"), copy("query_1", "a", "SELECT 31"));
        String table = FederationDialog.suggestedName(copies, "pg", true, "clienti", "a");
        assertEquals("clienti", table);
        // Passando a Query il nome della tabella, mai toccato, lascia il posto a uno libero.
        assertTrue(FederationDialog.followsSuggestion(table, table));
        assertEquals("query_2", FederationDialog.suggestedName(copies, "pg", false, "clienti", "a"));
        // Cambiando connessione, cioè schema, anche quello di una query si ricalcola.
        assertEquals("query_1", FederationDialog.suggestedName(copies, "sqlite", false, "", "b"));
        assertEquals("query_2", FederationDialog.suggestedName(copies, "PG", false, "", "b"));
        assertEquals("", FederationDialog.suggestedName(copies, "pg", true, null, "a"));
        assertTrue(FederationDialog.followsSuggestion("", "query_2"));
        assertFalse(FederationDialog.followsSuggestion("mio", "query_2"));
    }

    @Test
    void siAvvisaSoloSeLaCopiaPrendeIlPostoDiUnAltra() {
        var copies = List.of(copy("query_1", "a", "SELECT 31"));
        assertTrue(FederationDialog.replacesOther(copies, spec("a", "SELECT 99", "query_1")));
        assertTrue(FederationDialog.replacesOther(copies, spec("b", "SELECT 31", "Query_1")));
        assertFalse(FederationDialog.replacesOther(copies, spec("a", "SELECT 31", "query_1")));
        assertFalse(FederationDialog.replacesOther(copies, spec("a", "SELECT 99", "query_2")));
    }

    private static FederatedCopy.Spec spec(String source, String sql, String table) {
        var profile = new ConnectionProfile(source, source, "sqlite", "", 0, "", "", "", null, null, "", false,
                true, false);
        return new FederatedCopy.Spec(profile, sql, "pg", table, 0);
    }

    private static String name(List<LocalDataStore.Copy> copies, String schema, String source, String sql) {
        return FederatedCopy.freeName(copies, schema, "clienti", source, sql);
    }

    private static LocalDataStore.Copy copy(String table, String source, String sql) {
        return new LocalDataStore.Copy("pg", table, source, sql, 0, "2026-12-26 08:00", 1);
    }
}

package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ColumnLineage.Container;
import deer.client.sql.ColumnLineage.Edge;
import deer.client.sql.ColumnLineage.Result;
import deer.client.sql.ColumnLineage.Use;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ColumnLineageTest {
    private static final Map<String, List<String>> NEGOZIO = Map.of(
            "clienti", List.of("id", "nome", "citta"),
            "ordini", List.of("id", "cliente_id", "importo", "sconto", "data"),
            "storico", List.of("cliente", "totale"));

    private static final ColumnLineage.Catalog CATALOG = (schema, object) -> NEGOZIO.getOrDefault(
            object.toLowerCase(Locale.ROOT), List.of());

    /** Gli archi come testo: {@code origine -> destinazione}, con {@code ?} davanti a quelli di condizione. */
    private static Set<String> edges(Result r) {
        return r.edges().stream().map(ColumnLineageTest::text).collect(Collectors.toCollection(TreeSet::new));
    }

    private static String text(Edge e) {
        return (e.use() == Use.FILTER ? "?" : "") + name(e.from()) + " -> " + name(e.to());
    }

    private static String name(ColumnLineage.Column c) {
        return (c.schema() == null ? "" : c.schema() + ".") + c.object() + (c.wholeObject() ? "" : "." + c.column());
    }

    private static Result read(SqlFlavor flavor, String sql) {
        return ColumnLineage.of(flavor, sql, CATALOG, null);
    }

    @Test
    void unaVistaPrendeLeColonneDaAliasEspressioniEJoin() {
        Result r = read(SqlFlavor.POSTGRESQL, """
                CREATE VIEW netti AS
                SELECT o.id, c.nome AS cliente, o.importo - o.sconto AS netto
                FROM ordini o JOIN clienti c ON c.id = o.cliente_id
                WHERE o.data > DATE '2024-01-01'
                """);
        assertEquals(Set.of("ordini.id -> netti.id", "clienti.nome -> netti.cliente", "ordini.importo -> netti.netto",
                "ordini.sconto -> netti.netto", "?clienti.id -> netti", "?ordini.cliente_id -> netti",
                "?ordini.data -> netti"), edges(r));
        assertEquals(List.of(), r.errors());
    }

    @Test
    void leVisteACatenaSiSeguonoAncheSenzaCatalogo() {
        Result r = ColumnLineage.of(SqlFlavor.SQLITE, """
                CREATE TABLE ordini (id INTEGER, cliente_id INTEGER, importo REAL, sconto REAL);
                CREATE VIEW netti AS SELECT cliente_id, importo - sconto AS netto FROM ordini;
                CREATE VIEW per_cliente (cliente, totale) AS SELECT cliente_id, SUM(netto) FROM netti GROUP BY cliente_id;
                CREATE VIEW grandi AS SELECT * FROM per_cliente WHERE totale > 1000;
                """, ColumnLineage.Catalog.NONE, null);
        Set<String> found = edges(r);
        assertTrue(found.containsAll(Set.of("ordini.importo -> netti.netto", "ordini.sconto -> netti.netto",
                "netti.netto -> per_cliente.totale", "netti.cliente_id -> per_cliente.cliente",
                "per_cliente.cliente -> grandi.cliente", "per_cliente.totale -> grandi.totale")), found.toString());
        // La colonna di GROUP BY dà un valore a «cliente» e in più decide le righe della vista.
        assertTrue(found.contains("?netti.cliente_id -> per_cliente"), found.toString());
        assertEquals(3, r.edges().stream().filter(e -> e.to().object().equals("per_cliente")).findFirst().orElseThrow()
                .line());
    }

    @Test
    void sottoqueryCteEUnioniPortanoAlleTabelleVere() {
        Result r = read(SqlFlavor.POSTGRESQL, """
                CREATE VIEW riepilogo AS
                WITH spesa (cliente, totale) AS (
                    SELECT cliente_id, SUM(importo) FROM ordini GROUP BY cliente_id
                )
                SELECT d.nome, s.totale, (SELECT MAX(o.data) FROM ordini o WHERE o.cliente_id = d.id) AS ultimo
                FROM (SELECT id, nome FROM clienti WHERE citta = 'Roma') d JOIN spesa s ON s.cliente = d.id
                UNION ALL
                SELECT cliente, totale, NULL FROM storico
                """);
        assertEquals(Set.of("clienti.nome -> riepilogo.nome", "storico.cliente -> riepilogo.nome",
                "ordini.importo -> riepilogo.totale", "storico.totale -> riepilogo.totale",
                "ordini.data -> riepilogo.ultimo", "?ordini.cliente_id -> riepilogo", "?clienti.id -> riepilogo",
                "?clienti.citta -> riepilogo"), edges(r));
    }

    @Test
    void laStellaSiApreConIlCatalogoESenzaRestaStella() {
        assertEquals(Set.of("clienti.id -> copia.id", "clienti.nome -> copia.nome", "clienti.citta -> copia.citta"),
                edges(read(SqlFlavor.POSTGRESQL, "CREATE TABLE copia AS SELECT c.* FROM clienti c")));
        assertEquals(Set.of("ignota.* -> copia.*"),
                edges(read(SqlFlavor.POSTGRESQL, "CREATE VIEW copia AS SELECT * FROM ignota")));
    }

    @Test
    void insertUpdateEMergeAlimentanoLeColonneScritte() {
        assertEquals(Set.of("ordini.cliente_id -> storico.cliente", "ordini.importo -> storico.totale",
                "?ordini.data -> storico", "?ordini.cliente_id -> storico"), edges(read(SqlFlavor.POSTGRESQL, """
                        INSERT INTO storico (cliente, totale)
                        SELECT cliente_id, SUM(importo) FROM ordini WHERE data < CURRENT_DATE GROUP BY cliente_id
                        """)));
        // Senza elenco le colonne sono quelle del catalogo, per posizione.
        assertEquals(Set.of("clienti.id -> storico.cliente"),
                edges(read(SqlFlavor.POSTGRESQL, "INSERT INTO storico SELECT id, 0 FROM clienti")));
        assertEquals(Set.of("ordini.importo -> storico.totale", "?ordini.cliente_id -> storico",
                "?storico.cliente -> storico"), edges(read(SqlFlavor.POSTGRESQL, """
                        UPDATE storico s SET totale = s.totale + o.importo
                        FROM ordini o WHERE o.cliente_id = s.cliente
                        """)));
        assertEquals(Set.of("ordini.importo -> storico.totale", "ordini.cliente_id -> storico.cliente",
                "?ordini.cliente_id -> storico", "?storico.cliente -> storico"),
                edges(read(SqlFlavor.ORACLE, """
                        MERGE INTO storico s USING ordini o ON (o.cliente_id = s.cliente)
                        WHEN MATCHED THEN UPDATE SET s.totale = o.importo
                        WHEN NOT MATCHED THEN INSERT (cliente, totale) VALUES (o.cliente_id, o.importo)
                        """)));
    }

    @Test
    void unaQueryDaSolaDiceCheCosaLeggeLoScript() {
        Result r = ColumnLineage.of(SqlFlavor.POSTGRESQL, "SELECT nome FROM clienti WHERE citta = 'Roma';",
                CATALOG, new Container(null, "report.sql", false));
        assertEquals(Set.of("clienti.nome -> report.sql", "?clienti.citta -> report.sql"), edges(r));
    }

    @Test
    void ilSorgenteDiUnaVistaDatoComeSolaQueryDefinisceLeSueColonne() {
        ColumnLineage.Catalog catalog = (schema, object) -> object.equals("totali") ? List.of("cliente", "totale")
                : CATALOG.columns(schema, object);
        Result r = ColumnLineage.of(SqlFlavor.POSTGRESQL,
                "SELECT c.nome, sum(o.importo) FROM clienti c JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome",
                catalog, new Container("public", "totali", true));
        assertTrue(edges(r).containsAll(Set.of("clienti.nome -> public.totali.cliente",
                "ordini.importo -> public.totali.totale")), edges(r).toString());
    }

    @Test
    void inUnaProceduraOracleSiSeguonoVariabiliECursori() {
        Result r = ColumnLineage.of(SqlFlavor.ORACLE, """
                CREATE OR REPLACE PROCEDURE chiudi_mese IS
                  v_totale NUMBER;
                BEGIN
                  FOR r IN (SELECT cliente_id, importo FROM ordini WHERE sconto = 0) LOOP
                    UPDATE storico SET totale = totale + r.importo WHERE cliente = r.cliente_id;
                  END LOOP;
                  SELECT SUM(importo) INTO v_totale FROM ordini;
                  INSERT INTO storico (cliente, totale) VALUES (0, v_totale);
                END;
                /
                """, CATALOG, new Container(null, "chiudi_mese", false));
        Set<String> found = edges(r);
        assertTrue(found.containsAll(Set.of("ordini.importo -> storico.totale", "?ordini.cliente_id -> storico",
                "ordini.importo -> chiudi_mese", "?ordini.sconto -> chiudi_mese")), found.toString());
        // La variabile non è una colonna di «storico».
        assertFalse(found.stream().anyMatch(e -> e.contains("v_totale")), found.toString());
        assertEquals(List.of(), r.errors());
    }

    @Test
    void inUnaFunzionePlpgsqlSiLeggonoLeIstruzioniDelCorpo() {
        Result r = ColumnLineage.of(SqlFlavor.POSTGRESQL, """
                CREATE FUNCTION aggiorna_storico() RETURNS void LANGUAGE plpgsql AS $$
                DECLARE
                  v_max numeric;
                BEGIN
                  SELECT max(importo) INTO v_max FROM ordini;
                  INSERT INTO storico (cliente, totale)
                    SELECT o.cliente_id, o.importo FROM ordini o WHERE o.importo = v_max;
                END $$;
                """, CATALOG, new Container(null, "aggiorna_storico", false));
        Set<String> found = edges(r);
        assertTrue(found.containsAll(Set.of("ordini.cliente_id -> storico.cliente",
                "ordini.importo -> storico.totale", "ordini.importo -> aggiorna_storico")), found.toString());
    }

    @Test
    void unTriggerSqliteScriveNelleTabelleDelSuoCorpo() {
        Result r = ColumnLineage.of(SqlFlavor.SQLITE, """
                CREATE TRIGGER somma AFTER INSERT ON ordini BEGIN
                  UPDATE storico SET totale = (SELECT SUM(importo) FROM ordini WHERE cliente_id = storico.cliente)
                  WHERE cliente = NEW.cliente_id;
                END;
                """, CATALOG, new Container(null, "somma", false));
        assertEquals(Set.of("ordini.importo -> storico.totale", "?ordini.cliente_id -> storico",
                "?storico.cliente -> storico"), edges(r));
    }

    @Test
    void unDialettoSenzaGrammaticaSiLeggeConQuellaPiuVicina() {
        Result r = read(SqlFlavor.MYSQL, "CREATE VIEW `v` AS SELECT `c`.`nome` AS n FROM `clienti` `c`");
        assertEquals(Set.of("clienti.nome -> v.n"), edges(r));
    }

    @Test
    void unTestoRottoNonFermaLaLetturaDelResto() {
        Result r = read(SqlFlavor.POSTGRESQL, "CREATE VIEW a AS SELECT FROM WHERE;\nCREATE VIEW b AS SELECT nome FROM clienti;");
        assertTrue(edges(r).contains("clienti.nome -> b.nome"), edges(r).toString());
        assertFalse(r.errors().isEmpty());
        assertEquals(List.of(), ColumnLineage.of(SqlFlavor.POSTGRESQL, "  ", CATALOG, null).edges());
    }
}

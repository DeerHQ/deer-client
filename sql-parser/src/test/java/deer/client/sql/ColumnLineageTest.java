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
    void leCondizioniDiUnaCteArrivanoAChiLaLegge() {
        assertEquals(Set.of("ordini.id -> cari.id", "?ordini.importo -> cari"), edges(read(SqlFlavor.SQLITE, """
                CREATE VIEW cari AS WITH r AS (SELECT id FROM ordini WHERE importo > 15) SELECT id FROM r
                """)));
        // Anche attraverso un'altra CTE; quella che nessuno legge non decide niente.
        assertEquals(Set.of("ordini.id -> storico.cliente", "?ordini.importo -> storico"),
                edges(read(SqlFlavor.POSTGRESQL, """
                        WITH r AS (SELECT id FROM ordini WHERE importo > 15), s AS (SELECT id FROM r),
                             inutile AS (SELECT id FROM clienti WHERE citta = 'Roma')
                        INSERT INTO storico (cliente) SELECT id FROM s
                        """)));
    }

    @Test
    void laStellaSiApreConIlCatalogoESenzaRestaStella() {
        assertEquals(Set.of("clienti.id -> copia.id", "clienti.nome -> copia.nome", "clienti.citta -> copia.citta"),
                edges(read(SqlFlavor.POSTGRESQL, "CREATE TABLE copia AS SELECT c.* FROM clienti c")));
        assertEquals(Set.of("ignota.* -> copia.*"),
                edges(read(SqlFlavor.POSTGRESQL, "CREATE VIEW copia AS SELECT * FROM ignota")));
    }

    @Test
    void iTerminiDopoExceptDecidonoLeRigheSenzaDareValori() {
        assertEquals(Set.of("clienti.id -> ammessi.id", "?storico.cliente -> ammessi", "?storico.totale -> ammessi"),
                edges(read(SqlFlavor.SQLITE, """
                        CREATE VIEW ammessi AS SELECT id FROM clienti EXCEPT SELECT cliente FROM storico WHERE totale > 0
                        """)));
        assertEquals(Set.of("clienti.id -> ammessi.id", "?storico.cliente -> ammessi"),
                edges(read(SqlFlavor.ORACLE, """
                        CREATE VIEW ammessi AS SELECT id FROM clienti MINUS SELECT cliente FROM storico
                        """)));
        // INTERSECT dopo EXCEPT fa parte di ciò che si toglie; una UNION torna a dare valori.
        assertEquals(Set.of("clienti.id -> ammessi.id", "?storico.cliente -> ammessi", "?ordini.cliente_id -> ammessi",
                "ordini.id -> ammessi.id"), edges(read(SqlFlavor.POSTGRESQL, """
                        CREATE VIEW ammessi AS SELECT id FROM clienti EXCEPT SELECT cliente FROM storico
                        INTERSECT SELECT cliente_id FROM ordini UNION ALL SELECT id FROM ordini
                        """)));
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
    void lOrdineDecideLeRigheSoloConUnLimite() {
        assertEquals(Set.of("ordini.id -> primo.id", "?ordini.importo -> primo"), edges(read(SqlFlavor.SQLITE,
                "CREATE VIEW primo AS SELECT id FROM ordini ORDER BY importo DESC LIMIT 1")));
        assertEquals(Set.of("ordini.id -> primo.id", "?ordini.importo -> primo"), edges(read(SqlFlavor.ORACLE,
                "CREATE VIEW primo AS SELECT id FROM ordini ORDER BY importo DESC FETCH FIRST 1 ROWS ONLY")));
        assertEquals(Set.of("ordini.id -> tutti.id"), edges(read(SqlFlavor.POSTGRESQL,
                "CREATE VIEW tutti AS SELECT id FROM ordini ORDER BY importo DESC")));
        // Un alias, una posizione e un alias dentro un'espressione portano alle colonne vere.
        assertEquals(Set.of("ordini.id -> primo.id", "ordini.importo -> primo.netto", "ordini.sconto -> primo.netto",
                "?ordini.importo -> primo", "?ordini.sconto -> primo"), edges(read(SqlFlavor.POSTGRESQL,
                        "CREATE VIEW primo AS SELECT id, importo - sconto AS netto FROM ordini ORDER BY netto LIMIT 1")));
        assertEquals(edges(read(SqlFlavor.POSTGRESQL,
                "CREATE VIEW primo AS SELECT id, importo - sconto AS netto FROM ordini ORDER BY 2 LIMIT 1")),
                edges(read(SqlFlavor.SQLITE, "CREATE VIEW primo AS SELECT id, importo - sconto AS netto FROM ordini "
                        + "ORDER BY abs(netto) LIMIT 1")));
    }

    @Test
    void unDistinctOnTieneLaPrimaRigaDellOrdine() {
        assertEquals(Set.of("ordini.id -> ultimi.id", "?ordini.cliente_id -> ultimi", "?ordini.data -> ultimi"),
                edges(read(SqlFlavor.POSTGRESQL, """
                        CREATE VIEW ultimi AS SELECT DISTINCT ON (cliente_id) id FROM ordini ORDER BY cliente_id, data DESC
                        """)));
    }

    @Test
    void lOrdineDiUnaUnioneConLimiteGuardaLeColonneDelRisultato() {
        assertEquals(Set.of("ordini.cliente_id -> primi.chi", "storico.cliente -> primi.chi",
                "ordini.importo -> primi.quanto", "storico.totale -> primi.quanto", "?ordini.importo -> primi",
                "?storico.totale -> primi"), edges(read(SqlFlavor.POSTGRESQL, """
                        CREATE VIEW primi AS SELECT cliente_id AS chi, importo AS quanto FROM ordini
                        UNION ALL SELECT cliente, totale FROM storico ORDER BY quanto DESC LIMIT 3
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
    void laStellaDopoUsingHaUnaSolaColonnaUnita() {
        assertEquals(Set.of("clienti.id -> v.a", "clienti.nome -> v.b", "clienti.citta -> v.c", "ordini.cliente_id -> v.d",
                "ordini.importo -> v.e", "ordini.sconto -> v.f", "ordini.data -> v.g", "?ordini.id -> v",
                "?clienti.id -> v"), edges(read(SqlFlavor.POSTGRESQL,
                        "CREATE VIEW v (a, b, c, d, e, f, g) AS SELECT * FROM clienti JOIN ordini USING (id)")));
        // Un join esterno a destra prende il valore da destra, quello pieno da tutte e due.
        assertTrue(edges(read(SqlFlavor.POSTGRESQL, "CREATE VIEW v AS SELECT id FROM clienti RIGHT JOIN ordini USING (id)"))
                .containsAll(Set.of("ordini.id -> v.id", "?clienti.id -> v")));
        assertTrue(edges(read(SqlFlavor.POSTGRESQL, "CREATE VIEW v AS SELECT * FROM clienti FULL JOIN ordini USING (id)"))
                .containsAll(Set.of("ordini.id -> v.id", "clienti.id -> v.id")));
    }

    @Test
    void laColonnaUnitaStaDavantiTranneInSqlite() {
        ColumnLineage.Catalog catalog = (schema, object) -> switch (object) {
            case "a" -> List.of("x", "k");
            case "b" -> List.of("k", "y");
            default -> List.of();
        };
        for (String join : List.of("a JOIN b USING (k)", "a NATURAL JOIN b")) {
            String view = "CREATE VIEW v (uno, due, tre) AS SELECT * FROM " + join;
            assertEquals(Set.of("a.x -> v.uno", "a.k -> v.due", "b.y -> v.tre", "?a.k -> v", "?b.k -> v"),
                    edges(ColumnLineage.of(SqlFlavor.SQLITE, view, catalog, null)));
            assertEquals(Set.of("a.k -> v.uno", "a.x -> v.due", "b.y -> v.tre", "?a.k -> v", "?b.k -> v"),
                    edges(ColumnLineage.of(SqlFlavor.MYSQL, view, catalog, null)));
        }
        // Con il nome della tabella davanti restano tutte.
        assertEquals(Set.of("b.k -> v.uno", "b.y -> v.due", "?a.k -> v", "?b.k -> v"), edges(ColumnLineage.of(
                SqlFlavor.SQLITE, "CREATE VIEW v (uno, due) AS SELECT b.* FROM a JOIN b USING (k)", catalog, null)));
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

    /** Le origini di {@code storico.totale} in un blocco Oracle con le variabili {@code v} e {@code w}. */
    private static Set<String> totaleDopo(String istruzioni) {
        Result r = read(SqlFlavor.ORACLE, """
                CREATE OR REPLACE PROCEDURE p IS
                  v NUMBER; w NUMBER;
                BEGIN
                  %s
                END;
                /
                """.formatted(istruzioni));
        assertEquals(List.of(), r.errors());
        return r.edges().stream().filter(e -> name(e.to()).equals("storico.totale")).map(e -> name(e.from()))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static final String IMPORTO = "SELECT SUM(importo) INTO v FROM ordini; ";
    private static final String SCONTO = "SELECT SUM(sconto) INTO v FROM ordini; ";
    private static final String SCRIVE = "INSERT INTO storico (totale) VALUES (v);";

    @Test
    void unNuovoValoreSostituisceLeOriginiDellaVariabile() {
        assertEquals(Set.of("ordini.sconto"), totaleDopo(IMPORTO + SCONTO + SCRIVE));
        assertEquals(Set.of(), totaleDopo(IMPORTO + "v := 0; " + SCRIVE));
        assertEquals(Set.of("ordini.importo"), totaleDopo(IMPORTO + "v := v + 1; " + SCRIVE));
        assertEquals(Set.of("ordini.importo"), totaleDopo(IMPORTO + SCRIVE + SCONTO));
    }

    @Test
    void iRamiAlternativiSiUniscono() {
        assertEquals(Set.of("ordini.importo", "ordini.sconto"),
                totaleDopo(IMPORTO + "IF w > 0 THEN " + SCONTO + "END IF; " + SCRIVE));
        assertEquals(Set.of("ordini.sconto"),
                totaleDopo(IMPORTO + "IF w > 0 THEN " + SCONTO + "ELSE v := 0; END IF; " + SCRIVE));
        assertEquals(Set.of("ordini.sconto"),
                totaleDopo(IMPORTO + "CASE WHEN w > 0 THEN " + SCONTO + "ELSE v := 0; END CASE; " + SCRIVE));
        // Il ciclo può non girare, e il secondo giro trova ciò che ha lasciato il primo.
        assertEquals(Set.of("ordini.importo", "ordini.sconto"),
                totaleDopo(IMPORTO + "WHILE w > 0 LOOP " + SCRIVE + SCONTO + "END LOOP;"));
        assertEquals(Set.of("ordini.importo", "ordini.sconto"),
                totaleDopo("LOOP " + IMPORTO + "EXIT WHEN w > 0; " + SCONTO + "END LOOP; " + SCRIVE));
        assertEquals(Set.of("ordini.importo", "ordini.sconto"),
                totaleDopo(IMPORTO + SCONTO + "v := 0; EXCEPTION WHEN OTHERS THEN " + SCRIVE));
    }

    @Test
    void inPlpgsqlUnValoreInUnRamoSiAggiungeEFuoriSostituisce() {
        String corpo = """
                CREATE PROCEDURE p() LANGUAGE plpgsql AS $$
                DECLARE v numeric;
                BEGIN
                  SELECT sum(importo) INTO v FROM ordini;
                  %s
                  INSERT INTO storico (totale) VALUES (v);
                END;
                $$;
                """;
        String altro = "SELECT sum(sconto) INTO v FROM ordini;";
        Map<String, Set<String>> casi = Map.of(
                altro, Set.of("ordini.sconto"),
                "IF now() > '2024-01-01' THEN " + altro + " END IF;", Set.of("ordini.importo", "ordini.sconto"),
                "FOR r IN SELECT id FROM clienti LOOP " + altro + " END LOOP;", Set.of("ordini.importo", "ordini.sconto"),
                "IF true THEN NULL; END IF; WHILE false LOOP NULL; END LOOP; " + altro, Set.of("ordini.sconto"));
        casi.forEach((istruzioni, origini) -> assertEquals(origini,
                read(SqlFlavor.POSTGRESQL, corpo.formatted(istruzioni)).edges().stream()
                        .filter(e -> name(e.to()).equals("storico.totale")).map(e -> name(e.from()))
                        .collect(Collectors.toSet()), istruzioni));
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
    void dueColonneCheDifferisconoPerLeMaiuscoleRestanoDistinte() {
        // Senza virgolette PostgreSQL cerca il nome in minuscolo, Oracle in maiuscolo.
        ColumnLineage.Catalog prezzi = (schema, object) -> object.equalsIgnoreCase("prezzi")
                ? List.of("id", "Prezzo", "prezzo", "PREZZO") : List.of();
        Map<SqlFlavor, String> senza = Map.of(SqlFlavor.POSTGRESQL, "prezzo", SqlFlavor.ORACLE, "PREZZO");
        senza.forEach((flavor, colonna) -> {
            assertEquals(Set.of("prezzi.Prezzo -> costo.a", "prezzi." + colonna + " -> costo.b"),
                    edges(ColumnLineage.of(flavor, "CREATE VIEW costo AS SELECT p.\"Prezzo\" AS a, Prezzo AS b FROM prezzi p",
                            prezzi, null)));
            // Lo stesso nelle colonne scritte.
            assertEquals(Set.of("nuovi.x -> prezzi." + colonna, "nuovi.y -> prezzi.Prezzo"), edges(ColumnLineage.of(flavor,
                    "INSERT INTO prezzi (PrezzO, \"Prezzo\") SELECT n.x, n.y FROM nuovi n", prezzi, null)));
        });
        // Di una tabella sconosciuta non si può dire: maiuscole diverse restano la stessa colonna.
        assertEquals(Set.of("ignota.Uno -> v.a", "ignota.Uno -> v.b"), edges(read(SqlFlavor.POSTGRESQL,
                "CREATE VIEW v AS SELECT Uno AS a, UNO AS b FROM ignota")));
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

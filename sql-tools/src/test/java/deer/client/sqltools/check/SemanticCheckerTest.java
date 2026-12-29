package deer.client.sqltools.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ScriptFacts;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlSyntaxError;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SemanticCheckerTest {
    private final FakeCatalog catalog = new FakeCatalog()
            .table(null, "clienti", "id", "nome", "citta")
            .table(null, "ordini", "id", "cliente_id", "importo")
            .table("vendite", "fatture", "id", "numero");

    private List<Diagnostic> check(SqlFlavor flavor, String sql) {
        return new SemanticChecker(catalog, n -> Set.of("dual", "rownum", "sysdate").contains(n.toLowerCase()), flavor)
                .check(sql, SqlAnalyzer.forFlavor(flavor).facts(sql));
    }

    private static String rules(List<Diagnostic> d) {
        return String.join(",", d.stream().map(x -> x.rule() + ":" + x.args().getFirst()).toList());
    }

    private static String text(String sql, Diagnostic d) {
        return sql.substring(d.start(), d.end());
    }

    @Test
    void unaQueryCorrettaNonHaProblemi() {
        for (SqlFlavor f : List.of(SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE)) {
            String sql = "SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id WHERE c.citta = 'X'";
            assertEquals("", rules(check(f, sql)), f.name());
        }
    }

    /** In PostgreSQL e DuckDB; negli altri dialetti è una colonna che non c'è. */
    @Test
    void ilNomeDellaTabellaValeComeRigaIntera() {
        for (String sql : List.of("SELECT to_json(c) FROM clienti c", "SELECT to_json(clienti) FROM clienti",
                "SELECT (SELECT to_json(c)) FROM clienti c", "SELECT count(o) FROM clienti c LEFT JOIN ordini o ON true")) {
            assertEquals("", rules(check(SqlFlavor.POSTGRESQL, sql)), sql);
        }
        assertEquals("unknown-column:clienti", rules(check(SqlFlavor.POSTGRESQL, "SELECT to_json(clienti) FROM clienti c")));
        assertEquals("unknown-column:c", rules(check(SqlFlavor.SQLITE, "SELECT to_json(c) FROM clienti c")));
    }

    @Test
    void segnaLaTabellaSconosciuta() {
        String sql = "SELECT * FROM clianti";
        List<Diagnostic> d = check(SqlFlavor.POSTGRESQL, sql);
        assertEquals("unknown-table:clianti", rules(d));
        assertEquals("clianti", text(sql, d.getFirst()));
    }

    @Test
    void diUnaTabellaConIlSoloNomeNonSiGiudicanoLeColonne() {
        catalog.onlyName(null, "fornitori");
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT f.ragione FROM fornitori f")));
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT ragione FROM fornitori")));
    }

    @Test
    void unaTabellaDiUnAltroSchemaCaricatoNonESconosciuta() {
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT numero FROM fatture")));
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT f.numero FROM vendite.fatture f")));
    }

    @Test
    void unoSchemaNonCaricatoNonSiGiudica() {
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT x FROM altro.tabella")));
    }

    @Test
    void segnaLaColonnaSconosciutaConESenzaQualificatore() {
        String sql = "SELECT c.nomee, citta, prezzo FROM clienti c";
        List<Diagnostic> d = check(SqlFlavor.POSTGRESQL, sql);
        assertEquals("unknown-column:nomee,unknown-column:prezzo", rules(d));
        assertEquals("c.nomee", text(sql, d.get(0)));
        assertEquals("prezzo", text(sql, d.get(1)));
    }

    @Test
    void segnaLaColonnaAmbigua() {
        String sql = "SELECT id FROM clienti c JOIN ordini o ON o.cliente_id = c.id";
        List<Diagnostic> d = check(SqlFlavor.SQLITE, sql);
        assertEquals("ambiguous-column:id", rules(d));
        assertEquals("c, o", d.getFirst().args().get(1));
    }

    @Test
    void usingENaturalTolgonoLAmbiguita() {
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT id FROM clienti JOIN ordini USING (id)")));
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT id FROM clienti NATURAL JOIN ordini")));
    }

    @Test
    void leSottoqueryCorrelateVedonoLaQueryEsterna() {
        String sql = "SELECT nome FROM clienti c WHERE EXISTS (SELECT 1 FROM ordini o WHERE o.cliente_id = c.id "
                + "AND importo > 10)";
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, sql)));
        assertEquals("unknown-column:boh", rules(check(SqlFlavor.POSTGRESQL,
                "SELECT nome FROM clienti c WHERE c.id IN (SELECT cliente_id FROM ordini WHERE boh = 1)")));
    }

    @Test
    void cteETabelleDerivateNonFannoSegnalareColonneSconosciute() {
        String sql = "WITH t AS (SELECT cliente_id, count(*) FROM ordini GROUP BY cliente_id) "
                + "SELECT t.count, cliente_id FROM t JOIN (SELECT id AS k FROM clienti) d ON d.k = t.cliente_id";
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, sql)));
    }

    @Test
    void gliAliasDellaSelectValgonoInOrderBy() {
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL,
                "SELECT nome AS n, count(*) AS quanti FROM clienti GROUP BY nome ORDER BY quanti DESC, n")));
    }

    @Test
    void controllaInsertUpdateEDelete() {
        assertEquals("unknown-column:numero", rules(check(SqlFlavor.POSTGRESQL,
                "INSERT INTO clienti (id, numero) VALUES (1, 2)")));
        assertEquals("unknown-column:prezzo", rules(check(SqlFlavor.POSTGRESQL,
                "UPDATE ordini SET prezzo = 1 WHERE id = 3")));
        assertEquals("unknown-column:citta", rules(check(SqlFlavor.SQLITE, "DELETE FROM ordini WHERE citta = 'X'")));
    }

    @Test
    void segnaGliErroriDiSintassiUnoPerIstruzione() {
        String sql = "SELECT nome FROM clienti WHERE;\nSELECT 1 FROM ordini";
        List<Diagnostic> d = check(SqlFlavor.POSTGRESQL, sql);
        assertEquals(1, d.size(), rules(d));
        assertEquals(Diagnostic.SYNTAX, d.getFirst().rule());
        assertTrue(d.getFirst().start() >= sql.indexOf("WHERE"));
    }

    @Test
    void iNomiImplicitiDelMotoreNonSiSegnalano() {
        assertEquals("", rules(check(SqlFlavor.ORACLE, "SELECT sysdate, rownum FROM dual")));
        assertEquals("", rules(check(SqlFlavor.POSTGRESQL, "SELECT current_date, nome FROM clienti")));
    }

    @Test
    void neiBlocchiOracleLeVariabiliNonSonoColonne() {
        String sql = """
                DECLARE
                  v_nome VARCHAR2(100);
                  v_id NUMBER := 1;
                BEGIN
                  SELECT nome INTO v_nome FROM clienti WHERE id = v_id;
                  UPDATE ordini SET importo = 0 WHERE cliente_id = v_id AND sconto = 1;
                END;
                """;
        List<Diagnostic> d = check(SqlFlavor.ORACLE, sql);
        assertEquals("unknown-column:sconto", rules(d));
    }

    @Test
    void neiParametriDiUnaProceduraOracleNonSegnala() {
        String sql = """
                CREATE OR REPLACE PROCEDURE azzera(p_cliente IN NUMBER) IS
                BEGIN
                  DELETE FROM ordini WHERE cliente_id = p_cliente;
                  DELETE FROM ordinii WHERE id = p_cliente;
                END;
                """;
        assertEquals("unknown-table:ordinii", rules(check(SqlFlavor.ORACLE, sql)));
    }

    @Test
    void neiCorpiPostgresqlTraDollariAnalizzaLeIstruzioni() {
        String sql = """
                CREATE FUNCTION totale(p_cliente integer) RETURNS numeric AS $$
                DECLARE
                  v_totale numeric;
                BEGIN
                  SELECT sum(importo) INTO v_totale FROM ordini WHERE cliente_id = p_cliente;
                  PERFORM 1 FROM clienti WHERE citta = 'X' AND nomi = 'Y';
                  RETURN v_totale;
                END;
                $$ LANGUAGE plpgsql;
                """;
        List<Diagnostic> d = check(SqlFlavor.POSTGRESQL, sql);
        assertEquals("unknown-column:nomi", rules(d));
        assertEquals("nomi", text(sql, d.getFirst()));
    }

    @Test
    void unBloccoDoPostgresqlSiAnalizza() {
        String sql = "DO $$\nBEGIN\n  UPDATE clienti SET citta = 'Y' WHERE idd = 1;\nEND\n$$;";
        assertEquals("unknown-column:idd", rules(check(SqlFlavor.POSTGRESQL, sql)));
    }

    @Test
    void unaFunzioneSqlPostgresqlSiAnalizza() {
        String sql = "CREATE FUNCTION n() RETURNS bigint LANGUAGE sql AS $$ SELECT count(*) FROM clientii $$;";
        assertEquals("unknown-table:clientii", rules(check(SqlFlavor.POSTGRESQL, sql)));
    }

    @Test
    void neiTriggerSqliteSiControllanoLeIstruzioni() {
        String sql = """
                CREATE TRIGGER t AFTER INSERT ON ordini
                BEGIN
                  UPDATE clienti SET citta = NEW.importo WHERE id = NEW.cliente_id AND credito = 0;
                END;
                """;
        assertEquals("unknown-column:credito", rules(check(SqlFlavor.SQLITE, sql)));
    }

    @Test
    void senzaGrammaticaControllaTabelleEColonneQualificate() {
        String sql = "SELECT c.nome, c.cognome FROM clienti c JOIN fornitori f ON f.id = c.id";
        List<Diagnostic> d = check(SqlFlavor.MYSQL, sql);
        assertEquals("unknown-column:cognome,unknown-table:fornitori", rules(d));
    }

    @Test
    void senzaGrammaticaNonScambiaLeFunzioniPerTabelle() {
        assertEquals("", rules(check(SqlFlavor.MYSQL,
                "SELECT EXTRACT(YEAR FROM c.nome) FROM clienti c WHERE c.id IS DISTINCT FROM 1")));
    }

    @Test
    void ilCatalogoNonCaricatoNonFaSegnalareNulla() {
        List<Diagnostic> d = new SemanticChecker(deer.client.sqltools.CatalogView.EMPTY, null)
                .check("SELECT a FROM b", SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).facts("SELECT a FROM b"));
        assertTrue(d.isEmpty());
    }

    @Test
    void segnalaSoloIlPrimoErrorePerIstruzioneAncheDopoUnaCorretta() {
        String sql = "SELECT 1; SELECT 2; SELECT 3; SELECT 4;";
        var statements = SqlAnalyzer.forFlavor(SqlFlavor.SQLITE).facts(sql).statements();
        var facts = new ScriptFacts(statements, List.of(
                new SqlSyntaxError(0, "primo"), new SqlSyntaxError(7, "ripetuto"),
                new SqlSyntaxError(20, "terzo"), new SqlSyntaxError(27, "ripetuto"),
                new SqlSyntaxError(30, "quarto")), true);
        var found = new SemanticChecker(catalog, null).check(sql, facts);
        assertEquals(List.of(0, 20, 30), found.stream().map(Diagnostic::start).toList());
    }

    /**
     * Il tempo cresce con la lunghezza dello script, non con il suo quadrato.
     * Conta il tempo di CPU di questo thread, sul giro migliore: le attese su
     * una macchina carica non entrano nella misura. L'analisi della grammatica
     * e il controllo semantico si misurano a parte, perché la prima è molto più
     * lunga e nasconderebbe la crescita del secondo.
     */
    @Test
    void unoScriptLungoSiAnalizzaInFretta() {
        String small = longScript(500);
        String large = longScript(2000);
        SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL);
        SemanticChecker checker = new SemanticChecker(catalog, null);
        ScriptFacts smallFacts = analyzer.facts(small);
        ScriptFacts largeFacts = analyzer.facts(large);
        assertTrue(checker.check(large, largeFacts).isEmpty());

        double parseSmall = cpuNanos(() -> analyzer.facts(small));
        double parseLarge = cpuNanos(() -> analyzer.facts(large));
        double checkSmall = cpuNanos(() -> checker.check(small, smallFacts));
        double checkLarge = cpuNanos(() -> checker.check(large, largeFacts));
        String measured = String.format(Locale.ROOT,
                "CPU in ms con 500 e 2000 istruzioni: analisi %.1f e %.1f, controllo %.2f e %.2f",
                parseSmall / 1e6, parseLarge / 1e6, checkSmall / 1e6, checkLarge / 1e6);
        System.out.println("MISURA " + measured);

        // Quattro volte le istruzioni: in proporzione sono 4 volte il tempo, al quadrato 16.
        assertTrue(parseLarge < 10 * parseSmall, "l'analisi cresce più che in proporzione. " + measured);
        assertTrue(checkLarge < 10 * checkSmall, "il controllo cresce più che in proporzione. " + measured);
        // La crescita non vede un rallentamento uguale a ogni lunghezza: resta un tetto di 5 ms a istruzione.
        assertTrue(parseLarge + checkLarge < 10_000e6, "troppo lento. " + measured);
    }

    private static String longScript(int statements) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < statements; i++) {
            sb.append("SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id WHERE c.id = ")
                    .append(i).append(";\n");
        }
        return sb.toString();
    }

    /**
     * Il tempo di CPU di un'esecuzione, sul migliore di cinque giri. Un giro
     * ripete il lavoro per almeno 200 ms di CPU: l'orologio di Windows avanza
     * a scatti di circa 16 ms.
     */
    private static double cpuNanos(Runnable work) {
        var threads = ManagementFactory.getThreadMXBean();
        double best = Double.MAX_VALUE;
        for (int round = 0; round < 5; round++) {
            long start = threads.getCurrentThreadCpuTime();
            long spent;
            int runs = 0;
            do {
                work.run();
                runs++;
                spent = threads.getCurrentThreadCpuTime() - start;
            } while (spent < 200_000_000L);
            best = Math.min(best, (double) spent / runs);
        }
        return best;
    }
}

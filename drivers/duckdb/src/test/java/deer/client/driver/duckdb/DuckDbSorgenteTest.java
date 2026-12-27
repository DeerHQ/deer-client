package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ExplainedArgumentException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il sorgente di macro e viste letto e salvato nel loro schema. */
class DuckDbSorgenteTest {
    private static final DuckDbPlugin PLUGIN = new DuckDbPlugin();

    @TempDir
    Path dir;

    private DatabaseSession open() throws Exception {
        assumeTrue(DuckDbConformanceTest.nativeHere());
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), DuckDbConformanceTest.library(dir)).open(
                new ConnectionProfile("id-m", "prova", "duckdb", "", 0, dir.resolve("macro.duckdb").toString(), "", "",
                        Map.of(), Environment.DEV, "", false, true, false), null);
        run(s, "CREATE SCHEMA \"Dati storici\"");
        return s;
    }

    private static MetaNode node(MetaKind kind, String schema, String name) {
        return new MetaNode(kind, name, "macro", schema, null, null, "", true);
    }

    private static MetaNode macro(String schema, String name) {
        return node(MetaKind.FUNCTION, schema, name);
    }

    private static void run(DatabaseSession s, String... statements) {
        for (String sql : statements) {
            s.execute(sql, new ExecutionOptions(100, 100, true)).join();
        }
    }

    private static String row(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return String.join(" ", rows.rows().getFirst().stream().map(String::valueOf).toList());
    }

    /** Come la pagina Sorgente: legge, cambia e salva. */
    private static void edit(DatabaseSession s, MetaNode node, String from, String to) throws Exception {
        String source = s.metadata().source(node).join();
        assertTrue(source.contains(from), source);
        run(s, PLUGIN.replaceSourceSql(node, source.replace(from, to)));
    }

    @Test
    void salvaNelloSchemaDellaMacroETieneIPredefiniti() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE MACRO fattore(x) AS x*2",
                    "CREATE MACRO \"Dati storici\".fattore(x, scala := 3) AS x*scala");
            assertEquals("CREATE MACRO \"Dati storici\".\"fattore\"(\"x\", \"scala\" := 3) AS (x * scala);",
                    s.metadata().source(macro("Dati storici", "fattore")).join().strip());
            edit(s, macro("Dati storici", "fattore"), "(x * scala)", "(x * scala + 1)");
            assertEquals("8 13 9", row(s, "SELECT fattore(4), \"Dati storici\".fattore(4),"
                    + " \"Dati storici\".fattore(4, 2)"));
        }
    }

    @Test
    void salvaNelloSchemaAncheConUnAltroAttivo() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE MACRO uno() AS 1", "CREATE VIEW v AS SELECT 1 AS n",
                    "CREATE VIEW \"Dati storici\".v AS SELECT 2 AS n", "USE \"Dati storici\"");
            edit(s, macro("main", "uno"), "AS 1", "AS 10");
            // Il testo di una vista di main, nel catalogo, non nomina lo schema.
            edit(s, node(MetaKind.VIEW, "main", "v"), "1 AS n", "10 AS n");
            assertEquals("10 10 2", row(s, "SELECT main.uno(), (SELECT n FROM main.v),"
                    + " (SELECT n FROM \"Dati storici\".v)"));
        }
    }

    @Test
    void ricostruisceNomiTipiFormeEMacroDiTabella() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE MACRO \"ricavo netto\"(\"saldo \"\"euro\", sconto := 0.1, \"t, x\" := 'a''b, (c := 1)\n;')"
                            + " AS \"saldo \"\"euro\" * (1 - sconto) || \"t, x\"",
                    "CREATE MACRO tipi(a DECIMAL(10,2), b STRUCT(x INTEGER, y VARCHAR) := {'x': 1, 'y': 'p, q'},"
                            + " c INTEGER[] := [1, 2], d := DATE '2020-01-01', e := NULL, f := -5)"
                            + " AS concat_ws('|', a, b.y, len(c), d, e, f)",
                    "CREATE MACRO forme(x) AS x + 1, (x, y := 2, z := 3) AS x + y * z",
                    "CREATE MACRO righe(n, k := 5) AS TABLE SELECT n AS a, k AS b");
            String calls = "SELECT \"ricavo netto\"(100), tipi(1.5), forme(1, 5), forme(1, 5, 4),"
                    + " (SELECT a || '-' || b FROM righe(7))";
            String before = row(s, calls);
            for (String name : List.of("ricavo netto", "tipi", "forme", "righe")) {
                String source = s.metadata().source(macro("main", name)).join();
                run(s, "DROP MACRO " + (name.equals("righe") ? "TABLE " : "") + PLUGIN.quoteIdentifier(name),
                        PLUGIN.replaceSourceSql(macro("main", name), source));
                assertEquals(source, s.metadata().source(macro("main", name)).join());
            }
            assertEquals(before, row(s, calls));
        }
    }

    @Test
    void leggereIlSorgenteNonAnnullaLaTransazioneAperta() throws Exception {
        try (DatabaseSession s = open()) {
            run(s, "CREATE MACRO sconto(importo, perc := 10) AS importo - perc", "CREATE TABLE t (n INTEGER)");
            s.setAutoCommit(false).join();
            run(s, "INSERT INTO t VALUES (1)");
            assertTrue(s.metadata().source(macro("main", "sconto")).join().contains("\"perc\" := 10"));
            assertEquals("1", row(s, "SELECT count(*) FROM t"));
            s.commit().join();
            assertEquals("1", row(s, "SELECT count(*) FROM t"));
        }
    }

    @Test
    void iPredefinitiCheNonTornanoConIlCatalogoNonSiInventano() {
        var form = new DuckDbSource.Form(List.of("a", "b"), Arrays.asList(null, "INTEGER"), "a + b");
        String error = "Binder Error: Macro m() does not support the supplied arguments.\nCandidate macros:\n\t";
        assertEquals(Optional.of(List.of(Arrays.asList(null, "f(1, ')')"))),
                DuckDbSource.defaults(error + "m(a, b INTEGER := f(1, ')'))\n", PLUGIN, "m", List.of(form)));
        for (String other : List.of("m(a, c INTEGER := 1)", "m(a, b := 1)", "m(a)", "m(a, b INTEGER := 'x", "n(a)")) {
            assertEquals(Optional.empty(), DuckDbSource.defaults(error + other, PLUGIN, "m", List.of(form)), other);
        }
        assertEquals(Optional.empty(), DuckDbSource.defaults("Catalog Error", PLUGIN, "m", List.of(form)));
    }

    @Test
    void ilNomeSiLegaAlloSchemaDellOggetto() {
        MetaNode m = macro("s", "m");
        String bound = "CREATE OR REPLACE MACRO \"macro\".\"s\".m(x) AS x;";
        for (String text : List.of("CREATE MACRO m(x) AS x;", "create or replace function S.m(x) AS x;",
                "CREATE MACRO \"macro\" . \"s\".m(x) AS x;")) {
            assertEquals(bound.toUpperCase(), PLUGIN.replaceSourceSql(m, text).replace("function", "MACRO")
                    .toUpperCase());
        }
        assertEquals("-- nota\nCREATE OR REPLACE VIEW \"macro\".\"s\".\"v 1\" (a) AS SELECT 1",
                PLUGIN.replaceSourceSql(node(MetaKind.VIEW, "s", "v 1"),
                        "-- nota\nCREATE VIEW \"v 1\" (a) AS SELECT 1"));
        for (String text : List.of("CREATE MACRO altro.m(x) AS x", "CREATE MACRO db.s.m(x) AS x", "CREATE MACRO n(x) AS x",
                "CREATE TEMP MACRO m(x) AS x", "CREATE MACRO IF NOT EXISTS m(x) AS x", "CREATE VIEW m AS SELECT 1",
                "CREATE MACRO a.b.c.m(x) AS x", "-- niente", "")) {
            assertThrows(ExplainedArgumentException.class, () -> PLUGIN.replaceSourceSql(m, text), text);
        }
    }
}

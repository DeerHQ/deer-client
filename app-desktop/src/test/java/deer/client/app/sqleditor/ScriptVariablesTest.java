package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScriptVariablesTest {
    private static List<ScriptVariables.Item> items(String script) {
        return ScriptVariables.items(new SqlScriptSplitter(SqlFlavor.POSTGRESQL).split(script), SqlFlavor.POSTGRESQL);
    }

    @Test
    void unaRigaSetEUnComandoAncheSenzaPuntoEVirgola() {
        String script = "@set id = 3\nselect * from t where id = ${id};";
        List<ScriptVariables.Item> items = items(script);
        assertEquals(2, items.size());
        var command = assertInstanceOf(ScriptVariables.Command.class, items.get(0));
        assertEquals("@set id = 3", command.text());
        var sql = assertInstanceOf(ScriptVariables.Sql.class, items.get(1));
        assertEquals("select * from t where id = ${id}", sql.statement().text());
        assertEquals(script.indexOf("select"), sql.start());
    }

    @Test
    void commentiERigheVuoteFraComandiNonFermanoLaLettura() {
        for (String between : List.of("-- ordine da leggere\n", "/* ordine da leggere */\n", "/* su\n\n due righe */\n",
                "\n\n", "-- uno\n\n/* due */\n\n")) {
            String sql = "-- resta con la query\nSELECT ${cliente}, ${ordine};";
            String script = "@set cliente = 2\n" + between + "@set ordine = 7\n" + sql;
            List<ScriptVariables.Item> items = items(script);
            assertEquals(3, items.size(), between);
            var second = assertInstanceOf(ScriptVariables.Command.class, items.get(1));
            assertEquals("@set ordine = 7", second.text());
            assertEquals(script.indexOf("@set ordine"), second.start());
            var query = assertInstanceOf(ScriptVariables.Sql.class, items.get(2));
            assertEquals("-- resta con la query\nSELECT ${cliente}, ${ordine}", query.statement().text());
            assertEquals(script.indexOf("-- resta"), query.start());
        }
    }

    @Test
    void unCommentoRimastoSoloDopoUnComandoNonVaAlDatabase() {
        assertEquals(2, items("@set a = 1\n-- nota\n\nSELECT 1;").size());
        assertEquals(1, items("@set a = 1\n/* nota */").size());
        // Non chiuso: l'errore lo deve dare il database.
        assertEquals(2, items("@set a = 1\n/* aperto\n@set b = 2").size());
        assertEquals(2, items("@set a = 1\n/* aperto /* dentro */\nSELECT 1 /* fine */").size());
    }

    @Test
    void leggeIlSet() {
        var a = ScriptVariables.parseSet("@set nome = 'Ada' ;").orElseThrow();
        assertEquals("nome", a.name());
        assertEquals("'Ada'", a.value());
        assertTrue(ScriptVariables.parseSet("@include x.sql").isEmpty());
    }

    @Test
    void unaCopiaNonToccaLeVariabiliDellaSchedaFincheNonLeSostituisce() {
        ScriptVariables tab = new ScriptVariables();
        tab.apply("@set cliente = 12");
        ScriptVariables script = tab.copy();
        script.apply("@set CLIENTE = 419");
        assertEquals("12", tab.asMap().get("cliente"));
        tab.replaceWith(script);
        assertEquals("419", tab.asMap().get("cliente"));
        script.clear();
        assertEquals(1, tab.asMap().size());
    }

    @Test
    void leVariabiliSiSostituisconoNeiParametri() {
        ScriptVariables vars = new ScriptVariables();
        vars.apply("@set soglia = 10");
        vars.apply("@set doppia = ${soglia} * 2");
        assertEquals("10 * 2", vars.asMap().get("DOPPIA"));
        String sql = "select * from t where a > ${soglia} and b < :doppia and c = :altro";
        Map<String, ParamValue> values = vars.valuesFor(List.of("soglia", "doppia", "altro"));
        assertEquals(2, values.size());
        String out = SqlParameters.substitute(sql, SqlFlavor.POSTGRESQL,
                new java.util.HashMap<>(Map.of("soglia", values.get("soglia"), "doppia", values.get("doppia"),
                        "altro", new ParamValue.RawValue(":altro"))));
        assertEquals("select * from t where a > 10 and b < 10 * 2 and c = :altro", out);
    }

    @Test
    void sottrarreUnaVariabileNegativaConservaValoreEAliasSuSqlite() throws SQLException {
        ScriptVariables vars = new ScriptVariables();
        vars.apply("@set rettifica = -2");
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:"); var statement = db.createStatement()) {
            for (String expression : List.of("10-${rettifica}", "10-:rettifica", "10 - ${rettifica}")) {
                String sql = "SELECT " + expression + " AS totale";
                var names = SqlParameters.find(sql, SqlFlavor.SQLITE).stream().map(Parameter::name).toList();
                String expanded = SqlParameters.substitute(sql, SqlFlavor.SQLITE, vars.valuesFor(names));
                try (var rows = statement.executeQuery(expanded)) {
                    assertTrue(rows.next());
                    assertEquals(12, rows.getInt(1), expanded);
                    assertEquals("totale", rows.getMetaData().getColumnLabel(1), expanded);
                }
            }
        }
    }

    @Test
    void ilSetComponeUnTestoTraApiciEIstruzioneLoLasciaComE() {
        // La regola del manuale.
        ScriptVariables vars = new ScriptVariables();
        vars.apply("@set anno = 2026");
        vars.apply("@set inizio = '${anno}-01-01'");
        String sql = "SELECT ${inizio}, '${anno}'";
        var names = SqlParameters.find(sql, SqlFlavor.SQLITE).stream().map(Parameter::name).toList();
        assertEquals("SELECT '2026-01-01', '${anno}'",
                SqlParameters.substitute(sql, SqlFlavor.SQLITE, vars.valuesFor(names)));
    }

    @Test
    void expandLasciaLeVariabiliSconosciute() {
        ScriptVariables vars = new ScriptVariables();
        vars.set("a", "1");
        assertEquals("1 ${b}", vars.expand("${a} ${b}"));
    }
}

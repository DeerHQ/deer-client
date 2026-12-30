package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.sqleditor.ScriptVariables;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ParamValue;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ScriptParametersTest {
    private final ScriptVariables variables = new ScriptVariables();
    private final ScriptParameters script = new ScriptParameters(SqlFlavor.SQLITE);

    @Test
    void dueAggiornamentiChiedonoEScrivonoValoriDistinti() throws SQLException {
        var first = script.prepare("UPDATE clienti SET nome=? WHERE id=1", variables);
        var second = script.prepare("UPDATE clienti SET nome=? WHERE id=2", variables);
        assertEquals(List.of("1"), first.names());
        assertEquals(List.of("2"), second.names());
        var answers = Map.of("1", ParamValue.string("Primo"), "2", ParamValue.string("Secondo"));
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:"); var statement = db.createStatement()) {
            statement.execute("CREATE TABLE clienti(id INTEGER PRIMARY KEY, nome TEXT)");
            statement.execute("INSERT INTO clienti VALUES(1,'Luca'),(2,'Clara')");
            assertEquals(1, statement.executeUpdate(first.substitute(answers).sql()));
            assertEquals(1, statement.executeUpdate(second.substitute(answers).sql()));
            try (var rows = statement.executeQuery("SELECT nome FROM clienti ORDER BY id")) {
                assertTrue(rows.next());
                assertEquals("Primo", rows.getString(1));
                assertTrue(rows.next());
                assertEquals("Secondo", rows.getString(1));
                assertFalse(rows.next());
            }
        }
    }

    @Test
    void iNomiSiRiutilizzanoELeVariabiliValgonoAlMomentoDellaSingolaIstruzione() {
        variables.apply("@set id = 1");
        var first = script.prepare("SELECT ?, :nome, ?, ${id}", variables);
        variables.apply("@set id = 2");
        var second = script.prepare("SELECT ${nome}, ?, :id, :nome", variables);
        assertEquals(List.of("1", "nome", "2"), first.names());
        assertEquals(List.of("nome", "3"), second.names());
        var answers = Map.of("1", ParamValue.number("10"), "2", ParamValue.nullValue(),
                "3", ParamValue.number("30"), "nome", ParamValue.string("D'Ada"));
        assertEquals("SELECT 10, 'D''Ada', NULL, 1", first.substitute(answers).sql());
        assertEquals("SELECT 'D''Ada', 30, 2, 'D''Ada'", second.substitute(answers).sql());
    }

    @Test
    void contaSoloISegnapostoERicominciaAllaProssimaEsecuzione() {
        var pg = new ScriptParameters(SqlFlavor.POSTGRESQL);
        assertEquals(List.of("1"), pg.prepare("SELECT doc ? 'x', '?', ? /* ? */", variables).names());
        assertTrue(pg.prepare("SELECT 42 -- ?", variables).names().isEmpty());
        assertEquals(List.of("2", "3"), pg.prepare("SELECT ?, ?", variables).names());
        assertEquals(List.of("1", "2"), new ScriptParameters(SqlFlavor.POSTGRESQL)
                .prepare("SELECT ? AS a, ? AS b", variables).names());
    }

    @Test
    void senzaSostituzioneRestanoISegnapostoMaSiApplicanoISet() {
        String sql = "SELECT ?, :nome, ${id}";
        assertEquals(sql, script.prepare(sql, variables).substitute(Map.of()).sql());
        variables.apply("@set id = 9");
        assertEquals("SELECT ?, :nome, 9", script.prepare(sql, variables).substitute(Map.of()).sql());
    }

    @Test
    void unaVariabileCheCominciaConIlTrattinoBassoValeConTutteEDueLeForme() throws SQLException {
        variables.apply("@set _anno = 2026");
        var query = script.prepare("SELECT :_anno AS a, ${_anno} AS b", variables);
        assertTrue(query.names().isEmpty());
        try (var db = DriverManager.getConnection("jdbc:sqlite::memory:"); var statement = db.createStatement();
                var rows = statement.executeQuery(query.substitute(Map.of()).sql())) {
            assertTrue(rows.next());
            assertEquals("2026", rows.getString("a"));
            assertEquals("2026", rows.getString("b"));
        }
        assertEquals(List.of("_mese"), script.prepare("SELECT :_mese", variables).names());
    }

    /** I valori valgono anche per una query con gli stessi segnaposto in un altro ordine, o ripetuti. */
    @Test
    void iValoriDiUnaQueryValgonoAnchePerUnaSuaVariante() {
        String variant = new ScriptParameters(SqlFlavor.STANDARD).prepare(
                "SELECT 1 FROM t WHERE b = :b AND a = :a OR a > :a", new ScriptVariables())
                .substitute(Map.of("a", ParamValue.raw("7"), "b", ParamValue.raw("8"))).sql();
        assertEquals("SELECT 1 FROM t WHERE b = 8 AND a = 7 OR a > 7", variant);
    }
}

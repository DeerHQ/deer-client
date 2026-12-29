package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.save.FileFermo;
import deer.client.app.save.WriteBehind;
import deer.client.app.sqleditor.MultiEdit.Range;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.check.SqlLinter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La logica della scrittura che non ha bisogno della finestra: più cursori, variabili, piano, ricerca, preferite. */
class ScritturaLogicaTest {
    private static String applied(String text, MultiEdit.Result r) {
        for (MultiEdit.Change c : r.changes()) {
            text = text.substring(0, c.start()) + c.text() + text.substring(c.end());
        }
        return text;
    }

    @Test
    void scrivereConPiuCursoriScriveDappertutto() {
        String text = "a\nb\nc";
        List<Range> carets = List.of(new Range(1, 1), new Range(3, 3), new Range(5, 5));
        MultiEdit.Result r = MultiEdit.apply(text, carets, MultiEdit.Op.TYPE, List.of(","));
        assertEquals("a,\nb,\nc,", applied(text, r));
        assertEquals(List.of(new Range(2, 2), new Range(5, 5), new Range(8, 8)), r.ranges());
    }

    @Test
    void leSelezioniSovrapposteSiSostituisconoConUnSoloCursore() {
        String text = "SELECT 'banana' AS testo;";
        var first = MultiEdit.apply(text, List.of(new Range(9, 12), new Range(11, 14)), MultiEdit.Op.TYPE,
                List.of("X"));
        String updated = applied(text, first);
        assertEquals("SELECT 'bX' AS testo;", updated);
        assertEquals(List.of(new Range(10, 10)), first.ranges());
        var second = MultiEdit.apply(updated, first.ranges(), MultiEdit.Op.TYPE, List.of("Y"));
        assertEquals("SELECT 'bXY' AS testo;", applied(updated, second));
    }

    @Test
    void cancellareConPiuCursoriESelezioni() {
        String text = "nome, nome, nome";
        List<Range> sel = List.of(new Range(0, 4), new Range(6, 10), new Range(12, 16));
        assertEquals("id, id, id", applied(text, MultiEdit.apply(text, sel, MultiEdit.Op.TYPE, List.of("id"))));
        List<Range> carets = List.of(new Range(4, 4), new Range(10, 10));
        assertEquals("nom, nom, nome", applied(text, MultiEdit.apply(text, carets, MultiEdit.Op.BACKSPACE, List.of())));
        assertEquals("nome nome nome", applied(text, MultiEdit.apply(text, carets, MultiEdit.Op.DELETE, List.of())));
    }

    @Test
    void cancellareConPiuCursoriNonSpezzaUnEmoji() {
        String text = "'A🙂' 'A🙂'";
        List<Range> dopo = List.of(new Range(4, 4), new Range(10, 10));
        assertEquals("'A' 'A'", applied(text, MultiEdit.apply(text, dopo, MultiEdit.Op.BACKSPACE, List.of())));
        List<Range> prima = List.of(new Range(2, 2), new Range(8, 8));
        assertEquals("'A' 'A'", applied(text, MultiEdit.apply(text, prima, MultiEdit.Op.DELETE, List.of())));
        // Cursori o estremi finiti in mezzo alla coppia: si porta via il carattere intero.
        List<Range> inMezzo = List.of(new Range(2, 3), new Range(8, 9));
        assertEquals("'Ax' 'Ax'", applied(text, MultiEdit.apply(text, inMezzo, MultiEdit.Op.TYPE, List.of("x"))));
        assertEquals(List.of(new Range(2, 2)), MultiEdit.rectangle(text, 0, 3, 0, 3));
    }

    @Test
    void incollareUnaRigaPerCursore() {
        String text = "x\ny";
        List<Range> carets = List.of(new Range(1, 1), new Range(3, 3));
        assertEquals("x1\ny2", applied(text, MultiEdit.apply(text, carets, MultiEdit.Op.TYPE, List.of("1", "2"))));
    }

    @Test
    void laSelezioneRettangolareSiFermaAlleRigheCorte() {
        String text = "abcdef\nab\nabcdef";
        List<Range> r = MultiEdit.rectangle(text, 0, 1, 2, 4);
        assertEquals(List.of(new Range(1, 4), new Range(8, 9), new Range(11, 14)), r);
    }

    @Test
    void laProssimaOccorrenzaSaltaQuelleGiaPrese() {
        String text = "id, id, id";
        assertEquals(4, MultiEdit.nextOccurrence(text, "id", 2, List.of(new Range(0, 2))));
        assertEquals(0, MultiEdit.nextOccurrence(text, "id", 10, List.of(new Range(4, 6), new Range(8, 10))));
        assertEquals(-1, MultiEdit.nextOccurrence(text, "id", 0,
                List.of(new Range(0, 2), new Range(4, 6), new Range(8, 10))));
    }

    @Test
    void incollareSuUnaSelezioneCheContieneGliAltriCursoriNonPerdeRighe() {
        String text = "-- SELECT 11;\n-- SELECT 22;";
        String clip = "SELECT 33;\nSELECT 44;";
        Range all = new Range(0, text.length());
        for (Range extra : List.of(new Range(3, 3), new Range(0, 0), new Range(text.length(), text.length()))) {
            List<Range> ranges = MultiEdit.distinct(List.of(extra), all);
            assertEquals(List.of(all), ranges);
            var r = MultiEdit.apply(text, ranges, MultiEdit.Op.TYPE, MultiEdit.pasted(clip, ranges.size()));
            assertEquals(List.of(new MultiEdit.Change(0, text.length(), clip)), r.changes());
        }
        // Selezioni vicine restano tutte.
        assertEquals(2, MultiEdit.distinct(List.of(new Range(0, 2)), new Range(2, 4)).size());
        assertEquals(2, MultiEdit.distinct(List.of(new Range(1, 1)), new Range(2, 2)).size());
    }

    @Test
    void leVariabiliSiSeguonoNelloScript() {
        String text = "@set anno = 2024\n@set inizio = '${anno}-01-01'\nSELECT * FROM t WHERE d >= ${inizio} "
                + "AND y = :anno;\n@set anno = 2025\nSELECT ${anno}";
        VariableTracker v = VariableTracker.of(text, SqlFlavor.POSTGRESQL);
        assertEquals(3, v.definitions().size());
        assertEquals("'2024-01-01'", v.definitions().get(1).value());
        int firstSelect = text.indexOf("SELECT");
        assertEquals("2024", v.valueAt("ANNO", firstSelect).orElseThrow());
        assertEquals("2025", v.valueAt("anno", text.length()).orElseThrow());
        assertEquals(Map.of("anno", "2024", "inizio", "'2024-01-01'"), v.visibleAt(firstSelect));
        int use = text.indexOf("${inizio}") + 3;
        assertEquals("inizio", v.at(use).orElseThrow().name());
        assertEquals("anno", v.at(text.indexOf(":anno") + 1).orElseThrow().name());
        assertEquals(1, v.definitions().get(2).line() - 2);
    }

    @Test
    void ilNomeDaCompletareDopoDollaroGraffa() {
        String text = "SELECT ${an";
        var open = VariableTracker.openReference(text, text.length()).orElseThrow();
        assertEquals(9, open.getKey());
        assertEquals("an", open.getValue());
        assertTrue(VariableTracker.openReference("SELECT an", 9).isEmpty());
    }

    @Test
    void ilPianoSiEvidenziaEHaUnaStruttura() {
        String plan = "Hash Join  (cost=1.07..30.10 rows=1000 width=40)\n"
                + "  ->  Seq Scan on ordini o  (cost=0.00..18.00 rows=1000 width=16)\n"
                + "  ->  Index Scan using clienti_pkey on clienti c  (cost=0.15..8.17 rows=1 width=32)\n"
                + "Execution Time: 0.512 ms";
        List<PlanHighlighter.Span> spans = PlanHighlighter.spans(plan);
        List<String> styles = spans.stream().map(PlanHighlighter.Span::style).toList();
        assertTrue(styles.contains(PlanHighlighter.JOIN));
        assertTrue(styles.contains(PlanHighlighter.FULL_SCAN));
        assertTrue(styles.contains(PlanHighlighter.INDEX_SCAN));
        assertTrue(styles.contains(PlanHighlighter.COST));
        assertTrue(styles.contains(PlanHighlighter.ROWS));
        assertTrue(styles.contains(PlanHighlighter.TIME));
        PlanHighlighter.Span full = spans.stream().filter(s -> s.style().equals(PlanHighlighter.FULL_SCAN))
                .findFirst().orElseThrow();
        assertEquals("Seq Scan", plan.substring(full.start(), full.end()));
        List<PlanHighlighter.Node> nodes = PlanHighlighter.nodes(plan);
        assertEquals(List.of("Hash Join", "Seq Scan on ordini o", "Index Scan using clienti_pkey on clienti c"),
                nodes.stream().map(PlanHighlighter.Node::label).toList());
        assertEquals(0, nodes.get(0).depth());
        assertTrue(nodes.get(1).depth() > 0);
    }

    @Test
    void ilPianoDiAltriMotori() {
        String table = "| 0 | SELECT STATEMENT   |      |\n| 1 |  TABLE ACCESS FULL| T    |\n"
                + "| 2 |  INDEX RANGE SCAN | T_IX |";
        List<String> styles = PlanHighlighter.spans(table).stream().map(PlanHighlighter.Span::style).toList();
        assertTrue(styles.containsAll(List.of(PlanHighlighter.FULL_SCAN, PlanHighlighter.INDEX_SCAN)));
        String tree = "QUERY PLAN\n|--SCAN o\n`--SEARCH c USING INTEGER PRIMARY KEY (rowid=?)";
        List<PlanHighlighter.Node> nodes = PlanHighlighter.nodes(tree);
        assertEquals(PlanHighlighter.FULL_SCAN, nodes.get(0).style());
        assertEquals(PlanHighlighter.INDEX_SCAN, nodes.get(1).style());
    }

    @Test
    void laRicercaNegliScript(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("a.sql"), "SELECT * FROM clienti;\nselect nome from CLIENTI_storico;");
        Files.createDirectories(dir.resolve("sotto"));
        Files.writeString(dir.resolve("sotto/b.sql"), "-- niente\nDELETE FROM clienti WHERE id = 1;");
        Files.writeString(dir.resolve("c.bin"), "clienti");
        Files.createDirectories(dir.resolve(".nascosta"));
        Files.writeString(dir.resolve(".nascosta/d.sql"), "clienti");
        var all = ScriptSearch.search(dir, new ScriptSearch.Query("clienti", false, false, false), () -> false);
        assertEquals(3, all.hits().size());
        assertEquals(2, all.files());
        var hit = all.hits().get(2);
        assertEquals("b.sql", hit.file().getFileName().toString());
        assertEquals(2, hit.line());
        assertEquals(13, hit.column());
        var word = ScriptSearch.search(dir, new ScriptSearch.Query("clienti", false, false, true), () -> false);
        assertEquals(2, word.hits().size());
        var cs = ScriptSearch.search(dir, new ScriptSearch.Query("CLIENTI", true, false, false), () -> false);
        assertEquals(1, cs.hits().size());
        var re = ScriptSearch.search(dir, new ScriptSearch.Query("(?i)^delete", false, true, false), () -> false);
        assertEquals(1, re.hits().size());
    }

    @Test
    void lePreferiteConParametriPerConnessione(@TempDir Path dir) throws Exception {
        FavoriteQueries f = new FavoriteQueries(dir);
        f.put(new FavoriteQueries.Favorite(null, "Ordini di un cliente", "Gli ordini",
                "SELECT * FROM ordini WHERE cliente_id = :cliente AND anno = ${anno} AND x = :cliente", "c1"));
        f.put(new FavoriteQueries.Favorite(null, "Tutti", "", "SELECT 1", null));
        FavoriteQueries again = new FavoriteQueries(dir);
        assertEquals(2, again.forConnection("c1").size());
        assertEquals(1, again.forConnection("c2").size());
        var first = again.all().getFirst();
        assertEquals(List.of("cliente", "anno"), first.parameters(SqlFlavor.POSTGRESQL));
        again.put(new FavoriteQueries.Favorite(first.id(), "Rinominata", "", first.sql(), null));
        assertEquals("Rinominata", new FavoriteQueries(dir).all().getFirst().name());
        again.remove(first.id());
        assertEquals(1, new FavoriteQueries(dir).all().size());
    }

    @Test
    void lePreferenzeDellaScritturaSiSalvanoEAvvisano(@TempDir Path dir) throws Exception {
        WritingPreferences.forget();
        assertEquals(WritingPreferences.defaults(), WritingPreferences.load(dir));
        int[] calls = {0};
        Runnable listener = () -> calls[0]++;
        WritingPreferences.addListener(listener);
        WriteBehind writes = new WriteBehind();
        try (FileFermo fermo = new FileFermo(writes, dir.resolve("scrittura.json"))) {
            var saved = WritingPreferences.save(writes, dir, new WritingPreferences(false, true,
                    List.of("select-star"), "tab", true, false, "vertical"));
            // Chi salva non aspetta il file, e le preferenze valgono subito.
            assertTrue(!saved.isDone());
            assertEquals(1, calls[0]);
            assertEquals("vertical", WritingPreferences.load(dir).tabLayout());
            fermo.sblocca();
            saved.get(30, TimeUnit.SECONDS);
        }
        WritingPreferences.forget();
        WritingPreferences p = WritingPreferences.load(dir);
        assertEquals(1, calls[0]);
        assertTrue(p.tabAccepts());
        assertTrue(!p.enterAccepts());
        assertTrue(!p.enabledRules().contains(SqlLinter.Rule.SELECT_STAR));
        assertEquals(SqlLinter.Rule.values().length - 1, p.enabledRules().size());
        assertEquals("vertical", p.tabLayout());
        assertEquals("both", new WritingPreferences(null, null, null, "boh", null, null, "x").normalized()
                .acceptKeys());
        WritingPreferences.forget();
    }

    @Test
    void gliSnippetSiEsportanoEReimportanoUnendoliPerNome(@TempDir Path dir) throws Exception {
        var a = new deer.client.app.features.SqlTemplate("sel", "Select", "SELECT ${1:c} FROM ${2:t}${0}");
        var b = new deer.client.app.features.SqlTemplate("ins", "", "INSERT INTO ${table} VALUES (${cursor})");
        var empty = new deer.client.app.features.SqlTemplate("vuoto", "Descrizione caffè 😀", "");
        var exported = List.of(a, b, empty);
        Path file = dir.resolve("snippet.json");
        SnippetFiles.write(file, exported);
        assertEquals(exported, SnippetFiles.read(file));
        Path legacy = Files.writeString(dir.resolve("app.json"), """
                {"format":1,"templates":[{"name":"SEL","text":"SELECT 1"},{"name":"manca"},
                {"name":"nullo","text":null},{"name":"oggetto","text":{}}]}
                """);
        var merged = SnippetFiles.merge(exported, SnippetFiles.read(legacy));
        assertEquals(3, merged.size());
        assertEquals("SELECT 1", merged.getFirst().text());
        Files.writeString(dir.resolve("rotto.json"), "{\"altro\":1}");
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> SnippetFiles.read(dir.resolve("rotto.json")));
    }

    /** Incollando con più cursori va una riga a testa, o tutto a ciascuno. */
    @Test
    void incollandoConPiuCursoriLeRigheSiDividono() {
        assertEquals(List.of("Como", "Pisa", "Ragusa"), MultiEdit.pasted("Como\r\nPisa\rRagusa", 3));
        assertEquals(List.of("325"), MultiEdit.pasted("325", 3));
        assertEquals(List.of("a\r\nb"), MultiEdit.pasted("a\r\nb", 3));
    }
}

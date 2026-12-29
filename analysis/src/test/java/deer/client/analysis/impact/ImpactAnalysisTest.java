package deer.client.analysis.impact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImpactAnalysisTest {
    @Test
    void ilNomeSiTrovaComeParolaInteraAncheTraVirgolette() {
        String sql = "SELECT * FROM ordini_vecchi;\nselect * from \"ORDINI\" o\n-- ordini nel commento\n"
                + "/* ordini\n anche qui */ JOIN [ordini] x\nWHERE nota = 'ordini' AND s.ordini.id = 1";
        assertEquals(List.of(2, 5, 6), TextMentions.lines(sql, "ordini"));
        assertFalse(TextMentions.mentions("SELECT * FROM ordini_vecchi", "ordini"));
        assertTrue(TextMentions.mentions("SELECT `ordini`.id FROM x", "ordini"));
        assertFalse(TextMentions.mentions("-- solo ordini qui", "ordini"));
        assertFalse(TextMentions.mentions(null, "ordini"));
    }

    @Test
    void unaTabellaOmonimaDiUnAltroSchemaNonConta() {
        String sql = "SELECT c.nome\nFROM est.ordini o\nJOIN ovest.clienti c ON c.id = o.persona";
        ImpactTarget est = new ImpactTarget("qa", "est", "clienti", null);
        assertEquals(List.of(), ImpactAnalysis.matches(sql, est));
        assertEquals(List.of(3), ImpactAnalysis.matches(sql, new ImpactTarget("qa", "ovest", "clienti", null)));
        assertEquals(List.of(), ImpactAnalysis.matches(sql, new ImpactTarget("qa", "est", "clienti", "nome")));
        // Senza schema può essere lei; con il suo, comunque sia scritto, lo è di certo.
        for (String table : List.of("clienti", "EST.clienti", "\"est\".\"clienti\"", "qa.est . clienti", "[est].[clienti]",
                "qa..clienti", "clienti JOIN ovest.clienti v ON true")) {
            assertEquals(List.of(2), ImpactAnalysis.matches("SELECT *\nFROM " + table, est), table);
        }
        for (String table : List.of("\"Nord Est\".clienti", "ovest.\n\"clienti\"", "`ovest`.`clienti`", "nordest.clienti")) {
            assertEquals(List.of(), ImpactAnalysis.matches("SELECT *\nFROM " + table, est), table);
        }
        // Su MySQL a qualificare è il database.
        assertEquals(List.of(), ImpactAnalysis.matches("SELECT * FROM altro.clienti",
                new ImpactTarget("negozio", null, "clienti", null)));
    }

    @Test
    void iCommentiNonSpostanoLeRighe() {
        String text = "a\n/* x\ny\nz */ b\n-- c\nb";
        String clean = TextMentions.withoutComments(text);
        assertEquals(text.length(), clean.length());
        assertEquals(List.of(4, 6), TextMentions.lines(text, "b"));
    }

    @Test
    void perUnaColonnaContanoSoloITestiCheNominanoAncheLaTabella(@TempDir Path dir) throws Exception {
        Path scripts = dir.resolve("script");
        Files.createDirectories(scripts.resolve("report"));
        Files.writeString(scripts.resolve("report/mensile.sql"), "SELECT importo\nFROM ordini\nWHERE importo > 0");
        Files.writeString(scripts.resolve("altro.sql"), "SELECT importo FROM fatture");
        Files.writeString(scripts.resolve("leggimi.txt"), "ordini importo");
        ImpactTarget column = new ImpactTarget(null, null, "ordini", "importo");
        List<Finding> found = ImpactAnalysis.scripts(scripts, column);
        assertEquals(1, found.size());
        assertEquals(Path.of("report", "mensile.sql").toString(), found.getFirst().name());
        assertEquals(List.of(1, 3), found.getFirst().lines());
        assertFalse(found.getFirst().certain());
        assertEquals(List.of(), ImpactAnalysis.scripts(dir.resolve("manca"), column));
        List<Finding> saved = ImpactAnalysis.savedSql(Map.of("Totali", "select sum(importo) from ordini",
                "Altro", "select 1"), column);
        assertEquals(1, saved.size());
        assertEquals(Finding.Category.SAVED_SQL, saved.getFirst().category());
    }

    @Test
    void sullaTabellaTrovaChiaviIndiciTriggerEVisteDalTesto(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = TestDb.open(dir)) {
            List<Finding> found = ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "ordini", null), dir,
                    Map.of()).join();
            assertTrue(found.stream().anyMatch(f -> f.category() == Finding.Category.FOREIGN_KEY
                    && f.detail().message().contains("cliente_id") && f.certain()), found.toString());
            assertTrue(found.stream().anyMatch(f -> f.category() == Finding.Category.INDEX
                    && f.name().equals("ordini_cliente")), found.toString());
            assertTrue(found.stream().anyMatch(f -> f.name().equals("ordini_controllo") && f.certain()),
                    found.toString());
            Finding view = found.stream().filter(f -> f.name().endsWith("totali")).findFirst().orElseThrow();
            assertFalse(view.certain());
            assertFalse(found.stream().anyMatch(f -> f.name().endsWith("nomi")), found.toString());
        }
    }

    @Test
    void oltreIlLimiteDeiSorgentiLAnalisiDiceDiEssereParziale(@TempDir Path dir) throws Exception {
        // Viste che non esistono: contano solo per il numero, il sorgente non si trova.
        List<MetaNode> many = IntStream.range(0, ImpactAnalysis.MAX_SOURCES + 3).mapToObj(i -> new MetaNode(
                MetaKind.VIEW, "v" + i, null, null, null, null, "", false)).toList();
        try (DatabaseSession s = TestDb.open(dir)) {
            ImpactTarget target = new ImpactTarget(null, null, "ordini", "importo");
            List<Finding> partial = s.metadata().read((c, p) -> ImpactAnalysis.database(c, p, target, many)).join();
            assertTrue(partial.stream().anyMatch(f -> f.detail().message().startsWith("analisi parziale")
                    && f.detail().message().contains("(3)")), partial.toString());
            List<Finding> whole = s.metadata().read((c, p) -> ImpactAnalysis.database(c, p, target,
                    many.subList(0, 10))).join();
            assertFalse(whole.stream().anyMatch(f -> f.detail().message().startsWith("analisi parziale")));
        }
    }

    @Test
    void suUnaColonnaTrovaLaChiaveEsternaEntranteELeVisteCheLaNominano(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = TestDb.open(dir)) {
            List<Finding> found = ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "clienti", "id"), dir,
                    Map.of()).join();
            assertTrue(found.stream().anyMatch(f -> f.category() == Finding.Category.FOREIGN_KEY
                    && f.detail().message().contains("ordini")), found.toString());
            assertTrue(found.stream().anyMatch(f -> f.name().equals("PRIMARY KEY")), found.toString());
            assertTrue(found.stream().anyMatch(f -> f.name().endsWith("totali")), found.toString());
            // «citta» compare solo nel commento della vista «nomi».
            List<Finding> citta = ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "clienti", "citta"), dir,
                    Map.of()).join();
            assertFalse(citta.stream().anyMatch(f -> f.name().endsWith("nomi")), citta.toString());
        }
    }
}

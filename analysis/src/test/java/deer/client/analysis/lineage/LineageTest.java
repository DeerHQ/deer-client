package deer.client.analysis.lineage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.TestDb;
import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.engine.DatabaseSession;
import deer.client.sql.ColumnLineage.Use;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LineageTest {
    /** Uno schema con viste a catena: ordini → netti → per_cliente → migliori, più un trigger e uno script. */
    static DatabaseSession catena(Path dir) throws Exception {
        Path db = dir.resolve("catena.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, citta TEXT)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "importo REAL, sconto REAL, stato TEXT)");
            st.execute("CREATE TABLE riepilogo (cliente_id INTEGER, speso REAL)");
            st.execute("CREATE VIEW netti AS SELECT o.id, o.cliente_id, o.importo - o.sconto AS netto FROM ordini o "
                    + "WHERE o.stato <> 'annullato'");
            st.execute("CREATE VIEW per_cliente AS SELECT c.nome AS cliente, SUM(n.netto) AS totale FROM netti n "
                    + "JOIN clienti c ON c.id = n.cliente_id GROUP BY c.nome");
            st.execute("CREATE VIEW migliori AS SELECT * FROM per_cliente WHERE totale > 100");
            st.execute("CREATE TRIGGER somma AFTER INSERT ON ordini BEGIN UPDATE riepilogo SET speso = "
                    + "(SELECT SUM(netto) FROM netti WHERE netti.cliente_id = riepilogo.cliente_id); END");
        }
        Files.createDirectories(dir.resolve("script"));
        Files.writeString(dir.resolve("script/classifica.sql"),
                "-- la classifica del mese\nSELECT cliente, totale FROM migliori ORDER BY totale DESC;\n");
        return deer.client.analysis.TestDb.factory(dir).open(deer.client.analysis.TestDb.profile(db), null);
    }

    private static Set<String> labels(List<ColumnKey> keys) {
        return keys.stream().map(ColumnKey::label).collect(Collectors.toSet());
    }

    @Test
    void aMonteDiUnaColonnaCiSonoLeOriginiAttraversoLeVisteACatena(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = catena(dir)) {
            LineageGraph graph = Lineage.load(s, null, null, dir.resolve("script")).join();
            assertEquals(0, graph.unreadable());
            ColumnKey totale = graph.find(null, "MIGLIORI", "Totale").orElseThrow();
            assertEquals("migliori.totale", totale.label());
            LineageGraph.Trace up = graph.upstream(totale);
            assertEquals(Set.of("ordini.importo", "ordini.sconto"), labels(up.ends()));
            List<String> values = up.steps().stream().filter(st -> !st.filter()).map(st -> st.depth() + " "
                    + st.column().label()).toList();
            assertEquals(List.of("1 per_cliente.totale", "2 netti.netto", "3 ordini.importo", "3 ordini.sconto"),
                    values);
            // Le condizioni delle viste attraversate: decidono le righe, non il valore.
            Set<String> filters = up.steps().stream().filter(LineageGraph.Step::filter).map(st -> st.column().label())
                    .collect(Collectors.toSet());
            assertEquals(Set.of("clienti.id", "clienti.nome", "netti.cliente_id", "ordini.stato"), filters);
            LineageGraph.Link first = up.linkTo(graph.find(null, "netti", "netto").orElseThrow()).orElseThrow();
            assertEquals("per_cliente", first.via());
            assertEquals("VIEW", first.viaType());
            assertEquals(Use.VALUE, first.use());
        }
    }

    @Test
    void unaVistaDopoCentinaiaDiAltreSiTrovaLoStesso(@TempDir Path dir) throws Exception {
        Path db = dir.resolve("catalogo.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE incassi (valore INTEGER)");
            c.setAutoCommit(false);
            for (int i = 0; i < 400; i++) {
                st.execute("CREATE VIEW a" + i + " AS SELECT 1 AS uno");
            }
            st.execute("CREATE VIEW ztotali AS SELECT valore AS totale FROM incassi");
            c.commit();
        }
        try (DatabaseSession s = TestDb.factory(dir).open(TestDb.profile(db), null)) {
            LineageGraph graph = Lineage.load(s, null, null, null).join();
            assertEquals(List.of("ztotali.totale"), graph.downstream(graph.find(null, "incassi", "valore").orElseThrow())
                    .ends().stream().map(ColumnKey::label).toList());
            assertEquals(0, graph.skipped());
            assertEquals(7, graph.skipping(7).skipped());
            assertTrue(ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "incassi", "valore"), null, Map.of()).join()
                    .stream().anyMatch(f -> f.name().endsWith("ztotali")));
        }
    }

    @Test
    void aValleDiUnaColonnaCiSonoGliUsiFinoAlloScript(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = catena(dir)) {
            LineageGraph graph = Lineage.load(s, null, null, dir.resolve("script")).join();
            LineageGraph.Trace down = graph.downstream(graph.find(null, "ordini", "sconto").orElseThrow());
            List<String> steps = down.steps().stream().map(st -> st.depth() + " " + st.column().label()).toList();
            assertEquals(List.of("1 netti.netto", "2 per_cliente.totale", "2 riepilogo.speso", "3 migliori",
                    "3 migliori.totale", "4 classifica.sql"), steps);
            assertEquals(Set.of("riepilogo.speso", "classifica.sql"), labels(down.ends()));
            assertTrue(down.steps().stream().filter(st -> st.column().label().equals("migliori")).findFirst()
                    .orElseThrow().filter());
            // «stato» non dà valori: decide solo le righe di «netti».
            LineageGraph.Trace stato = graph.downstream(graph.find(null, "ordini", "stato").orElseThrow());
            assertEquals(List.of("netti"), stato.steps().stream().map(st -> st.column().label()).toList());
            assertTrue(stato.steps().getFirst().filter());
            assertTrue(graph.columns().contains(new ColumnKey("", "clienti", "citta")));
            assertTrue(graph.downstream(new ColumnKey("", "clienti", "citta")).steps().isEmpty());
        }
    }

    @Test
    void unoScriptCheLeggeLaColonnaConLaStellaEUnUso(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = catena(dir)) {
            Path scripts = Files.createDirectories(dir.resolve("altri"));
            Files.writeString(scripts.resolve("stella.sql"), "SELECT * FROM ordini;");
            Files.writeString(scripts.resolve("nome.sql"), "SELECT sconto FROM ordini;");
            List<Finding> found = ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "ordini", "sconto"), scripts,
                    Map.of()).join();
            Finding star = found.stream().filter(f -> f.name().equals("stella.sql")).findFirst().orElseThrow();
            assertEquals(Finding.Category.LINEAGE, star.category());
            assertTrue(star.detail().message().contains("senza nominarla"), star.detail().message());
            // Chi la nomina resta una voce sola.
            assertEquals(1, found.stream().filter(f -> f.name().equals("nome.sql")).count(), found.toString());
        }
    }

    @Test
    void lAnalisiDImpattoDiUnaColonnaElencaLeColonneDerivateAncheLontane(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = catena(dir)) {
            List<Finding> found = ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "ordini", "sconto"),
                    dir.resolve("script"), Map.of()).join();
            List<Finding> lineage = found.stream().filter(f -> f.category() == Finding.Category.LINEAGE).toList();
            assertEquals(Set.of("netti.netto", "per_cliente.totale", "riepilogo.speso", "migliori.totale", "migliori",
                    "classifica.sql"), lineage.stream().map(Finding::name).collect(Collectors.toSet()));
            Finding far = lineage.stream().filter(f -> f.name().equals("migliori.totale")).findFirst().orElseThrow();
            assertTrue(far.detail().message().contains("3 passaggi"), far.detail().message());
            // «migliori» non nomina «sconto»: senza il lineage la ricerca nel testo non la trova.
            assertFalse(found.stream().anyMatch(f -> f.category() == Finding.Category.OBJECT
                    && f.name().endsWith("migliori")), found.toString());
            assertEquals(List.of(), ImpactAnalysis.lineage(LineageGraph.EMPTY, new ImpactTarget(null, null, "ordini",
                    "sconto")));
            assertFalse(ImpactAnalysis.analyze(s, new ImpactTarget(null, null, "ordini", null), dir, Map.of()).join()
                    .stream().anyMatch(f -> f.category() == Finding.Category.LINEAGE));
        }
    }
}

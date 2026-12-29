package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.analysis.lineage.ColumnKey;
import deer.client.analysis.lineage.LineageGraph;
import deer.client.app.I18n;
import deer.client.sql.ColumnLineage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Le spiegazioni dell'analisi d'impatto nella lingua dell'interfaccia. */
class ImpattoTradottoTest {

    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    @Test
    void laSpiegazioneSegueLaLinguaEDiBaseRestaItaliana() {
        Finding f = ImpactAnalysis.savedSql(Map.of("m", "SELECT * FROM ordini"),
                new ImpactTarget(null, null, "ordini", null)).getFirst();
        Map<String, String> expected = Map.of(
                "it", "il testo salvato nomina ordini", "en", "the saved text mentions ordini",
                "es", "el texto guardado menciona ordini", "fr", "le texte enregistré mentionne ordini",
                "de", "der gespeicherte Text nennt ordini", "pt", "o texto salvo menciona ordini");
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            assertEquals(expected.get(lang), ImpactDialog.detail(f), lang);
            assertEquals(expected.get("it"), f.detail().message(), "il dato non cambia con la lingua");
        }
    }

    /** La colonna {@code sedi.area} arriva nel riepilogo attraverso altre due viste. */
    @Test
    void iPassaggiSiContanoConLaParolaGiusta() {
        var area = new ColumnKey("", "sedi", "area");
        var elenco = new ColumnKey("", "elenco", "zona");
        var dettaglio = new ColumnKey("", "dettaglio", "zona");
        var graph = new LineageGraph(List.of(
                new LineageGraph.Link(area, elenco, ColumnLineage.Use.VALUE, "elenco", "VIEW", 1),
                new LineageGraph.Link(elenco, dettaglio, ColumnLineage.Use.VALUE, "dettaglio", "VIEW", 1)), List.of(), 0);
        Finding far = ImpactAnalysis.lineage(graph, new ImpactTarget(null, null, "sedi", "area")).getLast();
        Map<String, String> expected = Map.of("it", "in 2 passaggi, in dettaglio", "en", "in 2 steps, in dettaglio",
                "es", "en 2 pasos, en dettaglio", "fr", "en 2 étapes, dans dettaglio",
                "de", "in 2 Schritten aus der Spalte, in dettaglio", "pt", "em 2 passos, em dettaglio");
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            String detail = ImpactDialog.detail(far);
            assertTrue(detail.endsWith(expected.get(lang)), detail);
        }
    }

    @Test
    void ilTestoTecnicoNonSiTraduce() {
        I18n.init("de");
        assertEquals("(a) → t (b)", ImpactDialog.detail(new Finding(Finding.Category.FOREIGN_KEY, "fk", "FOREIGN KEY",
                true, new Finding.Technical("(a) → t (b)"), List.of())));
    }
}

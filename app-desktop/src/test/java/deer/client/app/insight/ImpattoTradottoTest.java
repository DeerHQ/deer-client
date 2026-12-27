package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.app.I18n;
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

    @Test
    void ilTestoTecnicoNonSiTraduce() {
        I18n.init("de");
        assertEquals("(a) → t (b)", ImpactDialog.detail(new Finding(Finding.Category.FOREIGN_KEY, "fk", "FOREIGN KEY",
                true, new Finding.Technical("(a) → t (b)"), List.of())));
    }
}

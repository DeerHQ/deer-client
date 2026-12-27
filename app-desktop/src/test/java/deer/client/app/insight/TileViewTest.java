package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.analysis.dashboard.Tile;
import deer.client.app.I18n;
import deer.client.engine.TextRows;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Le intestazioni della tessera di crescita delle tabelle seguono la lingua. */
class TileViewTest {

    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    @Test
    void leIntestazioniDellaCrescitaSeguonoLaLingua() {
        Map<String, List<String>> expected = Map.of(
                "it", List.of("tabella", "righe in più", "righe"),
                "en", List.of("table", "added rows", "rows"),
                "es", List.of("tabla", "filas añadidas", "filas"),
                "fr", List.of("table", "lignes en plus", "lignes"),
                "de", List.of("Tabelle", "Zeilenzuwachs", "Zeilen"),
                "pt", List.of("tabela", "linhas a mais", "linhas"));
        for (String lang : I18n.LANGUAGES) {
            I18n.init(lang);
            assertEquals(expected.get(lang), TileView.growthColumns(), lang);
        }
    }

    /** Due tabelle con lo stesso nome restano due barre: si distinguono con lo schema. */
    @Test
    void etichetteUgualiPrendonoLaColonnaPrima() {
        Tile tile = new Tile("grandi", "Tabelle", Tile.Source.SQL, "c", "SELECT 1", Tile.Viz.BAR, 300, 0, 0, 4, 2, 3, 1,
                false, 0, 100, "bytes");
        TextRows rows = new TextRows(List.of("schema", "tabella", "righe", "byte"), List.of(
                List.of("public", "clienti", "10", "900"), List.of("public", "ordini", "5", "800"),
                List.of("collaudo", "clienti", "1", "700")));
        assertEquals(List.of("public.clienti", "ordini", "collaudo.clienti"),
                TileView.pairs(rows, tile).stream().map(p -> p[0]).toList());
    }

    @Test
    void unaRigaPiuCortaNonFaCadereIlGrafico() {
        Tile tile = new Tile("grandi", "Tabelle", Tile.Source.SQL, "c", "SELECT 1", Tile.Viz.BAR, 300, 0, 0, 4, 2, 3, 1,
                false, 0, 100, "bytes");
        TextRows rows = new TextRows(List.of("schema", "tabella", "righe", "byte"), List.of(List.of(), List.of("public")));
        assertEquals(List.of("", ""), TileView.pairs(rows, tile).stream().map(p -> p[0]).toList());
    }

    @Test
    void loSpazioSiScriveNellaLinguaDellApp() {
        I18n.init("it");
        assertEquals("13,4 MB", DatabaseMapWindow.bytes(14_050_918));
        I18n.init("en");
        assertEquals("13.4 MB", DatabaseMapWindow.bytes(14_050_918));
    }
}

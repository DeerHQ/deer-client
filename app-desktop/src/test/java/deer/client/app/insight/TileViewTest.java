package deer.client.app.insight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.analysis.dashboard.Tile;
import deer.client.analysis.dashboard.TileHistory;
import deer.client.app.I18n;
import deer.client.engine.TextRows;
import java.time.Instant;
import java.util.HashMap;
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
    void ogniBarraHaUnaCategoriaAncheConEtichetteUguali() {
        Tile tile = new Tile("sedi", "Sedi", Tile.Source.SQL, "c", "SELECT 1", Tile.Viz.BAR, 0, 0, 0, 1, 1, 1, 0,
                false, 0, 100, "");
        TextRows rows = new TextRows(List.of("città", "importo"), List.of(List.of("Milano", "10"),
                List.of("Milano", "20"), List.of("Milano (2)", "25"), List.of("Roma", ""), List.of("Roma", "30")));

        var bars = TileView.barValues(rows, tile, new HashMap<>(), Instant.now());
        assertEquals(List.of("Milano", "Milano (3)", "Milano (2)", "Roma"),
                bars.stream().map(TileView.ChartValue::label).toList());
        assertEquals(List.of("10", "20", "25", "30"), bars.stream().map(b -> b.value().toPlainString()).toList());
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

    /** In un {@code double} l'ultima cifra di un intero a 64 bit cambia. */
    @Test
    void unInteroSiMostraConTutteLeCifre() {
        I18n.init("it");
        assertEquals("9.007.199.254.740.993", TileView.format(TileHistory.exact("9007199254740993"), ""));
        assertEquals("9.007.199.254.740.993,25 €", TileView.format(TileHistory.exact("9007199254740993.25"), "€"));
        assertEquals("2 %", TileView.format(TileHistory.exact("2.0000000000001"), "%"));
        assertEquals("—", TileView.format(TileHistory.exact(null), ""));
    }

    /** L'«Indicatore» mostrava il totale anche di un contatore cumulativo. */
    @Test
    void unContatoreCumulativoSiMostraAlSecondo() {
        for (Tile.Viz viz : List.of(Tile.Viz.NUMBER, Tile.Viz.GAUGE)) {
            Tile tile = new Tile("t", "Prova", Tile.Source.SQL, "c", "SELECT 1", viz, 0, 0, 0, 1, 1, 0, 0, true, 0, 100, "");
            TileHistory history = new TileHistory(TileView.HISTORY, tile.rate());
            Instant at = Instant.EPOCH;
            assertNull(TileView.shown(value("40"), tile, history, at));
            assertEquals("0", TileView.format(TileView.shown(value("40"), tile, history, at.plusSeconds(1)), ""));
            assertEquals("5", TileView.format(TileView.shown(value("50"), tile, history, at.plusSeconds(3)), ""));
        }
    }

    private static TextRows value(String text) {
        return new TextRows(List.of("v"), List.of(List.of(text)));
    }
}

package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.ui.Fonts.Faces;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** La scelta del carattere, con i nomi che JavaFX 25 dà su tre distribuzioni vere. */
class FontsTest {

    private static final Faces DEJAVU = new Faces("DejaVu Sans", "Bold");

    @Test
    void suAlmaLinuxCantarellNonSiPrendePerchéIlSuoNormaleÈIlThin() {
        assertEquals("DejaVu Sans", choose(Map.of("Cantarell", new Faces("Cantarell Thin", "Bold"), "DejaVu Sans", DEJAVU)));
    }

    @Test
    void unCarattereVariabileSenzaGrassettoCedeAUnoCheLoHa() {
        assertEquals("DejaVu Sans", choose(Map.of("Ubuntu", new Faces("Ubuntu Regular", "Regular"),
                "Cantarell", new Faces("Cantarell Regular", "Regular"), "DejaVu Sans", DEJAVU)));
    }

    @Test
    void conSoliCaratteriVariabiliRestaIlPrimoConIlPesoNormale() {
        assertEquals("Noto Sans", choose(Map.of("Cantarell", new Faces("Cantarell Thin", "Regular"),
                "Noto Sans", new Faces("Noto Sans Regular", "Regular"))));
    }

    @Test
    void seNessunoVaBeneRestaQuelloDiSistema() {
        assertEquals("System", choose(Map.of("Cantarell", new Faces("Cantarell Extra Light", "Regular"))));
        assertEquals("System", choose(Map.of()));
    }

    @Test
    void ilPesoNelNomeDellaFamigliaNonConta() {
        assertEquals("Noto Sans Medium", Fonts.first(List.of("Noto Sans Medium"), Map.of("Noto Sans Medium", 1).keySet(),
                family -> new Faces("Noto Sans Medium", "Bold"), "System"));
    }

    @Test
    void conUnaFamigliaCompletaSiPrendeLaPreferita() {
        assertEquals("Inter", choose(Map.of("Inter", new Faces("Inter Regular", "Bold"), "DejaVu Sans", DEJAVU)));
    }

    @Test
    void leRigheDellaGrigliaCresconoConIlCarattere() {
        assertEquals(24, Fonts.rowHeight(6.5));
        assertEquals(24, Fonts.rowHeight(13));
        assertEquals(27, Fonts.rowHeight(14.3));
        assertEquals(36, Fonts.rowHeight(19.5));
        assertEquals(48, Fonts.rowHeight(26));
        assertEquals(72, Fonts.rowHeight(39));
    }

    private static String choose(Map<String, Faces> installed) {
        return Fonts.first(Fonts.UI, installed.keySet(), installed::get, "System");
    }
}

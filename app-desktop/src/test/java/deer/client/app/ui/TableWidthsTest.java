package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class TableWidthsTest {
    private static final double[] HEADER = {40, 60, 60};
    private static final double[] CONTENT = {20, 300, 60};
    private static final double[] PREFERRED = {50, 160, 100};

    private static void assertWidths(double available, double... expected) {
        assertArrayEquals(expected, TableWidths.distribute(available, HEADER, CONTENT, PREFERRED), 0.01);
    }

    @Test
    void conPostoInAbbondanzaLAvanzoVaAllUltima() {
        assertWidths(600, 50, 300, 250);
    }

    @Test
    void conPostoPerIlContenutoNienteSiTaglia() {
        // 40 + 300 + 60 = 400; i 25 che avanzano vanno dove la larghezza preferita è più grande.
        assertWidths(425, 45, 300, 80);
    }

    @Test
    void quandoNonBastaSiStringonoSoloLeLarghe() {
        assertWidths(300, 40, 200, 60);
    }

    @Test
    void iTitoliRestanoInteriAncheSeSiDeveScorrere() {
        assertWidths(100, 40, 60, 60);
    }

    @Test
    void ilTestoPiuLargoNonEQuelloConPiuCaratteri() {
        List<String> versions = List.of("0.11.3", "13.6.3.jre11", "23.26.4.0.0", "484");
        assertEquals("23.26.4.0.0", TableWidths.widest(versions, c -> ".jr1".indexOf(c) >= 0 ? 4 : 8));
        assertEquals("", TableWidths.widest(List.of(), c -> 8));
    }
}

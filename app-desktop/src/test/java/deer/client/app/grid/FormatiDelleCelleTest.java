package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import deer.client.app.Settings;
import org.junit.jupiter.api.Test;

/** Date e testi lunghi nelle celle, come li chiede «Preferenze › Risultati». */
class FormatiDelleCelleTest {
    private static CellFormats formats(String date, String timestamp, int chars) {
        return new CellFormats(new Settings.Results(date, timestamp, chars));
    }

    private final CellFormats italiani = formats("dd/MM/yyyy", "dd/MM/yyyy HH:mm:ss.SSS", 10);

    @Test
    void dateEIstantiPrendonoIlFormatoScelto() {
        assertEquals("29/02/2024", italiani.temporal("2024-02-29"));
        assertEquals("30/12/2025 15:26:37.675", italiani.temporal("2025-12-30 15:26:37.675"));
        assertEquals("30/12/2025 15:26:00.000", italiani.temporal("2025-12-30T15:26"));
    }

    @Test
    void ilFormatoPredefinitoLasciaIlValoreComE() {
        CellFormats standard = new CellFormats(Settings.Results.defaults());
        assertNull(standard.temporal("2024-02-29"));
        assertNull(standard.temporal("2025-12-30 15:26:37.675"));
        // Uno solo dei due cambiato: l'altro resta com'è.
        CellFormats onlyDate = formats("dd/MM/yyyy", Settings.Results.defaults().timestampFormat(), 2000);
        assertEquals("29/02/2024", onlyDate.temporal("2024-02-29"));
        assertNull(onlyDate.temporal("2025-12-30 15:26:37.675"));
    }

    @Test
    void loScostamentoDalFusoNonSiPerde() {
        assertEquals("27/10/2024 02:30:00.000 +02:00", italiani.temporal("2024-10-27 02:30:00.0+02:00"));
        assertEquals("27/10/2024 02:30:00.000 +01", italiani.temporal("2024-10-27 02:30:00+01"));
        assertEquals("27/10/2024 02:30:00.000Z", italiani.temporal("2024-10-27T02:30:00Z"));
        assertEquals("27/10 02:30 +0200", formats("dd/MM", "dd/MM HH:mm Z", 10).temporal("2024-10-27 02:30:00+02:00"));
        // Le lettere tra apici sono testo, non lo scostamento.
        assertEquals("02:30 Z +02:00", formats("dd/MM", "HH:mm 'Z'", 10).temporal("2024-10-27 02:30:00+02:00"));
    }

    @Test
    void ciòCheNonEUnaDataSempliceRestaComE() {
        for (String value : new String[] {"infinity", "0044-03-15 BC", "12024-01-01", "2024-02-30", "15:26:37", ""}) {
            assertNull(italiani.temporal(value), value);
        }
        // Un formato che vuole lo scostamento, con un valore che non ce l'ha.
        assertNull(formats("dd/MM", "HH:mm XXX", 10).temporal("2025-12-30 15:26:37"));
    }

    @Test
    void ilTestoSiFermaAiCaratteriMassimi() {
        assertEquals(10, italiani.limit(300));
        assertEquals(10, italiani.limit(5000));
        assertEquals("ABCDE12345…", CellFormats.text("ABCDE12345FGHIJ67890", 10));
        assertEquals("ABCDE12345", CellFormats.text("ABCDE12345", 10));
        assertEquals("a⏎b", CellFormats.text("a\nb", 10));
        // CRLF e CR da solo sono fine riga come LF: nessun carattere di controllo resta nella cella.
        assertEquals("a⏎b", CellFormats.text("a\r\nb", 10));
        assertEquals("a⏎b", CellFormats.text("a\rb", 10));
        assertEquals("abc⏎…", CellFormats.text("abc\r\nfine", 4));
        // Un simbolo fuori dal piano di base non si spezza a metà.
        assertEquals("123456789…", CellFormats.text("123456789🙂fine", 10));
    }

    @Test
    void unaCellaStrettaNonRiceveTuttiICaratteriScelti() {
        CellFormats standard = new CellFormats(Settings.Results.defaults());
        assertEquals(500, standard.limit(320));
        assertEquals(1500, standard.limit(3000));
        assertEquals(2000, standard.limit(9000));
    }
}

package deer.client.transfer.mock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Environment;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Proporzioni, progetto salvato e divieto in produzione dei dati di prova collegati. */
class DatiCollegatiTest {

    @Test
    void leProporzioniSiSeguonoEIlProgettoSiRilegge() throws Exception {
        LinkedMock project = new LinkedMock(7, "it", List.of(
                new LinkedMock.Entry("righe", 0, "ordini", new BigDecimal("2.5")),
                new LinkedMock.Entry("clienti", 10, "", null),
                new LinkedMock.Entry("ordini", 0, "clienti", new BigDecimal("3"))));
        assertEquals(30L, project.counts().get("ordini"));
        assertEquals(75L, project.counts().get("righe"));
        StringWriter out = new StringWriter();
        project.save(out);
        assertEquals(project, LinkedMock.load(new StringReader(out.toString())));
    }

    @Test
    void inProduzioneNonSiGenera() {
        assertFalse(LinkedMock.allowed(Environment.PROD));
        assertTrue(LinkedMock.allowed(Environment.DEV));
    }
}

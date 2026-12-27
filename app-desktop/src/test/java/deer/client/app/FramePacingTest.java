package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Quando un colpo del timer di JavaFX fa partire un fotogramma, con un orologio finto. */
class FramePacingTest {
    private static final long MS = 1_000_000;
    private long now = 1_000 * MS;
    private boolean drawing;
    private final FramePacing pacing = new FramePacing(() -> drawing, () -> now);

    /** Il primo fotogramma: da lì in poi si misura. */
    @BeforeEach
    void primoFotogramma() {
        pacing.frame();
    }

    @Test
    void unColpoConUnDisegnoInCorsoNonFaPartireNulla() {
        drawing = true;
        assertFalse(pacing.tick());
        drawing = false;
        assertTrue(pacing.tick(), "da fermo il timer fa partire il fotogramma");
    }

    @Test
    void aSessantaFotogrammiAlSecondoIlTimerRestaSempreInAttesa() {
        drawing = true;
        for (int i = 0; i < 1_000; i++) {
            assertFalse(pacing.tick(), "fotogramma " + i);
            now += 16_670_000;
            pacing.frame();
        }
    }

    @Test
    void siMuoveChiScorreENonIlCursoreDelTesto() {
        assertFalse(pacing.moved());
        for (int i = 0; i < 10; i++) {
            now += 500 * MS;
            pacing.drawn();
        }
        assertFalse(pacing.moved(), "il cursore lampeggia e basta");
        now += 17 * MS;
        pacing.drawn();
        assertTrue(pacing.moved());
        now += FramePacing.MOVING_NANOS - MS;
        assertTrue(pacing.moved(), "chi scorre a scatti si ferma per poco");
        now += MS;
        assertFalse(pacing.moved());
    }

    @Test
    void lavoroEDisegnoCheNonStannoInUnPeriodoTornanoASovrapporsi() {
        drawing = true;
        assertEquals(FramePacing.LATE_FRAMES, longFramesUntilOverlap());
        frame(0, 0);
        now += FramePacing.OVERLAP_NANOS - MS;
        assertTrue(pacing.tick(), "ancora sovrapposti");
        now += 2 * MS;
        assertFalse(pacing.tick(), "poi si riprova al ritmo dello schermo");
        pacing.frame();
        assertEquals(FramePacing.LATE_AGAIN, longFramesUntilOverlap(), "se non basta ancora ci si torna presto");
    }

    @Test
    void unFotogrammaLungoOgniTantoNonCambiaNulla() {
        drawing = true;
        for (int i = 0; i < 40; i++) {
            assertFalse(pacing.tick());
            frame(i % FramePacing.LATE_FRAMES == 0 ? 16 : 50, 0);
        }
    }

    /** Come «Carica tutte»: il disegno finisce in tempo, ma il thread JavaFX ha altro da fare prima. */
    @Test
    void ilRitardoPerAltroLavoroNonConta() {
        drawing = true;
        for (int i = 0; i < 100; i++) {
            assertFalse(pacing.tick(), "fotogramma " + i);
            frame(10, 40);
        }
    }

    @Test
    void ilFotogrammaDopoPuoPartirePrimaCheSiSegniLaFineDelDisegno() {
        drawing = true;
        for (int i = 0; i < FramePacing.LATE_FRAMES; i++) {
            assertTrue(pacing.worked());
            now += 33 * MS;
            pacing.frame();
        }
        assertTrue(pacing.tick(), "ora il timer conta");
    }

    /** Con il processore occupato la fine di un disegno si segna quando il fotogramma dopo è già cominciato. */
    @Test
    void laFineSegnataInRitardoNonValePerIlFotogrammaDopo() {
        drawing = true;
        for (int i = 0; i < FramePacing.LATE_FRAMES; i++) {
            long before = pacing.started();
            assertTrue(pacing.worked());
            now += 33 * MS;
            pacing.frame();
            now += 1_000;
            pacing.rendered(before);
        }
        assertTrue(pacing.tick(), "ora il timer conta");
    }

    @Test
    void unaPausaSenzaColpiSaltatiNonEUnRitardo() {
        for (int i = 0; i < 20; i++) {
            assertTrue(pacing.tick());
            assertFalse(pacing.worked(), "niente da disegnare, niente da misurare");
            now += 500 * MS;
            pacing.frame();
        }
        drawing = true;
        assertFalse(pacing.tick());
    }

    /** Se JavaFX cambia i campi interni la correzione si spegne da sola: qui la build lo dice. */
    @Test
    void iCampiInterniDiJavaFxCiSono() {
        assertDoesNotThrow(() -> new FramePacing.Internals(null));
    }

    private int longFramesUntilOverlap() {
        int frames = 0;
        while (!pacing.tick() && frames < 100) {
            frame(33, 0);
            frames++;
        }
        return frames;
    }

    /** Un fotogramma che finisce di disegnarsi dopo {@code own} ms, e quello dopo che comincia {@code other} ms più tardi. */
    private void frame(int own, int other) {
        pacing.worked();
        now += own * MS;
        pacing.rendered(pacing.started());
        now += other * MS;
        pacing.frame();
    }
}

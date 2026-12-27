package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Gli aggiornamenti chiesti molte volte di seguito, con un orologio finto. */
class PacedTest {

    private final List<Double> shown = new ArrayList<>();
    private double now;
    private double due = Double.NaN;
    private Runnable then;
    private double every = 100;
    private double cost;

    private final Paced paced = new Paced(() -> {
        shown.add(now);
        now += cost;
    }, () -> every, () -> Math.round(now * 1e6), new Paced.Timer() {
        @Override
        public void start(double millis, Runnable next) {
            assertEquals(Double.NaN, due, "un'attesa alla volta");
            due = now + millis;
            then = next;
        }

        @Override
        public void stop() {
            due = Double.NaN;
        }
    });

    /** Passa il tempo: ciò che era in attesa parte quando tocca a lui. */
    private void at(double millis) {
        if (due <= millis) {
            now = Math.max(now, due);
            due = Double.NaN;
            then.run();
        }
        now = Math.max(now, millis);
    }

    @Test
    void laPrimaVoltaSiAggiornaSubito() {
        paced.request();
        assertEquals(List.of(0.0), shown);
    }

    @Test
    void leRichiesteDiSeguitoDiventanoUnAggiornamentoOgniTanto() {
        for (int ms = 0; ms <= 1000; ms++) {
            at(ms);
            paced.request();
        }
        assertEquals(List.of(0.0, 100.0, 200.0, 300.0, 400.0, 500.0, 600.0, 700.0, 800.0, 900.0, 1000.0), shown);
    }

    @Test
    void lUltimaRichiestaNonSiPerde() {
        paced.request();
        at(10);
        paced.request();
        at(5000);
        assertEquals(List.of(0.0, 100.0), shown);
    }

    @Test
    void dopoUnaPausaSiAggiornaSubito() {
        paced.request();
        at(150);
        paced.request();
        assertEquals(List.of(0.0, 150.0), shown);
    }

    @Test
    void adessoFaSoloCioCheAspetta() {
        paced.now();
        assertEquals(List.of(), shown);
        paced.request();
        at(10);
        paced.now();
        assertEquals(List.of(0.0), shown);
        paced.request();
        paced.now();
        assertEquals(List.of(0.0, 10.0), shown);
        at(1000);
        assertEquals(List.of(0.0, 10.0), shown);
    }

    /** L'attesa parte dalla fine: un aggiornamento lento lascia comunque il tempo di lavorare. */
    @Test
    void unAggiornamentoLentoNonSiAttaccaAlProssimo() {
        cost = 80;
        paced.request();
        paced.request();
        at(500);
        assertEquals(List.of(0.0, 180.0), shown);
    }

    @Test
    void lAttesaPuoCrescere() {
        paced.request();
        every = 300;
        at(1);
        paced.request();
        at(1000);
        assertEquals(List.of(0.0, 300.0), shown);
    }
}

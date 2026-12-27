package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.engine.ScriptRunner;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** La logica degli strumenti che non ha bisogno di finestre. */
class StrumentiLogicaTest {

    @Test
    void laDashboardCalcolaIRitmiDaiContatoriCumulativi() {
        StatsSeries s = new StatsSeries();
        var first = s.add(3, 100, 1000, 0);
        assertEquals(3, first.sessions());
        assertTrue(Double.isNaN(first.transactionsPerSecond()), "alla prima lettura il ritmo non si sa");
        var second = s.add(4, 120, 1600, 2_000_000_000L);
        assertEquals(10, second.transactionsPerSecond(), 1e-9);
        assertEquals(300, second.readsPerSecond(), 1e-9);
        var restarted = s.add(1, 5, 10, 4_000_000_000L);
        assertTrue(Double.isNaN(restarted.transactionsPerSecond()), "un contatore che torna indietro non è un ritmo");
        var after = s.add(1, 9, 30, 6_000_000_000L);
        assertEquals(2, after.transactionsPerSecond(), 1e-9);
    }

    @Test
    void unValoreDelleStatisticheNonNumericoEMancante() {
        assertEquals(42.5, StatsSeries.number(" 42.5 "));
        assertTrue(Double.isNaN(StatsSeries.number(null)));
        assertTrue(Double.isNaN(StatsSeries.number("n/d")));
    }

    @Test
    void ilRegistroDelloScriptAccorciaLeIstruzioniLunghe() {
        String sql = "INSERT INTO t VALUES (" + "1, ".repeat(80) + "1)";
        String line = ScriptRunDialog.line(new ScriptRunner.Step(2, 5, sql, "", Duration.ofMillis(7), 1));
        assertTrue(line.startsWith("2/5  OK (1) 7 ms  INSERT INTO t"), line);
        assertTrue(line.endsWith("..."), line);
        String failed = ScriptRunDialog.line(new ScriptRunner.Step(3, 5, "SELEC 1", "sintassi", Duration.ZERO, -1));
        assertTrue(failed.startsWith("3/5  ") && failed.endsWith("  SELEC 1") && !failed.contains("OK"), failed);
    }
}

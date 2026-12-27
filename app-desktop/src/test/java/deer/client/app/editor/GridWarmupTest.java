package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ExecutionResult;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Quando la griglia si scalda, e con quali righe. */
class GridWarmupTest {
    @Test
    void nonCominciaSubitoDopoLaPrimaScheda() {
        assertFalse(GridWarmup.idle(999, 0, 0));
        assertTrue(GridWarmup.idle(1_000, 0, 0));
    }

    @Test
    void aspettaCheLUtenteSmettaDiScrivereEDiMuovereIlMouse() {
        long lastInput = 10_000;
        assertFalse(GridWarmup.idle(10_000, 0, lastInput));
        assertFalse(GridWarmup.idle(10_499, 0, lastInput));
        assertTrue(GridWarmup.idle(10_500, 0, lastInput));
    }

    @Test
    void aspettaCheOgniQueryFinisca() {
        Object first = new Object();
        Object second = new Object();
        GridWarmup.running(first, true);
        GridWarmup.running(second, true);
        GridWarmup.running(first, false);
        assertTrue(GridWarmup.busy());
        GridWarmup.running(second, false);
        assertFalse(GridWarmup.busy());
    }

    @Test
    void leRigheInventateHannoOgniTipoDiCella() {
        ExecutionResult.Rows rows = GridWarmup.result(6, 6, 0);
        assertEquals(6, rows.columns().size());
        assertEquals(6, rows.rows().size());
        Set<Class<?>> types = new HashSet<>();
        boolean nulls = false;
        for (List<Object> row : rows.rows()) {
            assertEquals(6, row.size());
            for (Object v : row) {
                nulls |= v == null;
                if (v != null) {
                    types.add(v.getClass());
                }
            }
        }
        assertTrue(nulls, "serve almeno un NULL");
        assertEquals(Set.of(Long.class, String.class, BigDecimal.class, Boolean.class), types);
    }

    @Test
    void leColonneSpostateHannoAltriNomi() {
        List<String> first = GridWarmup.result(1, 6, 0).columns().stream().map(c -> c.label()).toList();
        List<String> shifted = GridWarmup.result(1, 9, 3).columns().stream().map(c -> c.label()).toList();
        assertEquals(9, shifted.size());
        assertFalse(first.equals(shifted.subList(0, 6)));
    }
}

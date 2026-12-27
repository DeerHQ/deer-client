package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Quanto fa ogni pezzo della preparazione della griglia. */
class GridPreparationTest {
    /** I pezzi fatti se ognuno dura {@code millis}. */
    private static List<GridPreparation.Step> steps(GridPreparation.Plan plan, double millis) {
        List<GridPreparation.Step> steps = new ArrayList<>();
        for (GridPreparation.Step step = plan.next(); step != null; step = plan.next()) {
            steps.add(step);
            assertTrue(steps.size() < 200, "non finisce");
            plan.done(millis);
        }
        return steps;
    }

    @Test
    void primaLIntestazionePoiLeRighePoiLeColonne() {
        List<GridPreparation.Step> steps = steps(new GridPreparation.Plan(4, 3), 12);
        assertEquals(List.of(new GridPreparation.Step(0, 0, 1), new GridPreparation.Step(1, 0, 1),
                new GridPreparation.Step(2, 0, 1), new GridPreparation.Step(3, 0, 1),
                new GridPreparation.Step(GridPreparation.ROWS, 0, 1), new GridPreparation.Step(GridPreparation.ROWS, 1, 2),
                new GridPreparation.Step(GridPreparation.ROWS, 2, 3)), steps.subList(0, 7));
    }

    @Test
    void ogniColonnaInVistaSiPreparaUnaVoltaSola() {
        for (double millis : new double[] {1, 12, 20}) {
            int next = 1;
            for (GridPreparation.Step step : steps(new GridPreparation.Plan(25, 10), millis)) {
                if (step.from() > 0) {
                    assertEquals(next < 10 ? GridPreparation.ROWS : 0, step.rows());
                    assertEquals(next, step.from());
                    next = step.to();
                }
            }
            // In fondo le intestazioni fuori vista, senza righe: il primo risultato le mostra tutte.
            assertEquals(GridPreparation.COLUMNS, next);
        }
    }

    @Test
    void piuPezziNelloStessoFotogrammaSoloSeSonoBrevi() {
        assertTrue(GridPreparation.another(1, 1));
        assertTrue(GridPreparation.another(4, 2));
        // Il prossimo può essere il doppio: con quello si passerebbe il limite.
        assertFalse(GridPreparation.another(4, 4));
        assertFalse(GridPreparation.another(12, 12));
    }

    @Test
    void conPezziBreviNeServonoMeno() {
        assertTrue(steps(new GridPreparation.Plan(25, 10), 1).size()
                < steps(new GridPreparation.Plan(25, 10), 12).size());
    }

    @Test
    void dopoQuattroPezziLentiDiSeguitoSiFerma() {
        assertEquals(4, steps(new GridPreparation.Plan(25, 10), 60).size());
        GridPreparation.Plan plan = new GridPreparation.Plan(25, 10);
        for (double millis : new double[] {60, 60, 60, 10, 60, 60, 60}) {
            plan.done(millis);
        }
        assertTrue(plan.next() != null);
        plan.done(60);
        assertNull(plan.next());
    }
}

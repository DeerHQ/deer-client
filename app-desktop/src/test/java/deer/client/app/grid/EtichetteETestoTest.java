package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Types;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class EtichetteETestoTest {
    @Test
    void ilGruppoDeiNullDelPivotHaUnEtichetta() {
        assertEquals(List.of("[NULL]", "Roma"), AnalysisValues.keyCells(Arrays.asList(null, "Roma")));
    }

    @Test
    void unBooleanoScrittoMaleSiSegnaPrimaDiSalvare() {
        assertNotNull(ValueEditors.booleanProblem(Types.BIT, "bool", "forse"));
        assertNull(ValueEditors.booleanProblem(Types.BIT, "bool", "true"));
        assertNull(ValueEditors.booleanProblem(Types.BOOLEAN, "BOOLEAN", ""));
        assertNull(ValueEditors.booleanProblem(Types.BIT, "BIT", "101"));
    }
}

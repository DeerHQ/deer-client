package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class OracleActivityTest {
    @Test
    void laChiusuraContieneIlNodo() {
        assertEquals("ALTER SYSTEM KILL SESSION '12,345,@2' IMMEDIATE",
                new OraclePlugin().terminateSessionSql("12,345,@2").orElseThrow());
    }

    @Test
    void lIdentificatoreDelPianoNonPassaSeHaUnAltraForma() {
        assertThrows(IllegalArgumentException.class,
                () -> new OracleActivity().statementPlanSql("x' OR '1'='1:0:1"));
    }
}

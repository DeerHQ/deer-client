package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class OracleInvisibleIndexesTest {
    @Test
    void lIndicePropostoDiventaInvisibileConUnNomeDiProva() throws Exception {
        var t = OracleInvisibleIndexes.trial("CREATE INDEX \"ADA\".\"T_C_IDX\" ON \"ADA\".\"T\" (\"C\");",
                "DC_PROVA_1", true, 10);
        assertEquals("CREATE INDEX \"ADA\".DC_PROVA_1 ON \"ADA\".\"T\" (\"C\") INVISIBLE ONLINE", t.create());
        assertEquals("DROP INDEX \"ADA\".DC_PROVA_1 ONLINE", t.drop());
        assertEquals("CREATE INDEX DC_PROVA_1 ON t (a, b) INVISIBLE",
                OracleInvisibleIndexes.trial("create index i on t (a, b)", "DC_PROVA_1", false, -1).create());
    }

    @Test
    void unIndiceUnicoOUnAltraIstruzioneNonSiProvano() {
        for (String sql : new String[] {"CREATE UNIQUE INDEX i ON t (a)", "DROP TABLE t",
            "CREATE INDEX i ON t (a); DROP TABLE t"}) {
            assertThrows(SQLException.class, () -> OracleInvisibleIndexes.trial(sql, "DC_PROVA_1", true, -1), sql);
        }
    }
}

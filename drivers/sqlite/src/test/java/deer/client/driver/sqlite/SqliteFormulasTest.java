package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.DriverManager;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** La formula di una colonna calcolata letta dal {@code CREATE TABLE}. */
class SqliteFormulasTest {
    @Test
    void siLeggonoSoloLeFormuleDelleColonneCalcolate() throws Exception {
        String sql = """
                CREATE TABLE "prezzi, (as)" (
                    base INT DEFAULT (1 + 1) CHECK (CAST(base AS INT) > 0), -- totale AS (base * 9)
                    totale INT GENERATED ALWAYS AS (base*2),
                    [Con "nome"] TEXT AS (replace('a, (b' , ',', "base") || base) STORED NOT NULL,
                    "a""b" NUMERIC(10,2) AS ( round( base , 2 ) * (base + 1) ) VIRTUAL,
                    CHECK (totale > 0)
                )""";
        try (var c = DriverManager.getConnection("jdbc:sqlite::memory:"); var st = c.createStatement()) {
            st.execute(sql);
        }
        assertEquals(Map.of(
                "totale", "AS (base * 2) VIRTUAL",
                "con \"nome\"", "AS (replace('a, (b', ',', \"base\") || base) STORED",
                "a\"b", "AS (round(base, 2) * (base + 1)) VIRTUAL"), SqliteFormulas.of(sql));
    }
}

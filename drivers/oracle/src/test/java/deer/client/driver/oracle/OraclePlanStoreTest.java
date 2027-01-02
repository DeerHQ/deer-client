package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.stream.Stream;

import deer.client.db.admin.AdminStatement;
import org.junit.jupiter.api.Test;

class OraclePlanStoreTest {
    @Test
    void senzaLicenzaNessunaIstruzioneChiamaLeFunzioniAPagamento() {
        OraclePlanStore s = new OraclePlanStore();
        Stream<String> free = Stream.concat(
                Stream.of(s.plansSql("x"), s.plansOfSql("h"), s.forcedSql(), s.cursorsSql(""), s.outlinesSql(),
                        s.verifyScript("h", "p")),
                Stream.of(s.force("h", "p"), s.unforce("h", "p"), s.capture("id", "1", true),
                        s.applyTo("id", "1", "SELECT 1 FROM dual"), s.accept("h", "p"), s.drop("h", "p"),
                        s.export("u", "t", "h"), s.load("u", "t")).flatMap(java.util.List::stream)
                        .map(AdminStatement::sql));
        free.forEach(sql -> assertFalse(sql.matches("(?is).*(dbms_sqltune|dbms_advisor|sql_profile|dba_advisor).*"),
                sql));
    }
}

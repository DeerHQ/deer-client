package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import deer.client.db.admin.LoginSpec;
import org.junit.jupiter.api.Test;

class SqlServerAccessiTest {
    @Test
    void laPasswordDiUnAccessoNonCompareNellAnteprima() {
        try (Secret pw = Secret.of("Prova'Segreta1")) {
            var s = new SqlServerPlugin().admin()
                    .createLogin(new LoginSpec("mario", LoginSpec.Kind.PASSWORD, pw, "", "vendite", ""));
            assertFalse(s.shown().contains("Segreta"), s.shown());
            assertFalse(s.toString().contains("Segreta"), s.toString());
            assertTrue(s.sql().contains("Prova''Segreta1"));
        }
    }
}

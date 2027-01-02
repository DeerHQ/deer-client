package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import org.junit.jupiter.api.Test;

class StrumentiPacchettiTest {
    @Test
    void conUnaPasswordLOperazioneNonParte() {
        var profile = ConnectionProfile.create("x", "sqlserver");
        assertTrue(new SqlServerPackages(true).connectionArguments(profile, true, "db").isEmpty());
    }
}

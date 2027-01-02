package deer.client.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.security.KeyKind;
import deer.client.db.security.SecurityKey;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class SecurityKeyTest {
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 1);

    private static SecurityKey certificate(LocalDate expiry, SecurityKey.Copy copy) {
        return new SecurityKey(KeyKind.CERTIFICATE, "master", "c", "", expiry, List.of(), copy, null);
    }

    @Test
    void scadenzaECopiaDannoGliAvvisi() {
        assertEquals(List.of(SecurityKey.Warning.EXPIRING),
                certificate(TODAY.plusDays(10), SecurityKey.Copy.RECORDED).warnings(TODAY));
        assertEquals(List.of(SecurityKey.Warning.EXPIRED, SecurityKey.Warning.NO_COPY),
                certificate(TODAY.minusDays(1), SecurityKey.Copy.MISSING).warnings(TODAY));
        assertEquals(List.of(SecurityKey.Warning.COPY_UNKNOWN),
                certificate(TODAY.plusYears(2), SecurityKey.Copy.UNKNOWN).warnings(TODAY));
    }
}

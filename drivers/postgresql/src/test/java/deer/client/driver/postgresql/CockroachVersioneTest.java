package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** La versione del server che si legge in «Prova la connessione», senza server. */
class CockroachVersioneTest {
    @Test
    void laVersioneEQuellaDiCockroachNonQuellaDiPostgres() {
        assertEquals(Optional.of("CockroachDB 26.4.2"), CockroachPlugin.serverVersion(
                "CockroachDB CCL v26.4.2 (x86_64-pc-linux-gnu, built 2026/12/01 10:00:00, go1.25.5)"));
        assertEquals(Optional.of("CockroachDB 27.1.0-beta.1"), CockroachPlugin.serverVersion(
                "CockroachDB OSS v27.1.0-beta.1 (aarch64)"));
    }

    @Test
    void unAltroServerNonDiventaCockroach() {
        assertEquals(Optional.empty(), CockroachPlugin.serverVersion("PostgreSQL 17.2 on x86_64, v13"));
        assertEquals(Optional.empty(), CockroachPlugin.serverVersion((String) null));
    }
}

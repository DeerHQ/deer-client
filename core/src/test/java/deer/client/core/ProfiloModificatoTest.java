package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Quando un profilo modificato apre ancora la stessa connessione ({@link ConnectionProfile#opensLike}). */
class ProfiloModificatoTest {
    private static final ConnectionProfile BASE = profile("A", "db1", Environment.DEV, "", false, true, false);

    private static ConnectionProfile profile(String name, String database, Environment environment, String folder,
            boolean readOnly, boolean autoCommit, boolean savePassword) {
        return new ConnectionProfile("id", name, "postgresql", "server", 5432, database, "io", "", Map.of(),
                environment, folder, readOnly, autoCommit, savePassword);
    }

    @Test
    void nomeCartellaEPasswordNonCambianoLaConnessione() {
        assertTrue(BASE.opensLike(profile("B", "db1", Environment.DEV, "Clienti", false, true,
                true)));
    }

    @Test
    void indirizzoEProtezioniLaCambiano() {
        assertFalse(BASE.opensLike(profile("A", "db2", Environment.DEV, "", false, true, false)));
        assertFalse(BASE.opensLike(profile("A", "db1", Environment.PROD, "", false, true, false)));
        assertFalse(BASE.opensLike(profile("A", "db1", Environment.DEV, "", true, true, false)));
        assertFalse(BASE.opensLike(profile("A", "db1", Environment.DEV, "", false, false, false)));
        assertFalse(BASE.opensLike(BASE.withEndpoint("altro", 5432)));
        assertFalse(BASE.opensLike(BASE.withOptions(BASE.options()
                .withEditorConnection(ConnectionOptions.EditorConnection.PER_EDITOR))));
        assertFalse(BASE.opensLike(BASE.withId("altro")));
    }
}

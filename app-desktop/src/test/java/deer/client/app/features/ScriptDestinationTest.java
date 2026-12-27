package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Quando la connessione di uno script porta ancora allo stesso database. */
class ScriptDestinationTest {
    private static ConnectionProfile profile(String name, String host, String database, Environment environment,
            boolean readOnly, ConnectionOptions options) {
        return new ConnectionProfile("b", name, "postgresql", host, 5432, database, "ada", "", Map.of(), environment,
                "", readOnly, true, false, options);
    }

    private static final ConnectionProfile COMPARED = profile("B", "db.esempio", "ufficio", Environment.DEV, false,
            ConnectionOptions.DEFAULTS);

    @Test
    void unNomeUnAmbienteOLaSolaLetturaDiversiNonCambianoIlDatabase() {
        assertTrue(ScriptDestination.samePlace(COMPARED, profile("B nuovo", "db.esempio", "ufficio",
                Environment.PROD, true, ConnectionOptions.DEFAULTS.withKeepAlive(30, true))));
    }

    @Test
    void unServerUnDatabaseOUnAvvioDiversiPortanoAltrove() {
        assertFalse(ScriptDestination.samePlace(COMPARED, profile("B", "altro.esempio", "ufficio", Environment.DEV,
                false, ConnectionOptions.DEFAULTS)));
        assertFalse(ScriptDestination.samePlace(COMPARED, profile("B", "db.esempio", "archivio", Environment.DEV,
                false, ConnectionOptions.DEFAULTS)));
        assertFalse(ScriptDestination.samePlace(COMPARED, profile("B", "db.esempio", "ufficio", Environment.DEV,
                false, ConnectionOptions.DEFAULTS.withStartup(List.of("USE archivio"), "", ""))));
    }
}

package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link RelazioniTraOmonimeTest} su un PostgreSQL vero, con il padre letto dal catalogo. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; crea uno schema e due tabelle in quello corrente, e li toglie.
 */
@Tag("servizio")
class RelazioniTraOmonimeIntegrationTest {
    @TempDir
    private Path dir;

    @Test
    void ilVincoloPuntaAlPadreDelloSchemaDelDiagramma() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                RelazioniTraOmonimeTest.prepare(s);
                RelazioniTraOmonimeTest.relate(s);
                var rows = (ExecutionResult.Rows) RelazioniTraOmonimeTest.run(s, "SELECT c.conname, n.nspname"
                        + " FROM pg_constraint c JOIN pg_class p ON p.oid = c.confrelid"
                        + " JOIN pg_namespace n ON n.oid = p.relnamespace"
                        + " WHERE c.connamespace = 'dcrelazioni_vendite'::regnamespace AND c.contype = 'f' ORDER BY 1");
                assertEquals(List.of(List.<Object>of("fk_richieste_utenti", RelazioniTraOmonimeTest.SCHEMA),
                        List.<Object>of("fk_righe_prodotti", RelazioniTraOmonimeTest.SCHEMA)), rows.rows());
                RelazioniTraOmonimeTest.checkParents(s);
            } finally {
                clean(s);
            }
        }
    }

    private DatabaseSession open() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile, pw);
        }
    }

    private static void clean(DatabaseSession s) {
        RelazioniTraOmonimeTest.run(s, "DROP SCHEMA IF EXISTS " + RelazioniTraOmonimeTest.SCHEMA + " CASCADE");
        RelazioniTraOmonimeTest.run(s, "DROP TABLE IF EXISTS " + RelazioniTraOmonimeTest.USERS + ", "
                + RelazioniTraOmonimeTest.PRODUCTS + " CASCADE");
    }
}

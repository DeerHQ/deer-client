package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.core.Secret;
import deer.client.db.JdbcMetadata;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le chiavi lette da {@code pg_constraint} sono le stesse che dà pgJDBC, anche
 * nei casi dove le due query potrebbero dividersi: partizioni, chiavi composte
 * in un altro ordine, colonne eliminate, {@code INCLUDE}, riferimenti a un
 * vincolo unico e a un altro schema, tutte le regole. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; tutto sta in una transazione annullata, e così
 * si prova anche che la lettura non la rovina.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresKeysIntegrationTest {
    private static final String SCHEMA = "Chiavi di prova";
    private static final String SCENARIO = """
            CREATE SCHEMA "Chiavi di prova_altro";
            CREATE TABLE "Chiavi di prova_altro".lontana (id int PRIMARY KEY);
            CREATE SCHEMA "Chiavi di prova";
            SET LOCAL search_path = "Chiavi di prova";
            CREATE TABLE parti (a int, b text, c int, PRIMARY KEY (c, a)) PARTITION BY RANGE (c);
            CREATE TABLE parti_1 PARTITION OF parti FOR VALUES FROM (0) TO (10);
            CREATE TABLE figlia (x int, y int, z int, "Città" int PRIMARY KEY, tolta int,
                CONSTRAINT composta FOREIGN KEY (y, x) REFERENCES parti (c, a) ON DELETE CASCADE ON UPDATE SET NULL,
                CONSTRAINT aa FOREIGN KEY (z) REFERENCES figlia ("Città") ON DELETE SET DEFAULT,
                CONSTRAINT zz FOREIGN KEY (z) REFERENCES figlia ("Città") ON UPDATE RESTRICT);
            ALTER TABLE figlia DROP COLUMN tolta;
            ALTER TABLE figlia ADD COLUMN w int REFERENCES "Chiavi di prova_altro".lontana;
            CREATE TABLE unica (k int UNIQUE, i int, PRIMARY KEY (i) INCLUDE (k));
            CREATE TABLE verso_unica (k int REFERENCES unica (k));
            CREATE TABLE senza (n int);
            """;

    @Test
    void leChiaviDelloSchemaSonoQuelleDelDriver(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        var profile = PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1),
                u.getUserInfo(), true);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile, pw, dir)) {
            List<List<TableInfo>> read = s.metadata().read(PostgresKeysIntegrationTest::both).join();
            assertEquals(6, read.getFirst().size(), read.getFirst().toString());
            assertEquals(read.getFirst(), read.getLast());
        }
    }

    private static List<List<TableInfo>> both(Connection c) throws SQLException {
        boolean auto = c.getAutoCommit();
        boolean readOnly = c.isReadOnly();
        // La connessione dei metadati è di sola lettura: la prova ci crea le sue tabelle, e le annulla.
        c.setReadOnly(false);
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            st.execute(SCENARIO);
            return List.of(JdbcMetadata.schemaModel(c, null, SCHEMA, true),
                    new PostgresPlugin().schemaModel(c, null, SCHEMA));
        } finally {
            c.rollback();
            c.setAutoCommit(auto);
            c.setReadOnly(readOnly);
        }
    }
}

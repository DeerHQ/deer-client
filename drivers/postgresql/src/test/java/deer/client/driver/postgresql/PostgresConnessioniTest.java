package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/** Come PostgreSQL e CockroachDB si riconoscono e che SQL scrive CockroachDB: non serve un server. */
class PostgresConnessioniTest {
    private static ConnectionProfile profile(String driver, int port, String database) {
        return new ConnectionProfile("1", "c", driver, "db.local", port, database, "ada", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void postgresqlSiRiconosceDaUrlNomiEImmagini() {
        var pg = new PostgresPlugin();
        assertTrue(pg.acceptsUrl("JDBC:PostgreSQL://h/db"));
        assertFalse(pg.acceptsUrl("jdbc:mysql://h/db"));
        assertTrue(pg.knownNames().containsAll(List.of("postgres", "postgresql", "postgres-jdbc")));
        assertTrue(pg.dockerImages().containsAll(List.of("postgres", "bitnami/postgresql")));
        assertEquals(List.of(5432), pg.discoveryPorts());
        assertEquals(List.of("pgadmin", "pgpass"),
                pg.connectionFileFormats().stream().map(ConnectionFileFormat::id).toList());
        assertEquals(ConnectionFileFormat.Kind.PASSWORDS, pg.connectionFileFormats().get(1).kind());
    }

    @Test
    void postgresqlNonFingeDiRiconoscereUnaPasswordScaduta() {
        var pg = new PostgresPlugin();
        assertFalse(pg.passwordExpired("28P01", 0, "password authentication failed for user \"ada\""));
        assertFalse(pg.canChangeExpiredPassword());
    }

    @Test
    void cockroachUsaLaSuaPortaEDefaultdb() {
        var crdb = new CockroachPlugin();
        assertEquals("cockroachdb", crdb.id());
        assertEquals(26257, crdb.defaultPort());
        assertEquals("jdbc:postgresql://db.local:26257/defaultdb?ApplicationName=Deer%20Client",
                crdb.jdbcUrl(profile("cockroachdb", 0, "")));
        assertEquals("jdbc:postgresql://db.local:26000/banca?ApplicationName=Deer%20Client",
                crdb.jdbcUrl(profile("cockroachdb", 26000, "banca")));
        assertEquals("org.postgresql.Driver", crdb.driverSource().driverClass());
        assertEquals(List.of(26257), crdb.discoveryPorts());
    }

    @Test
    void cockroachNascondeISuoiSchemiDiSistema() {
        var crdb = new CockroachPlugin();
        assertTrue(crdb.isSystemSchema("crdb_internal"));
        assertTrue(crdb.isSystemSchema("pg_extension"));
        assertTrue(crdb.isSystemSchema("PG_CATALOG"));
        assertFalse(crdb.isSystemSchema("public"));
    }

    @Test
    void cockroachSpiegaEMostraIlDdlASuoModo() {
        var crdb = new CockroachPlugin();
        assertEquals(List.of("EXPLAIN SELECT 1"), crdb.explain("SELECT 1;", false));
        assertEquals(List.of("EXPLAIN ANALYZE SELECT 1"), crdb.explain("SELECT 1", true));
        var t = new MetaNode(MetaKind.TABLE, "conti", null, "public", null, null, "", false);
        assertEquals("SHOW CREATE TABLE \"public\".\"conti\"", crdb.showCreate(t).orElseThrow());
        var v = new MetaNode(MetaKind.VIEW, "grandi", null, "public", null, null, "", false);
        assertEquals("SHOW CREATE VIEW \"public\".\"grandi\"", crdb.showCreate(v).orElseThrow());
        var i = new MetaNode(MetaKind.INDEX, "idx", null, "public", "conti", null, "", false);
        assertTrue(crdb.showCreate(i).isEmpty());
        assertEquals(1, crdb.extraFolders().size(), "solo le sequenze");
        assertTrue(crdb.backupTool().isEmpty(), "pg_dump non funziona con CockroachDB");
        assertTrue(crdb.statsQuery().isEmpty());
    }

    @Test
    void cockroachChiudeSessioniConIdEsadecimali() {
        var crdb = new CockroachPlugin();
        assertTrue(crdb.sessionsQuery().orElseThrow().contains("crdb_internal.cluster_sessions"));
        String id = "15D0D4A4B0C3E0F80000000000000001";
        assertEquals("CANCEL SESSION IF EXISTS '15d0d4a4b0c3e0f80000000000000001'",
                crdb.terminateSessionSql(id).orElseThrow());
        assertTrue(crdb.cancelSessionSql(id).orElseThrow()
                .startsWith("CANCEL QUERIES IF EXISTS SELECT query_id FROM [SHOW CLUSTER QUERIES]"));
        assertThrows(IllegalArgumentException.class, () -> crdb.terminateSessionSql("1' OR '1'='1"));
        assertThrows(IllegalArgumentException.class, () -> crdb.cancelSessionSql(""));
        assertThrows(IllegalArgumentException.class, () -> crdb.cancelSessionSql(null));
    }

    @Test
    void cockroachSiRiconosceEDivideGliUrlConPostgresql() {
        var crdb = new CockroachPlugin();
        assertTrue(crdb.acceptsUrl("jdbc:postgresql://h:26257/defaultdb"), "stesso URL: si chiede all'utente");
        assertTrue(crdb.knownNames().containsAll(List.of("cockroachdb", "cockroach")));
        assertTrue(crdb.dockerImages().contains("cockroachdb/cockroach"));
        assertTrue(crdb.connectionFileFormats().isEmpty(), "pgAdmin e .pgpass sono già del plugin PostgreSQL");
    }

    @Test
    void entrambiIPluginSiTrovanoConServiceLoader() {
        List<String> ids = ServiceLoader.load(deer.client.db.DatabasePlugin.class).stream()
                .map(p -> p.get().id()).toList();
        assertTrue(ids.containsAll(List.of("postgresql", "cockroachdb")), ids.toString());
    }
}

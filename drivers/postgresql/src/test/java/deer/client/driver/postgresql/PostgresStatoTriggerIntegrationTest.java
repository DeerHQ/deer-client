package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Lo stato di un trigger nel DDL della tabella e nel suo sorgente, su un PostgreSQL vero. */
@org.junit.jupiter.api.Tag("servizio")
class PostgresStatoTriggerIntegrationTest {
    private static final PostgresPlugin PLUGIN = new PostgresPlugin();

    private static Connection connect() throws SQLException {
        URI u = PostgresIntegrationTest.server();
        Connection c = DriverManager.getConnection("jdbc:postgresql://" + u.getHost() + ":" + u.getPort()
                + u.getPath(), u.getUserInfo(), System.getenv("DEER_CLIENT_TEST_PG_PASSWORD"));
        // Tutto in una transazione annullata: nel database non resta niente.
        c.setAutoCommit(false);
        return c;
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, "incassi", null, null, "", false);
    }

    private static List<String> rows(Statement st, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static List<String> states(Statement st, String table) throws SQLException {
        return rows(st, "SELECT tgname || ' ' || tgenabled::text FROM pg_trigger WHERE tgrelid = 'incassi." + table
                + "'::regclass AND NOT tgisinternal ORDER BY tgname");
    }

    private static void function(Statement st) throws SQLException {
        st.execute("""
                CREATE SCHEMA incassi;
                CREATE FUNCTION incassi.sconto() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN NEW.prezzo := NEW.prezzo - 10; RETURN NEW; END $$;
                """);
    }

    @Test
    void laCopiaHaITriggerNelloStessoStato() throws Exception {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            function(st);
            st.execute("CREATE TABLE incassi.fatture (prezzo int)");
            for (String name : List.of("acceso", "\"Saldi\"", "sempre", "replica")) {
                st.execute("CREATE TRIGGER " + name + " BEFORE INSERT ON incassi.fatture FOR EACH ROW "
                        + "EXECUTE FUNCTION incassi.sconto()");
            }
            st.execute("""
                    ALTER TABLE incassi.fatture DISABLE TRIGGER acceso;
                    ALTER TABLE incassi.fatture ENABLE TRIGGER acceso;
                    ALTER TABLE incassi.fatture DISABLE TRIGGER "Saldi";
                    ALTER TABLE incassi.fatture ENABLE ALWAYS TRIGGER sempre;
                    ALTER TABLE incassi.fatture ENABLE REPLICA TRIGGER replica;
                    """);
            List<String> before = states(st, "fatture");
            assertEquals(List.of("Saldi D", "acceso O", "replica R", "sempre A"), before);
            String ddl = PLUGIN.ddl(c, table("fatture"));
            assertFalse(ddl.contains("TRIGGER acceso;"), ddl);
            st.execute("ALTER TABLE incassi.fatture RENAME TO originale");
            st.execute(ddl);
            assertEquals(before, states(st, "fatture"), ddl);
            // Accesi restano «acceso» e «sempre»: due sconti nell'originale e nella copia.
            st.execute("INSERT INTO incassi.originale VALUES (100); INSERT INTO incassi.fatture VALUES (100)");
            assertEquals(List.of("80"), rows(st, "SELECT prezzo FROM incassi.originale"));
            assertEquals(List.of("80"), rows(st, "SELECT prezzo FROM incassi.fatture"));
            c.rollback();
        }
    }

    /** Anche «Sorgente»: chi lo salva ricrea il trigger, che altrimenti tornerebbe attivo. */
    @Test
    void ilSorgenteDiUnTriggerDisattivatoLoLasciaDisattivato() throws Exception {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            function(st);
            st.execute("""
                    CREATE TABLE incassi.fatture (prezzo int);
                    CREATE TRIGGER saldi BEFORE INSERT ON incassi.fatture FOR EACH ROW EXECUTE FUNCTION incassi.sconto();
                    ALTER TABLE incassi.fatture DISABLE TRIGGER saldi;
                    """);
            MetaNode saldi = new MetaNode(MetaKind.TRIGGER, "saldi", null, "incassi", null, null, "fatture", true);
            String source = PLUGIN.sourceOf(c, saldi);
            assertTrue(source.endsWith("\nALTER TABLE incassi.fatture DISABLE TRIGGER saldi;\n"), source);
            st.execute("DROP TRIGGER saldi ON incassi.fatture");
            st.execute(source);
            assertEquals(List.of("saldi D"), states(st, "fatture"));
            c.rollback();
        }
    }

    @Test
    void unaPartizioneConservaLoStatoDiversoDaQuelloDellaTabella() throws Exception {
        try (Connection c = connect(); Statement st = c.createStatement()) {
            function(st);
            st.execute("""
                    CREATE TABLE incassi.fatture (prezzo int) PARTITION BY RANGE (prezzo);
                    CREATE TABLE incassi.basse PARTITION OF incassi.fatture FOR VALUES FROM (0) TO (100);
                    CREATE TABLE incassi.alte PARTITION OF incassi.fatture FOR VALUES FROM (100) TO (1000);
                    CREATE TRIGGER saldi AFTER INSERT ON incassi.fatture FOR EACH ROW EXECUTE FUNCTION incassi.sconto();
                    ALTER TABLE incassi.basse DISABLE TRIGGER saldi;
                    """);
            assertFalse(PLUGIN.ddl(c, table("alte")).contains("TRIGGER"));
            List<String> before = states(st, "basse");
            String ddl = PLUGIN.ddl(c, table("basse"));
            st.execute("DROP TABLE incassi.basse");
            st.execute(ddl);
            assertEquals(before, states(st, "basse"), ddl);
            c.rollback();
        }
    }
}

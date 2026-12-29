package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.net.URI;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Il DDL dei tipi con una collazione, su un PostgreSQL vero. */
@org.junit.jupiter.api.Tag("servizio")
class PostgresTipiIntegrationTest {
    private static final String SCHEMA = "ordinamento_prova";

    /** Il DDL di ogni tipo dello schema. */
    private static Map<String, String> ddl(Connection c) throws SQLException {
        Map<String, String> out = new LinkedHashMap<>();
        for (String type : new String[] {"codice", "etichetta", "testo", "voce", "tratto", "tratto_semplice"}) {
            out.put(type, new PostgresPlugin().admin().ddl(c, new MetaNode(MetaKind.TYPE, type, null, SCHEMA, null,
                    null, "", false)).orElseThrow());
        }
        return out;
    }

    @Test
    void iTipiRicreatiHannoLaStessaCollazione() throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://" + u.getHost() + ":" + u.getPort()
                + u.getPath(), u.getUserInfo(), System.getenv("DEER_CLIENT_TEST_PG_PASSWORD"));
                Statement st = c.createStatement()) {
            // Tutto in una transazione annullata: nel database non resta niente.
            c.setAutoCommit(false);
            st.execute("CREATE SCHEMA " + SCHEMA + "; SET LOCAL search_path = " + SCHEMA + """
                    ;
                    CREATE COLLATION "Mia" (locale = 'C');
                    CREATE DOMAIN codice AS varchar(20) COLLATE "C" DEFAULT 'a' NOT NULL
                        CONSTRAINT pieno CHECK (VALUE <> '');
                    CREATE DOMAIN etichetta AS text COLLATE "Mia";
                    CREATE DOMAIN testo AS text;
                    CREATE TYPE voce AS (nome text COLLATE "C", nota text, quanti int);
                    CREATE TYPE tratto AS RANGE (SUBTYPE = text, COLLATION = "C");
                    CREATE TYPE tratto_semplice AS RANGE (SUBTYPE = int);
                    """);
            Map<String, String> before = ddl(c);
            assertEquals("CREATE DOMAIN \"" + SCHEMA + "\".\"testo\" AS text;\n", before.get("testo"));
            st.execute("DROP DOMAIN codice, etichetta, testo; DROP TYPE voce, tratto, tratto_semplice");
            for (String sql : before.values()) {
                st.execute(sql);
            }
            assertEquals(before, ddl(c));
            try (ResultSet rs = st.executeQuery("SELECT string_agg(typname || ' ' || typcollation::regcollation, "
                    + "', ' ORDER BY typname) FROM pg_type WHERE typtype = 'd' AND typnamespace = '" + SCHEMA
                    + "'::regnamespace")) {
                rs.next();
                assertEquals("codice \"C\", etichetta \"Mia\", testo \"default\"", rs.getString(1));
            }
            try (ResultSet rs = st.executeQuery("SELECT 'a'::codice < 'Z'::codice, (SELECT rngcollation::regcollation"
                    + "::text FROM pg_range WHERE rngtypid = 'tratto'::regtype), (SELECT attcollation::regcollation"
                    + "::text FROM pg_attribute WHERE attrelid = 'voce'::regclass AND attname = 'nome')")) {
                rs.next();
                assertEquals("f \"C\" \"C\"", rs.getString(1) + " " + rs.getString(2) + " " + rs.getString(3));
            }
            c.rollback();
        }
    }
}

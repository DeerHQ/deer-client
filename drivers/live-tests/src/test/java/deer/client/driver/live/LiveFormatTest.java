package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.FormatOptions;
import deer.client.sqltools.SqlFormatter;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * «Formatta» non cambia che cosa restituisce una query: ogni query si
 * esegue com'è scritta e formattata, e le righe devono essere le stesse.
 */
class LiveFormatTest {
    private static final List<String> SQLITE = List.of("SELECT 0x10, 1_000;", "SELECT hex(X'4142') AS codice;",
            "SELECT 0x10,1_000.5,.5,1.e1 -- fine\n,'a''b'||'\\'");
    private static final List<String> MYSQL = List.of("SELECT HEX(0x10),HEX(0b10),0x4142", "SELECT 'un\\'altra' AS v;",
            "SELECT 1 # nota\n, 2", "SELECT X'4142',b'01000001',N'x',_utf8mb4'y'", "SELECT 'uno'\n'due','\\\\'",
            "SELECT 1e1,5--3,@a:=1", "SELECT 2024_t.1a FROM (SELECT 7 AS 1a) 2024_t");
    private static final List<String> POSTGRESQL = List.of("SELECT E'A\\'B' AS v;", "SELECT B'101'::text AS v;",
            "SELECT X'ff'::text AS v;", "SELECT U&'A\\0062' AS v;", "SELECT '{\"k\":2}'::jsonb#>>'{k}' AS v;",
            "SELECT 'uno'\n'due',e'\\\\'", "SELECT ('{\"a\":{\"b\":1}}'::jsonb#-'{a,b}')::text",
            "SELECT 5#3,@ -5,2*-1,'a'||'\\'");
    /** Le basi diverse dalla 10 e il {@code _} tra le cifre: da PostgreSQL 16. */
    private static final List<String> POSTGRESQL_16 = List.of("SELECT 0x10,0b101,0o17,1_000");

    @Test
    void suSqliteFormattareNonCambiaIlRisultato(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = LiveEngine.sqlite(dir.resolve("formatta.db")).open()) {
            check(s, SqlFlavor.SQLITE, SQLITE);
        }
    }

    @Test
    @Tag(LiveEngine.TAG)
    void sulMotoreFormattareNonCambiaIlRisultato() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            switch (engine.id()) {
                case "mysql", "mariadb" -> {
                    check(s, SqlFlavor.MYSQL, MYSQL);
                    commentedWhere(s);
                }
                case "clickhouse" -> assertEquals(List.of(List.of("1")),
                        texts(s, "# don't run twice\nSELECT 1 #! it's a note"));
                case "postgresql" -> {
                    check(s, SqlFlavor.POSTGRESQL, POSTGRESQL);
                    Object version = LiveEngine.rows(s, "SELECT current_setting('server_version_num')::int").getFirst()
                            .getFirst();
                    if (((Number) version).intValue() >= 160000) {
                        check(s, SqlFlavor.POSTGRESQL, POSTGRESQL_16);
                    }
                }
                default -> { }
            }
        }
    }

    /** Il WHERE è in un commento: MySQL cancellerebbe tutto, quindi prima si chiede. */
    private static void commentedWhere(DatabaseSession s) {
        s.execute("CREATE TEMPORARY TABLE commentato (id INT)", ExecutionOptions.DEFAULT.confirm()).join();
        s.execute("INSERT INTO commentato VALUES (1), (2)", ExecutionOptions.DEFAULT.confirm()).join();
        ExecutionException refused = assertThrows(ExecutionException.class,
                () -> s.execute("DELETE FROM commentato # WHERE id = 1", ExecutionOptions.DEFAULT).get());
        assertInstanceOf(ConfirmationRequiredException.class, refused.getCause());
        assertEquals(List.of(List.of("2")), texts(s, "SELECT COUNT(*) FROM commentato"));
    }

    private static void check(DatabaseSession s, SqlFlavor flavor, List<String> queries) {
        SqlFormatter formatter = new SqlFormatter(FormatOptions.DEFAULT);
        for (String sql : queries) {
            String formatted = formatter.format(sql, flavor);
            assertNotEquals(sql, formatted);
            assertEquals(texts(s, sql), texts(s, formatted), formatted);
        }
    }

    private static List<List<String>> texts(DatabaseSession s, String sql) {
        return LiveEngine.rows(s, sql).stream().map(r -> r.stream()
                .map(v -> v instanceof byte[] b ? Arrays.toString(b) : String.valueOf(v)).toList()).toList();
    }
}

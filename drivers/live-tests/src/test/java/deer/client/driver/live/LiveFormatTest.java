package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CodeFormatter;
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
                case "oracle" -> compiledBlocks(s);
                default -> { }
            }
        }
    }

    /** Procedure e funzioni formattate si compilano ancora: lo dice lo stato degli oggetti. */
    private static void compiledBlocks(DatabaseSession s) {
        ExecutionOptions yes = ExecutionOptions.DEFAULT.confirm();
        CodeFormatter formatter = new CodeFormatter(new FormatOptions(2, FormatOptions.Case.UPPER,
                FormatOptions.Case.KEEP, 60, false, true, true, false, false, true, true));
        List<String> sources = List.of(
                "create or replace procedure deer_fmt_p(a in number,b out varchar2) is v number:=0; long_name number:=1;"
                        + " begin for i in 1..10 loop v:=v+i; end loop; if v>0 then b:='si'; elsif v<-1 then b:=null;"
                        + " else b:=case when a is null then 'x' else 'y' end; end if; exception when others then"
                        + " raise; end deer_fmt_p;",
                "create or replace function deer_fmt_f(a number) return number is v number; cursor c is select 1 x"
                        + " from dual; begin <<fuori>> for r in c loop v:=r.x; end loop fuori; select count(*) into v"
                        + " from dual where 1=a; case v when 1 then null; else v:=-1; end case; return v; end;");
        try {
            for (String sql : sources) {
                CodeFormatter.Result r = formatter.format(sql, SqlFlavor.ORACLE);
                assertEquals(List.of(), r.problems(), sql);
                assertNotEquals(sql, r.text());
                s.execute(r.text(), yes).join();
            }
            assertEquals(List.of(List.of("VALID"), List.of("VALID")), texts(s,
                    "SELECT status FROM user_objects WHERE object_name IN ('DEER_FMT_P', 'DEER_FMT_F')"));
        } finally {
            for (String drop : List.of("DROP PROCEDURE deer_fmt_p", "DROP FUNCTION deer_fmt_f")) {
                s.execute(drop, yes).exceptionally(e -> null).join();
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

package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sqltools.builder.CatalogNames;
import deer.client.sqltools.builder.QueryDialect;
import deer.client.sqltools.builder.QueryModel;
import deer.client.sqltools.builder.QueryParser;
import deer.client.sqltools.builder.QuerySql;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Una query riaperta con «Da SQL…» e riscritta dal costruttore restituisce le
 * stesse righe di prima.
 */
class LiveQueryBuilderTest {
    private static final List<String> SAME = List.of("ORDER BY id LIMIT 1", "WHERE nome IN ('001','1') ORDER BY id",
            "WHERE nome IN ('',' a ') ORDER BY id", "WHERE nome = '' ORDER BY id", "WHERE nome=' a ' ORDER BY id",
            "WHERE nome <> '001' ORDER BY id", "WHERE id IN (1,3) ORDER BY id DESC", "WHERE nome LIKE '%a%' ORDER BY id");

    @Test
    void suSqliteLaQueryRiapertaDaLeStesseRighe(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = LiveEngine.sqlite(dir.resolve("costruttore.db")).open()) {
            table(s, "lista");
            for (String suffix : SAME) {
                same(s, "SELECT id FROM lista " + suffix, List.of("id", "nome"));
            }
            same(s, "SELECT NOME FROM Lista WHERE ID = 2", List.of("id", "nome"));
            refused(s, "SELECT id FROM lista ORDER BY id LIMIT 0");
        }
    }

    @Test
    @Tag(LiveEngine.TAG)
    void suPostgresLaQueryRiapertaDaLeStesseRighe() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "prova di PostgreSQL");
        List<String> columns = List.of("id", "nome", "Nome");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE public.dc_lista_query");
            LiveEngine.attempt(s, "DROP TABLE public.\"dc_Lista_query\"");
            table(s, "public.dc_lista_query");
            exec(s, "ALTER TABLE public.dc_lista_query ADD COLUMN \"Nome\" text DEFAULT 'alternativo'");
            table(s, "public.\"dc_Lista_query\"");
            List<String> suffixes = new ArrayList<>(SAME);
            suffixes.addAll(List.of("WHERE nome=E'a' ORDER BY id", "WHERE nome IN (E'a', '1') ORDER BY id"));
            for (String suffix : suffixes) {
                same(s, "SELECT id FROM public.dc_lista_query " + suffix, columns);
            }
            same(s, "SELECT Nome FROM public.dc_lista_query WHERE id=1", columns);
            same(s, "SELECT \"Nome\", Nome FROM DC_LISTA_QUERY WHERE id=1", columns);
            same(s, "SELECT id FROM \"dc_Lista_query\" WHERE nome = 'a'", List.of("id", "nome"));
            refused(s, "SELECT id FROM public.dc_lista_query ORDER BY id LIMIT 0");
            refused(s, "SELECT id FROM public.dc_lista_query ORDER BY id FETCH FIRST 0 ROWS ONLY");
            exec(s, "DROP TABLE public.dc_lista_query");
            exec(s, "DROP TABLE public.\"dc_Lista_query\"");
        }
    }

    private static void table(DatabaseSession s, String name) {
        exec(s, "CREATE TABLE " + name + " (id int PRIMARY KEY, nome text)");
        exec(s, "INSERT INTO " + name + " (id,nome) VALUES (1,'a'),(2,' a '),(3,'001'),(4,'1'),(5,'')");
    }

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static void refused(DatabaseSession s, String sql) {
        assertTrue(LiveEngine.rows(s, sql).isEmpty(), sql);
        assertEquals(QueryParser.Problem.LIMIT, QueryParser.parse(sql, s.plugin().flavor()).problem(), sql);
    }

    private static void same(DatabaseSession s, String sql, List<String> columns) {
        DatabasePlugin plugin = s.plugin();
        QueryModel m = QueryParser.parse(sql, plugin.flavor()).model().orElseThrow();
        QueryModel known = m.replaceTable(m.tables().getFirst().withColumns(columns));
        String again = QuerySql.generate(CatalogNames.resolve(known, plugin.flavor()).orElseThrow(),
                QueryDialect.of(plugin::quoteIdentifier, plugin::stringLiteral, plugin::limitRows));
        assertEquals(LiveEngine.rows(s, sql), LiveEngine.rows(s, again), sql + "\n→\n" + again);
    }
}

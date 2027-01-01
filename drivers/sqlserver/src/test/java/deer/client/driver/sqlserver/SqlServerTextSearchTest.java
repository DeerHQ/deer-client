package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.search.TextSearch;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Le istruzioni della ricerca nel testo, senza server. */
class SqlServerTextSearchTest {
    private final SqlServerTextSearch search = new SqlServerTextSearch(new SqlServerPlugin());
    private final MetaNode table = new MetaNode(MetaKind.TABLE, "t", "altro", "dbo", null, null, "", false);

    private TextSearch.Index index(TextSearch.Tracking tracking, TextSearch.Column... columns) {
        return new TextSearch.Index(table, "c", "pk", tracking, "SYSTEM", List.of(columns));
    }

    @Test
    void siModificaSulPostoSoloCioCheSiPuo() {
        TextSearch.Column a = new TextSearch.Column("a", 1040, "");
        TextSearch.Column b = new TextSearch.Column("b", 0, "");
        assertEquals("ALTER FULLTEXT INDEX ON [dbo].[t] ADD ([b] LANGUAGE 0);\n"
                + "ALTER FULLTEXT INDEX ON [dbo].[t] SET CHANGE_TRACKING = MANUAL;",
                search.alterSql(index(TextSearch.Tracking.AUTO, a), index(TextSearch.Tracking.MANUAL, a, b)));
        assertEquals(0, search.alterSql(index(TextSearch.Tracking.AUTO, a),
                index(TextSearch.Tracking.AUTO, new TextSearch.Column("a", 1033, ""))).indexOf("DROP FULLTEXT"));
    }

    @Test
    void leParoleRestanoTestoEInUnAltroDatabaseSiPassaDaSpExecutesql() {
        assertEquals("\"o'neil\" AND \"x\"",
                SqlServerTextSearch.condition(SqlServerTextSearch.words("o'neil \"x\""), false, false));
        assertEquals("EXEC [altro].sys.sp_executesql N'DROP FULLTEXT INDEX ON [dbo].[t];';",
                search.inDatabase("master", "altro", search.dropSql(table)));
    }
}

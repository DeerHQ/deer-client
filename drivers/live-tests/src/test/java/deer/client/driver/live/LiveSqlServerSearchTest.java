package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.engine.ExecutionOptions;
import deer.client.db.MetaKind;
import deer.client.db.search.TextSearch;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ScriptRunner;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Raccolte di schemi e indici XML nel DDL; la ricerca nel testo, dove il componente c'è. */
@Tag(LiveEngine.TAG)
class LiveSqlServerSearchTest {
    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    @Test
    void ilDdlRicreaRaccoltaEIndiceXml() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "XML di SQL Server");
        try (DatabaseSession s = engine.open()) {
            List<String> clean = List.of("DROP TABLE IF EXISTS dbo.dc_xml", "DROP TABLE IF EXISTS dbo.dc_xml_copia",
                    "IF EXISTS (SELECT 1 FROM sys.xml_schema_collections WHERE name = 'dc_raccolta') "
                            + "DROP XML SCHEMA COLLECTION dbo.dc_raccolta");
            clean.forEach(sql -> exec(s, sql));
            try {
                exec(s, "CREATE XML SCHEMA COLLECTION dbo.dc_raccolta AS "
                        + "N'<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">"
                        + "<xs:element name=\"a\" type=\"xs:string\"/></xs:schema>'");
                exec(s, "CREATE TABLE dbo.dc_xml (id int NOT NULL PRIMARY KEY, x xml(CONTENT dbo.dc_raccolta))");
                exec(s, "CREATE PRIMARY XML INDEX dc_xml_p ON dbo.dc_xml (x)");
                exec(s, "CREATE XML INDEX dc_xml_s ON dbo.dc_xml (x) USING XML INDEX dc_xml_p FOR PATH");
                String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, "dc_xml")).join();
                for (String sql : ScriptRunner.statements(ddl.replace("[dc_xml]", "[dc_xml_copia]"),
                        s.plugin().flavor())) {
                    exec(s, sql);
                }
                assertEquals("[[2]]", LiveEngine.rows(s, "SELECT COUNT(*) FROM sys.xml_indexes "
                        + "WHERE object_id = OBJECT_ID('dbo.dc_xml_copia')").toString(), ddl);
            } finally {
                clean.forEach(sql -> exec(s, sql));
            }
        }
    }

    @Test
    void unIndiceDiTestoSiCreaESegnaLeRigheInAttesaOSpiegaPercheManca() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Ricerca nel testo di SQL Server");
        try (DatabaseSession s = engine.open()) {
            TextSearch search = s.plugin().textSearch().orElseThrow();
            var missing = s.metadata().read(search::unavailable).join();
            if (missing.isPresent()) {
                // Senza componente: l'elenco si legge comunque, senza errori SQL.
                assertTrue(s.metadata().read(c -> search.indexes(c, null)).join().isEmpty());
                return;
            }
            List<String> clean = List.of("DROP TABLE IF EXISTS dbo.dc_testo",
                    "IF EXISTS (SELECT 1 FROM sys.fulltext_catalogs WHERE name = 'dc_catalogo') "
                            + "DROP FULLTEXT CATALOG dc_catalogo");
            clean.forEach(sql -> exec(s, sql));
            try {
                exec(s, "CREATE TABLE dbo.dc_testo (id int NOT NULL CONSTRAINT dc_testo_pk PRIMARY KEY, "
                        + "t nvarchar(200))");
                exec(s, search.createCatalogSql("dc_catalogo"));
                var node = engine.node(MetaKind.TABLE, "dc_testo");
                var choices = s.metadata().read(c -> search.choices(c, node)).join();
                assertEquals(List.of("dc_testo_pk"), choices.keys());
                exec(s, search.createSql(new TextSearch.Index(node, "dc_catalogo", "dc_testo_pk",
                        TextSearch.Tracking.MANUAL, "SYSTEM", List.of(new TextSearch.Column("t", 1040, "")))));
                exec(s, "INSERT INTO dbo.dc_testo VALUES (1, N'il cervo corre')");
                var entry = s.metadata().read(c -> search.indexes(c, null)).join().stream()
                        .filter(e -> e.index().table().name().equals("dc_testo")).findFirst().orElseThrow();
                var result = s.metadata().read(c -> search.search(c, entry.index(), "il cervo", false, false)).join();
                assertTrue(result.words().getFirst().ignored(), result.toString());
            } finally {
                clean.forEach(sql -> exec(s, sql));
            }
        }
    }
}

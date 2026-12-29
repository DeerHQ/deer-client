package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Struttura, DDL, piano di esecuzione e editor dati su un PostgreSQL vero,
 * con le tabelle di {@code docs/negozio.sql}. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}, come {@link PostgresIntegrationTest}; non
 * lascia modifiche nel database.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresStrutturaIntegrationTest {

    /** Il profilo del server di prova; la password resta aperta quanto la sessione, che la usa per i metadati. */
    private static ConnectionProfile profile(boolean autoCommit) {
        URI u = PostgresIntegrationTest.server();
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                autoCommit);
    }

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, null, "public", null, null, "", false);
    }

    private static long count(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) rows.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void ilDdlDiTabelleVisteEIndiciVieneDalCatalogo(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            var md = s.metadata();
            String ordini = md.ddl(node(MetaKind.TABLE, "ordini")).join();
            assertTrue(ordini.startsWith("CREATE TABLE \"public\".\"ordini\" (\n"), ordini);
            assertTrue(ordini.contains("\"id\" serial NOT NULL,"), ordini);
            assertTrue(ordini.contains("PRIMARY KEY (id)"), ordini);
            assertTrue(ordini.contains("FOREIGN KEY (cliente_id) REFERENCES clienti(id)"), ordini);
            assertTrue(ordini.contains("CREATE INDEX ordini_cliente ON public.ordini"), ordini);

            String totali = md.ddl(node(MetaKind.VIEW, "totali")).join();
            assertTrue(totali.startsWith("CREATE OR REPLACE VIEW \"public\".\"totali\" AS\n"), totali);

            String indice = md.ddl(node(MetaKind.INDEX, "ordini_cliente")).join();
            assertTrue(indice.startsWith("CREATE INDEX ordini_cliente"), indice);

            String sequenza = md.ddl(node(MetaKind.SEQUENCE, "clienti_id_seq")).join();
            assertTrue(sequenza.startsWith("CREATE SEQUENCE \"public\".\"clienti_id_seq\""), sequenza);

            assertTrue(md.ddl(node(MetaKind.TABLE, "non_esiste")).join().startsWith("-- "));
        }
    }

    @Test
    void ridurreVarcharConservaAncheGliSpaziFinali(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            var commands = ExecutionOptions.DEFAULT.confirm();
            s.execute("CREATE TEMP TABLE dc_codici (id int PRIMARY KEY, codice varchar(12))", commands).join();
            s.execute("INSERT INTO dc_codici VALUES (1, NULL)", commands).join();
            var table = new MetaNode(MetaKind.TABLE, "dc_codici", null, null, null, null, "", false);
            var target = new ColumnDef("codice", "varchar", Types.VARCHAR, 3, 0, true, null, false, "", 2);
            String change = s.plugin().alterColumnTypeSql(table, target);
            for (String value : List.of("ROMA-123", "AB  ")) {
                s.execute("UPDATE dc_codici SET codice = " + s.plugin().stringLiteral(value) + " WHERE id = 1",
                        commands).join();
                var failure = assertThrows(CompletionException.class, () -> s.execute(change, commands).join());
                assertEquals("22001", ((DatabaseException) failure.getCause()).sqlState());
                var rows = (ExecutionResult.Rows) s.execute("SELECT codice FROM dc_codici WHERE id = 1", commands).join();
                assertEquals(value, rows.rows().getFirst().getFirst());
            }
            s.execute("UPDATE dc_codici SET codice = 'AB ' WHERE id = 1", commands).join();
            s.execute(change, commands).join();
            var rows = (ExecutionResult.Rows) s.execute("SELECT codice FROM dc_codici WHERE id = 1", commands).join();
            assertEquals("AB ", rows.rows().getFirst().getFirst());
        }
    }

    @Test
    void ilModelloDelloSchemaLegaOrdiniEClienti(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            List<TableInfo> model = s.metadata().schemaModel(null, "public").join();
            TableInfo ordini = model.stream().filter(t -> t.table().name().equals("ordini")).findFirst()
                    .orElseThrow();
            assertEquals(List.of("id"), ordini.primaryKey());
            assertTrue(ordini.foreignKeys().stream().anyMatch(f -> f.refTable().equals("clienti")
                    && f.columns().equals(List.of("cliente_id"))));
            assertTrue(model.stream().allMatch(t -> t.indexes().isEmpty()));

            TableInfo clienti = s.metadata().tableInfo(node(MetaKind.TABLE, "clienti")).join();
            assertEquals(List.of("id"), clienti.primaryKey());
            assertTrue(clienti.column("credito").orElseThrow().defaultValue().startsWith("0"));
            assertTrue(s.metadata().rowCount(node(MetaKind.TABLE, "clienti")).join() >= 3);
        }
    }

    /** Il completamento e il controllo dell'SQL vedono anche le viste materializzate. */
    @Test
    void ilModelloConLeVisteHaAncheQuelleMaterializzate(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            s.execute("CREATE SCHEMA viste520", ExecutionOptions.DEFAULT).join();
            try {
                s.execute("CREATE TABLE viste520.righe (id serial PRIMARY KEY, importo numeric(12,2))",
                        ExecutionOptions.DEFAULT).join();
                s.execute("CREATE VIEW viste520.fatturato AS SELECT sum(importo) AS totale FROM viste520.righe",
                        ExecutionOptions.DEFAULT).join();
                s.execute("CREATE MATERIALIZED VIEW viste520.riassunto AS SELECT count(*) AS quante"
                        + " FROM viste520.righe", ExecutionOptions.DEFAULT).join();
                List<TableInfo> all = s.metadata().schemaModelWithViews(null, "viste520", names -> { }).join();
                assertEquals(List.of("TABLE righe [id, importo]", "MATERIALIZED_VIEW riassunto [quante]",
                        "VIEW fatturato [totale]"), all.stream().map(t -> t.table().kind() + " " + t.table().name()
                                + " " + t.columns().stream().map(c -> c.name()).toList()).toList());
                assertEquals(all.subList(0, 1), s.metadata().schemaModel(null, "viste520").join());
            } finally {
                s.execute("DROP SCHEMA viste520 CASCADE", ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }

    /** Predefinito e NOT NULL cambiati su una colonna ereditata non la rendono della tabella. */
    @Test
    void leColonneEreditateEModificateRestanoEreditate(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            s.execute("CREATE SCHEMA eredita1024", ExecutionOptions.DEFAULT).join();
            try {
                for (String sql : List.of(
                        "CREATE TABLE eredita1024.padre (id int, nota text DEFAULT 'a', area text, stato text)",
                        "CREATE TABLE eredita1024.figlia (extra int) INHERITS (eredita1024.padre)",
                        "ALTER TABLE eredita1024.figlia ALTER COLUMN nota DROP DEFAULT",
                        "ALTER TABLE eredita1024.figlia ALTER COLUMN area SET NOT NULL",
                        "ALTER TABLE eredita1024.figlia ALTER COLUMN stato SET DEFAULT 'si'")) {
                    s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
                }
                MetaNode figlia = new MetaNode(MetaKind.TABLE, "figlia", null, "eredita1024", null, null, "", false);
                String ddl = s.metadata().ddl(figlia).join();
                assertTrue(ddl.startsWith("CREATE TABLE \"eredita1024\".\"figlia\" (\n    \"extra\" integer\n)"),
                        ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"nota\" DROP DEFAULT;"), ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"area\" SET NOT NULL;"), ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"stato\" SET DEFAULT 'si'::text;"), ddl);
                assertEquals("INHERITS (padre)",
                        s.metadata().unmigratedTraits(null, "eredita1024").join().get("figlia"));
            } finally {
                s.execute("DROP SCHEMA eredita1024 CASCADE", ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }

    /** Una sequenza propria o un'identity aggiunte a una colonna ereditata si riscrivono senza ridefinirla. */
    @Test
    void sequenzaEIdentityDiUnaColonnaEreditataRestanoNelDdl(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            s.execute("CREATE SCHEMA eredita1024b", ExecutionOptions.DEFAULT).join();
            try {
                for (String sql : List.of(
                        "CREATE TABLE eredita1024b.padre (id int, num int)",
                        "CREATE TABLE eredita1024b.figlia (extra int) INHERITS (eredita1024b.padre)",
                        "CREATE SEQUENCE eredita1024b.figlia_id_seq AS integer OWNED BY eredita1024b.figlia.id",
                        "ALTER TABLE eredita1024b.figlia ALTER COLUMN id "
                                + "SET DEFAULT nextval('eredita1024b.figlia_id_seq')",
                        "ALTER TABLE eredita1024b.figlia ALTER COLUMN id SET NOT NULL",
                        "ALTER TABLE eredita1024b.figlia ALTER COLUMN num SET NOT NULL",
                        "ALTER TABLE eredita1024b.figlia ALTER COLUMN num ADD GENERATED BY DEFAULT AS IDENTITY")) {
                    s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
                }
                MetaNode figlia = new MetaNode(MetaKind.TABLE, "figlia", null, "eredita1024b", null, null, "",
                        false);
                String ddl = s.metadata().ddl(figlia).join();
                int sequence = ddl.indexOf("CREATE SEQUENCE \"eredita1024b\".\"figlia_id_seq\"");
                int create = ddl.indexOf("CREATE TABLE \"eredita1024b\".\"figlia\" (\n    \"extra\" integer\n)");
                assertTrue(sequence >= 0 && create > sequence, ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"id\" SET DEFAULT nextval("), ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"num\" SET NOT NULL;"), ddl);
                assertTrue(ddl.contains("ALTER COLUMN \"num\" ADD GENERATED BY DEFAULT AS IDENTITY;"), ddl);
            } finally {
                s.execute("DROP SCHEMA eredita1024b CASCADE", ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }

    @Test
    void explainAnalyzeDiUnaModificaVieneAnnullato(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(true), pw, dir)) {
            var plan = s.explain("SELECT * FROM ordini WHERE cliente_id = 1", false, ExecutionOptions.DEFAULT)
                    .join();
            assertEquals("QUERY PLAN", plan.columns().getFirst().label());
            long before = count(s, "SELECT count(*) FROM clienti");
            var analyzed = s.explain("INSERT INTO clienti (nome) VALUES ('piano')", true, ExecutionOptions.DEFAULT)
                    .join();
            assertTrue(analyzed.rows().stream().anyMatch(r -> String.valueOf(r.getFirst()).contains("actual")));
            assertEquals(before, count(s, "SELECT count(*) FROM clienti"));
            assertTrue(s.isAutoCommit());
        }
    }

    @Test
    void leModificheDellEditorDatiRestanoInTransazioneManuale(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(false), pw, dir)) {
            TableInfo clienti = s.metadata().tableInfo(node(MetaKind.TABLE, "clienti")).join();
            DataEditor editor = new DataEditor(s.plugin(), clienti);
            var statements = editor.statements(List.of(
                    new RowChange.Insert(Map.of("nome", "temporaneo", "credito", "1.25")),
                    new RowChange.Update(Map.of("id", 1), Map.of("citta", "Parigi"))));
            assertEquals(2, s.apply(statements, ExecutionOptions.DEFAULT).join());
            assertTrue(s.transactionPending());
            assertEquals(1, count(s, "SELECT count(*) FROM clienti WHERE nome = 'temporaneo'"));
            s.rollback().join();
            assertFalse(s.transactionPending());
            assertEquals(0, count(s, "SELECT count(*) FROM clienti WHERE nome = 'temporaneo'"));
        }
    }
}

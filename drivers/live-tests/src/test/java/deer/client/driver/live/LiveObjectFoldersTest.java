package deer.client.driver.live;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le cartelle di oggetti del navigator e il riallineamento di una sequenza, sul motore vero. */
@Tag(LiveEngine.TAG)
class LiveObjectFoldersTest {
    @Test
    void leQueryDelleCartelleSiEseguono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle") || engine.id().equals("sqlserver"), "Oracle e SQL Server");
        try (DatabaseSession s = engine.open()) {
            List<ObjectFolder> folders = new ArrayList<>(s.plugin().extraFolders());
            folders.addAll(s.plugin().admin().serverFolders());
            String schema = engine.id().equals("oracle") ? "SYSTEM" : "dbo";
            for (ObjectFolder folder : folders) {
                // Una query sbagliata fa fallire la lettura; ciò che contiene dipende dal server.
                s.metadata().children(new MetaNode(MetaKind.FOLDER, folder.label().message(), null, schema, null,
                        folder.kind(), folder.sql(), false)).join();
            }
        }
    }

    @Test
    void laSequenzaRiallineataRipartePiuInAlto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP SEQUENCE dc_seq_riallinea");
            run(s, "CREATE SEQUENCE dc_seq_riallinea");
            try {
                MetaNode sequence = new MetaNode(MetaKind.SEQUENCE, "dc_seq_riallinea", null, "public", null, null,
                        "", true);
                run(s, s.plugin().restartSequenceSql(sequence, BigInteger.valueOf(500)));
                run(s, "SELECT nextval('public.dc_seq_riallinea')");
                run(s, "SELECT 1 / CASE WHEN currval('public.dc_seq_riallinea') = 500 THEN 1 ELSE 0 END");
            } finally {
                LiveEngine.attempt(s, "DROP SEQUENCE dc_seq_riallinea");
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}

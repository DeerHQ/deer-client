package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.SyntaxProblem;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.SyntaxCheck;
import deer.client.sql.TsqlChecker;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** La sintassi controllata da SQL Server senza eseguire, e le righe a confronto con quelle dell'editor. */
@Tag(LiveEngine.TAG)
class LiveSqlServerSyntaxCheckTest {
    @Test
    void controllareNonCambiaIlDatabaseELeRigheTornano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "solo SQL Server ha PARSEONLY");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            run(s, "DROP TABLE IF EXISTS dbo.dcs_resta, dbo.dcs_nuova");
            try {
                run(s, "CREATE TABLE dbo.dcs_resta (id int)");
                assertEquals(List.of(), SyntaxCheck.run(s, "INSERT INTO dbo.dcs_resta VALUES (1)\nGO\n"
                        + "DROP TABLE dbo.dcs_resta\nGO\nCREATE TABLE dbo.dcs_nuova (id int)").join());
                String state = s.metadata().read(c -> {
                    try (var st = c.createStatement();
                            var rs = st.executeQuery("SELECT CONCAT((SELECT COUNT(*) FROM dbo.dcs_resta), '/',"
                                    + " COALESCE(OBJECT_ID('dbo.dcs_nuova'), 0))")) {
                        rs.next();
                        return rs.getString(1);
                    }
                }).join();
                assertEquals("0/0", state);
                for (String wrong : List.of("SELECT a,\n b,\nFROM dbo.dcs_resta",
                        "SELECT 1\nGO\nSELECT *\nFROM dbo.dcs_resta\nWHERE\nORDER BY id",
                        "SELECT FROM dbo.dcs_resta\nGO\nSELECT 1\nGO\nSELECT 1)")) {
                    List<Integer> server = SyntaxCheck.run(s, wrong).join().stream().map(SyntaxProblem::line)
                            .toList();
                    for (var local : TsqlChecker.check(wrong)) {
                        int line = wrong.substring(0, local.start()).split("\n", -1).length;
                        assertTrue(server.contains(line), wrong + ": riga " + line + ", il server " + server);
                    }
                }
            } finally {
                run(s, "DROP TABLE IF EXISTS dbo.dcs_resta, dbo.dcs_nuova");
            }
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}

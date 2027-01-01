package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.restore.BackupFileInfo;
import deer.client.db.restore.BackupSet;
import deer.client.db.restore.LogMark;
import deer.client.db.restore.RestoreDialect;
import deer.client.db.restore.RestorePlan;
import deer.client.db.restore.RestorePlanner;
import deer.client.db.restore.RestoreServer;
import deer.client.db.restore.RestoreTarget;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Backup veri, piano, ripristino con nome nuovo, gruppo di file e fotografia su SQL Server. */
@Tag(LiveEngine.TAG)
class LiveSqlServerRestoreTest {
    private static final String DB = "dc_ripristino";
    private static final String COPY = "dc_ripristino_copia";
    private static final String PHOTO = "dc_ripristino_foto";

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private interface Read<T> {
        T on(Connection c) throws SQLException;
    }

    private static <T> T read(DatabaseSession s, Read<T> work) throws Exception {
        return s.metadata().read((Connection c) -> work.on(c)).join();
    }

    private static List<List<Object>> values(DatabaseSession s, String database) throws Exception {
        return LiveEngine.rows(s, "SELECT v FROM " + database + ".dbo.t ORDER BY v");
    }

    @Test
    void siTornaAlPuntoScelto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "RESTORE in T-SQL");
        List<String> files = new ArrayList<>();
        try (DatabaseSession s = engine.open()) {
            RestoreDialect dialect = s.plugin().restore().orElseThrow();
            RestoreServer before = read(s, dialect::server);
            String folder = before.backupDirectory() + (before.backupDirectory().contains("\\") ? "\\" : "/")
                    + "dc_ripristino_";
            try {
                exec(s, "CREATE DATABASE " + DB);
                exec(s, "ALTER DATABASE " + DB + " SET RECOVERY FULL");
                exec(s, "ALTER DATABASE " + DB + " ADD FILEGROUP parte");
                exec(s, "ALTER DATABASE " + DB + " ADD FILE (NAME = dc_parte, FILENAME = N'"
                        + before.dataDirectory() + "dc_ripristino_parte.ndf') TO FILEGROUP parte");
                exec(s, "CREATE TABLE " + DB + ".dbo.t (v int)");
                exec(s, "CREATE TABLE " + DB + ".dbo.p (v int) ON parte");
                exec(s, "INSERT INTO " + DB + ".dbo.p VALUES (7)");
                backup(s, "DATABASE", folder + "full.bak", "", files);
                exec(s, "INSERT INTO " + DB + ".dbo.t VALUES (1)");
                backup(s, "DATABASE", folder + "diff.bak", ", DIFFERENTIAL", files);
                backup(s, "LOG", folder + "log1.trn", "", files);
                exec(s, "WAITFOR DELAY '00:00:02'");
                LocalDateTime between = read(s, dialect::server).now();
                exec(s, "WAITFOR DELAY '00:00:02'");
                exec(s, "INSERT INTO " + DB + ".dbo.t VALUES (2)");
                backup(s, "LOG", folder + "log2.trn", "", files);
                exec(s, "BEGIN TRANSACTION dc_segno WITH MARK 'prova'; INSERT INTO " + DB
                        + ".dbo.t VALUES (3); COMMIT TRANSACTION dc_segno");
                exec(s, "INSERT INTO " + DB + ".dbo.t VALUES (4)");
                backup(s, "LOG", folder + "log3.trn", "", files);

                List<BackupSet> history = read(s, c -> dialect.history(c, DB));
                // La storia può contenere corse precedenti: contano solo i file di questa.
                List<BackupSet> sets = history.subList(history.size() - 5, history.size());
                assertEquals(BackupSet.Type.FULL, read(s, c -> dialect.read(c, folder + "full.bak", ""))
                        .getFirst().type());

                restore(s, dialect, RestorePlanner.plan(sets, RestoreTarget.at(between)));
                assertEquals(List.of(List.<Object>of(1)), values(s, COPY));
                exec(s, "DROP DATABASE " + COPY);

                LogMark mark = read(s, c -> dialect.marks(c, DB)).getFirst();
                restore(s, dialect, RestorePlanner.plan(sets, RestoreTarget.at(mark)));
                assertEquals(List.of(List.<Object>of(1), List.<Object>of(2), List.<Object>of(3)), values(s, COPY));

                RestoreServer server = read(s, dialect::server);
                List<BackupFileInfo> data = read(s, c -> dialect.databaseFiles(c, DB));
                exec(s, dialect.createSnapshot(DB, PHOTO, data, server));
                exec(s, "DELETE FROM " + DB + ".dbo.t");
                dialect.revertSnapshot(DB, PHOTO).forEach(sql -> exec(s, sql));
                assertEquals(4, values(s, DB).size());
                exec(s, dialect.dropSnapshot(PHOTO));

                // Il ritorno alla fotografia interrompe la catena dei log: la coda si può salvare solo
                // dopo un nuovo backup completo, e il ripristino parte da quello.
                assertFalse(read(s, dialect::server).database(DB).tailPossible());
                backup(s, "DATABASE", folder + "full2.bak", "", files);
                assertTrue(read(s, dialect::server).database(DB).tailPossible());
                List<BackupSet> after = read(s, c -> dialect.history(c, DB));

                String tail = folder + "coda.trn";
                files.add(tail);
                RestorePlan latest = RestorePlanner.plan(after.subList(after.size() - 1, after.size()),
                        RestoreTarget.LATEST);
                dialect.restorePart(latest, DB, List.of("parte"), List.of(), tail, "").forEach(sql -> exec(s, sql));
                assertEquals(List.of(List.<Object>of(7)), LiveEngine.rows(s, "SELECT v FROM " + DB + ".dbo.p"));
            } finally {
                for (String name : List.of(PHOTO, COPY, DB)) {
                    try {
                        exec(s, "DROP DATABASE IF EXISTS " + name);
                    } catch (RuntimeException e) {
                        // La pulizia non deve coprire l'errore della prova.
                    }
                }
                for (String file : files) {
                    LiveEngine.attempt(s, "EXEC master.dbo.xp_delete_file 0, N'" + file + "'");
                }
            }
        }
    }

    private static void backup(DatabaseSession s, String what, String file, String extra, List<String> files) {
        files.add(file);
        exec(s, "BACKUP " + what + " " + DB + " TO DISK = N'" + file + "' WITH INIT, FORMAT" + extra);
    }

    private static void restore(DatabaseSession s, RestoreDialect dialect, RestorePlan plan) throws Exception {
        assertEquals(RestorePlan.Problem.NONE, plan.problem());
        RestoreServer server = read(s, dialect::server);
        List<BackupFileInfo> moves = dialect.relocate(
                read(s, c -> dialect.files(c, plan.steps().getFirst(), "")), COPY, server);
        dialect.restore(plan, new RestoreDialect.Options(COPY, moves, RestoreDialect.Finish.RECOVERY, false, null),
                server, "").forEach(sql -> exec(s, sql));
    }
}

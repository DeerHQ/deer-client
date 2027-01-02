package deer.client.engine.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProgettoDatabaseTest {
    @TempDir
    Path dir;

    private SqlProject progetto() throws IOException {
        Files.writeString(dir.resolve("p.sqlproj"), "<Project />");
        for (int i = 0; i < 49; i++) {
            Files.writeString(dir.resolve("t" + i + ".sql"), "CREATE TABLE dbo.t" + i + " (id int);\n");
        }
        Files.writeString(dir.resolve("v.sql"), "CREATE VIEW dbo.v AS\nSELECT id\nFROM dbo.nonEsiste;\n");
        return SqlProject.open(dir.resolve("p.sqlproj"));
    }

    @Test
    void unRiferimentoInesistenteHaLaSuaRiga() throws IOException {
        var problemi = ProjectCheck.check(progetto(), SqlFlavor.SQLSERVER);
        assertEquals(1, problemi.size());
        assertEquals(3, problemi.getFirst().line());
        assertEquals("dbo.nonEsiste", problemi.getFirst().subject());
    }

    @Test
    void portareUnaDifferenzaCambiaSoloIlSuoFile() throws IOException {
        SqlProject p = progetto();
        List<ProjectSync.DbObject> database = new ArrayList<>();
        for (int i = 0; i < 49; i++) {
            database.add(new ProjectSync.DbObject("dbo", "t" + i, "Tables",
                    "CREATE TABLE [dbo].[t" + i + "] ([id] " + (i == 7 ? "bigint" : "int") + ")"));
        }
        database.add(new ProjectSync.DbObject("dbo", "v", "Views",
                "create view dbo.v as select id from dbo.nonEsiste"));
        var differenze = ProjectSync.compare(database, p, SqlFlavor.SQLSERVER);
        assertEquals(1, differenze.size());
        String altro = Files.readString(dir.resolve("t8.sql"));
        assertEquals(dir.resolve("t7.sql").toRealPath(),
                ProjectSync.apply(differenze.getFirst(), p).toRealPath());
        assertTrue(Files.readString(dir.resolve("t7.sql")).contains("bigint"));
        assertEquals(altro, Files.readString(dir.resolve("t8.sql")));
    }
}

package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.DatabasePlugin;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Uno script del progettista fermato a metà su SQLite, poi corretto e ripreso: i valori restano. */
class RipresaStrutturaIntegrationTest {
    private final DatabasePlugin sqlite = PluginRegistry.load().byId("sqlite").orElseThrow();
    private final DdlDialect dialect = new PluginDdlDialect(sqlite);
    private Connection db;

    @BeforeEach
    void apri(@TempDir Path dir) throws SQLException {
        db = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("prova.db"));
        run("CREATE TABLE prezzi(id INTEGER PRIMARY KEY, a INTEGER, b INTEGER)");
        run("INSERT INTO prezzi VALUES(1,7,41),(2,7,42)");
    }

    @AfterEach
    void chiudi() throws SQLException {
        db.close();
    }

    @Test
    void ilNomeLiberatoDaUnaRinominaEPresoDaUnaColonnaNuova() throws SQLException {
        TableSpec before = table();
        TableSpec wanted = columns(before, before.columns().getFirst(), column(before, "a").withName("c"),
                column(before, "b").withName("a"), ColumnSpec.of("b", "INTEGER"));
        assertEquals(List.of("CREATE INDEX \"ix\" ON \"prezzi\" (\"c\")"), resume(before, wanted, "c", 3));
        assertEquals(List.of("1:7:41:null", "2:7:42:null"), rows("id, c, a, b"));
    }

    /** Le colonne finiscono con gli stessi nomi, nello stesso ordine, di quando si è cominciato. */
    @Test
    void ilNomeDiUnaColonnaToltaEPresoDaUnaRinominata() throws SQLException {
        run("ALTER TABLE prezzi RENAME COLUMN a TO x");
        run("ALTER TABLE prezzi RENAME COLUMN b TO a");
        TableSpec before = table();
        TableSpec wanted = columns(before, before.columns().getFirst(), column(before, "a").withName("x"),
                ColumnSpec.of("a", "INTEGER"));
        run("UPDATE prezzi SET a = 41");
        assertEquals(List.of("CREATE INDEX \"ix\" ON \"prezzi\" (\"x\")"), resume(before, wanted, "x", 3));
        assertEquals(List.of("1:41:null", "2:41:null"), rows("id, x, a"));
    }

    @Test
    void fermatoTraUnaRinominaELAltraRestaLaSeconda() throws SQLException {
        TableSpec before = table();
        TableSpec wanted = columns(before, before.columns().getFirst(), column(before, "a").withName("c"),
                column(before, "b").withName("a"), ColumnSpec.of("b", "INTEGER"));
        List<String> script = TableDiff.alterStatements(before, wanted, dialect);
        run(script.getFirst());
        TableSpec now = table();
        TableSpec left = TableDiff.remaining(before, wanted, now, TableDiff.progress(before, wanted, now, 1, dialect));
        assertEquals(script.subList(1, 3), TableDiff.alterStatements(now, left, dialect));
    }

    /** Se il database non è dove lo script doveva portarlo, si torna a riconoscere le colonne dal nome. */
    @Test
    void annullatoTuttoDalMotoreLoScriptRicomincia() throws SQLException {
        TableSpec before = table();
        TableSpec wanted = columns(before, before.columns().getFirst(), column(before, "a").withName("c"),
                column(before, "b"));
        assertEquals(null, TableDiff.progress(before, wanted, before, 1, dialect));
        assertEquals(TableDiff.alterStatements(before, wanted, dialect), TableDiff.alterStatements(before,
                TableDiff.remaining(before, wanted, before, null), dialect));
    }

    /**
     * Applica {@code wanted} con un indice univoco che i dati rifiutano, toglie «Unico» e riprende.
     *
     * @return le istruzioni della ripresa, già eseguite
     */
    private List<String> resume(TableSpec before, TableSpec wanted, String indexed, int executed) throws SQLException {
        TableSpec unique = wanted.withIndexes(List.of(new IndexSpec("ix", true, List.of(indexed))));
        List<String> script = TableDiff.alterStatements(before, unique, dialect);
        List<String> statements = script.stream().filter(s -> DdlScript.hasStatements(List.of(s))).toList();
        for (String s : statements.subList(0, executed)) {
            run(s);
        }
        assertThrows(SQLException.class, () -> run(statements.get(executed)));
        TableSpec now = table();
        TableSpec left = TableDiff.remaining(before, unique, now,
                TableDiff.progress(before, unique, now, executed, dialect))
                .withIndexes(List.of(new IndexSpec("ix", false, List.of(indexed))));
        List<String> retry = TableDiff.alterStatements(now, left, dialect);
        for (String s : retry) {
            run(s);
        }
        return retry;
    }

    private TableSpec table() throws SQLException {
        return TableSpec.fromTableInfo(sqlite.schemaModel(db, null, null).getFirst());
    }

    private static TableSpec columns(TableSpec t, ColumnSpec... columns) {
        return t.withColumns(List.of(columns));
    }

    private static ColumnSpec column(TableSpec t, String name) {
        return t.column(name).orElseThrow();
    }

    private void run(String sql) throws SQLException {
        try (var s = db.createStatement()) {
            s.execute(sql);
        }
    }

    private List<String> rows(String columns) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (var s = db.createStatement(); var rs = s.executeQuery("SELECT " + columns + " FROM prezzi ORDER BY id")) {
            while (rs.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
                    row.add(rs.getString(i));
                }
                rows.add(String.join(":", row.stream().map(String::valueOf).toList()));
            }
        }
        return rows;
    }
}

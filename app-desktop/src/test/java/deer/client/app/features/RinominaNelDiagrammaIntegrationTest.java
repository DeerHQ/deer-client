package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.db.DatabasePlugin;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una colonna rinominata nel diagramma ER porta con sé chiavi esterne e indici. */
class RinominaNelDiagrammaIntegrationTest {
    private static final String ORDINI = "PUBLIC.ORDINI";
    private final DatabasePlugin h2 = PluginRegistry.load().byId("h2").orElseThrow();
    private Connection db;
    private Statement s;

    @BeforeEach
    void apri(@TempDir Path dir) throws SQLException {
        db = DriverManager.getConnection("jdbc:h2:file:" + dir.resolve("prova"), "sa", "");
        s = db.createStatement();
        s.execute("CREATE TABLE CLIENTI(ID INTEGER PRIMARY KEY)");
        s.execute("CREATE TABLE ORDINI(ID INTEGER PRIMARY KEY, CLIENTE INTEGER, NOTA VARCHAR(20), "
                + "CONSTRAINT FK_CLIENTE FOREIGN KEY(CLIENTE) REFERENCES CLIENTI(ID))");
        s.execute("INSERT INTO CLIENTI VALUES(1)");
        s.execute("INSERT INTO ORDINI VALUES(5, 1, 'x')");
    }

    @AfterEach
    void chiudi() throws SQLException {
        db.close();
    }

    @Test
    void laChiaveEsternaRestaEIlDatabaseLaControllaAncora() throws SQLException {
        ErChangeSet changes = changes();
        rename(changes, "CLIENTE", "CLIENTE_ID");
        List<String> ddl = changes.statements(new PluginDdlDialect(h2));
        assertEquals(List.of("ALTER TABLE \"PUBLIC\".\"ORDINI\" RENAME COLUMN \"CLIENTE\" TO \"CLIENTE_ID\""), ddl);
        s.execute(ddl.getFirst());
        assertThrows(SQLException.class, () -> s.execute("INSERT INTO ORDINI(ID, CLIENTE_ID) VALUES(6, 99)"));
    }

    @Test
    void dueRinomineDiFilaEUnoScambioDiNomiSeguonoLaColonna() throws SQLException {
        ErChangeSet changes = changes();
        rename(changes, "CLIENTE", "C");
        rename(changes, "NOTA", "CLIENTE");
        rename(changes, "C", "ACQUIRENTE");
        assertEquals(List.of("ACQUIRENTE"),
                changes.table(ORDINI).orElseThrow().foreignKeys().getFirst().columns());
    }

    @Test
    void toltaLaColonnaVaViaLaChiaveAncheSeUnAltraNePrendeIlNome() throws SQLException {
        ErChangeSet changes = changes();
        var columns = changes.table(ORDINI).orElseThrow().columns();
        changes.setColumns(ORDINI, List.of(columns.getFirst(), columns.get(2).withName("CLIENTE")));
        assertEquals(List.of(), changes.table(ORDINI).orElseThrow().foreignKeys());
    }

    private ErChangeSet changes() throws SQLException {
        return new ErChangeSet(h2.editableTables(db, h2.schemaModel(db, null, "PUBLIC")));
    }

    private static void rename(ErChangeSet changes, String from, String to) {
        changes.setColumns(ORDINI, changes.table(ORDINI).orElseThrow().columns().stream()
                .map(c -> c.name().equals(from) ? c.withName(to) : c).toList());
    }
}

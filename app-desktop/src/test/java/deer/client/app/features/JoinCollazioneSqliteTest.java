package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.objects.ObjectSql;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.PluginRegistry;
import deer.client.sqltools.builder.QueryDialect;
import deer.client.sqltools.builder.QueryModel;
import deer.client.sqltools.builder.QueryModel.Table;
import deer.client.sqltools.builder.QuerySql;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I JOIN scritti da una chiave esterna trovano le righe che la chiave accetta: SQLite la controlla con
 * la collazione della colonna puntata, e in un'uguaglianza usa quella della colonna a sinistra.
 */
class JoinCollazioneSqliteTest {
    private final DatabasePlugin plugin = PluginRegistry.load().byId("sqlite").orElseThrow();

    @Test
    void ogniOrdineTrovaIlSuoClienteAncheConMaiuscoleDiverse(@TempDir Path dir) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("prova.db"));
                Statement st = c.createStatement()) {
            st.execute("PRAGMA foreign_keys = ON");
            st.execute("CREATE TABLE clienti (codice TEXT COLLATE NOCASE PRIMARY KEY)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente TEXT REFERENCES clienti (codice))");
            st.execute("INSERT INTO clienti VALUES ('Ada')");
            st.execute("INSERT INTO ordini VALUES (1, 'ada')");
            TableInfo clienti = info(c, "clienti");
            TableInfo ordini = info(c, "ordini");
            assertEquals(1, rows(st, ObjectSql.join(plugin, List.of(clienti, ordini))));
            assertEquals(1, rows(st, ObjectSql.join(plugin, List.of(ordini, clienti))));

            var joins = QueryBuilderView.keyJoins(ordini.foreignKeys().getFirst(), "o", "c");
            Table tc = new Table("c", null, "clienti", List.of("codice"));
            Table to = new Table("o", null, "ordini", List.of("id", "cliente"));
            for (List<Table> tables : List.of(List.of(tc, to), List.of(to, tc))) {
                QueryModel model = QueryModel.empty();
                for (Table t : tables) {
                    model = model.withTable(t);
                }
                assertEquals(1, rows(st, QuerySql.generate(model.withJoins(joins), QueryDialect.standard())));
            }
        }
    }

    private TableInfo info(Connection c, String name) throws SQLException {
        return plugin.tableInfo(c, new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false));
    }

    private static int rows(Statement st, String sql) throws SQLException {
        int n = 0;
        try (ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                n++;
            }
        }
        return n;
    }
}

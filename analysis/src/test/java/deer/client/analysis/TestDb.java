package deer.client.analysis;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;

/** Un database SQLite di prova con clienti, ordini, una vista, un trigger e un indice. */
public final class TestDb {
    private TestDb() {}

    /** Crea il file e apre una sessione. */
    public static DatabaseSession open(Path dir) throws Exception {
        Path db = dir.resolve("negozio.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, citta TEXT)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "importo REAL)");
            st.execute("CREATE INDEX ordini_cliente ON ordini(cliente_id)");
            st.execute("CREATE TABLE note (testo TEXT)");
            st.execute("CREATE VIEW totali AS SELECT c.nome, SUM(o.importo) AS totale FROM clienti c "
                    + "JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome");
            st.execute("CREATE VIEW nomi AS SELECT nome FROM clienti -- citta non serve");
            st.execute("CREATE TRIGGER ordini_controllo BEFORE INSERT ON ordini BEGIN "
                    + "SELECT RAISE(ABORT, 'importo negativo') WHERE NEW.importo < 0; END");
            st.execute("INSERT INTO clienti (nome, citta) VALUES ('Ada', 'Londra'), ('Grace', 'New York')");
            st.execute("INSERT INTO ordini (cliente_id, importo) VALUES (1, 10), (1, 20), (2, 5)");
        }
        return factory(dir).open(profile(db), null);
    }

    /** La connessione di prova. */
    public static ConnectionProfile profile(Path db) {
        return new ConnectionProfile("prova", "Negozio", "sqlite", "", 0, db.toString(), "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS);
    }

    /** La fabbrica delle connessioni, con i plugin inclusi. */
    public static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }
}

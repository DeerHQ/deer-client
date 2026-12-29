package deer.client.driver.live;

import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.engine.testing.PluginConformanceTest;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;

/**
 * La batteria comune dei plugin sul motore vero scelto con
 * {@code DEER_CLIENT_TEST_ENGINE}: struttura, modello dello schema, DDL,
 * query dei dati, piano, editor dati, ricerca, migrazione e analisi. Il
 * server è condiviso: ogni prova toglie prima gli oggetti dello scenario.
 */
@Tag(LiveEngine.TAG)
class LiveConformanceTest extends PluginConformanceTest {
    /** Gli oggetti che le prove creano, nell'ordine in cui si possono togliere. */
    private static final List<String> CLEANUP = List.of("DROP VIEW \"grandi\"", "DROP TABLE \"ordini\"",
            "DROP TABLE \"prodotti\"", "DROP TABLE \"clienti\"", "DROP TABLE \"note\"", "DROP TABLE \"scarti\"",
            "DROP TABLE \"etichette\"", "DROP TABLE \"indici\"", "DROP TABLE \"indici_bis\"", "DROP TABLE \"vincoli\"");

    /** Le tabelle con un nome che un modello JDBC leggerebbe a modo suo: le virgolette le mette il plugin. */
    private static final List<String> LITERAL = List.of("lista_a", "lista1a", "lista%a", "lista[1]a", "lista\\_a");

    private LiveEngine engine() {
        return LiveEngine.require();
    }

    @Override
    protected ConnectionProfile profile(Path dir) {
        return engine().profile();
    }

    @Override
    protected String schema() {
        return engine().schema();
    }

    @Override
    protected String catalog() {
        return engine().catalog();
    }

    @Override
    protected boolean has(Capability capability) {
        return engine().has(capability);
    }

    @Override
    protected List<String> scenario() {
        return engine().scenario(super.scenario());
    }

    @Override
    protected List<String> richIndexes() {
        List<String> out = new java.util.ArrayList<>(super.richIndexes());
        out.addAll(engine().richIndexes());
        return out;
    }

    @Override
    protected List<String> partialIndexes() {
        return engine().partialIndexes();
    }

    @Override
    protected boolean allowsEqualIndexes() {
        return engine().allowsEqualIndexes();
    }

    @Override
    protected deer.client.db.MetaKind kindWithoutDdl() {
        return engine().hasPackages() ? null : super.kindWithoutDdl();
    }

    @Override
    protected String adapt(String createTable) {
        return engine().ddl(createTable);
    }

    @Override
    protected DatabaseSession open(Path dir) throws Exception {
        return engine().open();
    }

    @Override
    protected DatabaseSession prepared(Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            for (String sql : CLEANUP) {
                LiveEngine.attempt(s, sql);
            }
            for (String table : LITERAL) {
                LiveEngine.attempt(s, "DROP TABLE " + s.plugin().quoteIdentifier(table));
            }
            if (createsSchemas()) {
                for (String table : List.of("\"zona_a\".\"contatti\"", "\"zona1a\".\"contatti\"",
                        "\"zona1a\".\"privati\"")) {
                    LiveEngine.attempt(s, "DROP TABLE " + table);
                }
                LiveEngine.attempt(s, engine().ddl("DROP SCHEMA \"zona_a\""));
                LiveEngine.attempt(s, engine().ddl("DROP SCHEMA \"zona1a\""));
            }
        }
        return super.prepared(dir);
    }
}

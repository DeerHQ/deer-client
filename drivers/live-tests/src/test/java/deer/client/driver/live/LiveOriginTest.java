package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Una lettura semplice, senza schema, sul motore vero: la sessione dice quale tabella ha letto, e quella
 * tabella ha la chiave che serve a modificare il risultato.
 */
@Tag(LiveEngine.TAG)
class LiveOriginTest {

    @Test
    void diUnaLetturaSenzaSchemaSiSaQualeTabellaHaLetto() throws Exception {
        LiveEngine engine = LiveEngine.require();
        // ClickHouse e il connettore in memoria di Trino non hanno righe che la griglia modifichi così.
        assumeTrue(!List.of("clickhouse", "trino").contains(engine.id()), "niente griglia da provare");
        try (DatabaseSession s = engine.open()) {
            LiveEngine.attempt(s, "DROP TABLE dc_origine");
            s.execute("CREATE TABLE dc_origine (id integer PRIMARY KEY, nome varchar(20))",
                    ExecutionOptions.DEFAULT.confirm()).join();
            try {
                var rows = (ExecutionResult.Rows) s.execute("SELECT id, nome FROM dc_origine",
                        ExecutionOptions.DEFAULT.withLocateTable(true)).join();
                TableOrigin origin = rows.origin();
                assertNotNull(origin, engine.id());
                if (engine.schema() != null && !engine.id().equals("sqlite")) {
                    assertEquals(engine.schema().toLowerCase(Locale.ROOT),
                            origin.schema().toLowerCase(Locale.ROOT));
                }
                String name = s.plugin().identifierCase().stored(origin.table(), origin.tableQuoted())
                        .orElse("DC_ORIGINE");
                TableInfo info = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, name, origin.catalog(),
                        origin.schema(), null, null, "", false)).join();
                assertEquals(List.of("id"),
                        info.primaryKey().stream().map(k -> k.toLowerCase(Locale.ROOT)).toList(), engine.id());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_origine");
            }
        }
    }
}

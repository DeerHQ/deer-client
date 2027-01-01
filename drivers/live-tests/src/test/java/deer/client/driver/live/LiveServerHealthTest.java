package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.monitor.ServerMonitor;
import deer.client.engine.DatabaseSession;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le query della salute del server sul motore vero: indicatori, attese, controlli, parametri e confronti. */
@Tag(LiveEngine.TAG)
class LiveServerHealthTest {
    @Test
    void leQueryDellaSaluteGirano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("postgresql", "mysql", "sqlserver").contains(engine.id()),
                engine.id() + ": serve un utente con le viste del catalogo");
        try (DatabaseSession session = engine.open()) {
            ServerMonitor monitor = session.plugin().monitor();
            Map<String, String> queries = new LinkedHashMap<>();
            monitor.indicators().forEach(i -> queries.put(i.id(), i.sql()));
            monitor.waits().ifPresent(r -> queries.put("waits", r.sql()));
            // mysql.user vuole un privilegio che l'utente di prova può non avere.
            monitor.checks().stream().filter(c -> !c.permission().equals("SELECT mysql.user"))
                    .forEach(c -> queries.put("check " + c.id(), c.sql()));
            monitor.parameters().forEach(r -> queries.put(r.id(), r.sql()));
            List<String> failures = new ArrayList<>();
            queries.forEach((name, sql) -> {
                try {
                    session.metadata().read((c, p) -> {
                        try (var st = c.createStatement(); var rs = st.executeQuery(sql)) {
                            return rs.next();
                        }
                    }).join();
                } catch (Exception e) {
                    failures.add(name + ": " + e.getMessage());
                }
            });
            assertTrue(failures.isEmpty(), failures.toString());
        }
    }
}

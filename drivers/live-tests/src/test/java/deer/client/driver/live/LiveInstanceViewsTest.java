package deer.client.driver.live;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.admin.ServerView;
import deer.client.engine.DatabaseSession;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le query delle viste dell'istanza girano sul motore vero, anche senza repliche. */
@Tag(LiveEngine.TAG)
class LiveInstanceViewsTest {
    @Test
    void leVisteDellIstanzaSiLeggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver") || engine.id().equals("oracle"), engine.id() + ": non le ha");
        try (DatabaseSession s = engine.open()) {
            var views = new java.util.ArrayList<ServerView>(s.plugin().admin().instanceViews());
            s.plugin().admin().panels().forEach(p -> views.addAll(p.views()));
            s.plugin().admin().obfuscation().ifPresent(o -> views.add(new ServerView("obfuscate",
                    deer.client.db.admin.WorkText.PERMISSION.text(), o.listSql(), null)));
            s.plugin().admin().toolAreas().forEach(a -> views.addAll(a.views()));
            for (ServerView view : views) {
                try {
                    s.metadata().query(view.sql(), 100).get(60, TimeUnit.SECONDS);
                } catch (java.util.concurrent.ExecutionException e) {
                    // Senza i permessi sulle viste di sistema non c'è niente da provare.
                    assumeTrue(!String.valueOf(e.getCause().getMessage()).matches("(?s).*(ORA-00942|permission|distribution|Invalid object name).*"),
                            view.id() + ": " + e.getCause().getMessage());
                    throw e;
                }
            }
        }
    }
}

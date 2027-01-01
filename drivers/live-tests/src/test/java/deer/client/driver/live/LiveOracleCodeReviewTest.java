package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.review.CodeAnalyzer;
import deer.client.sqltools.review.CodeReport;
import deer.client.sqltools.review.RuleSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il sorgente che Oracle restituisce per una procedura si analizza e dà le segnalazioni attese. */
@Tag(LiveEngine.TAG)
class LiveOracleCodeReviewTest {
    @Test
    void ilSorgenteDelloSchemaSiAnalizza() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "il PL/SQL è di Oracle");
        try (DatabaseSession s = engine.open()) {
            try {
                s.execute("CREATE OR REPLACE PROCEDURE dc_review IS BEGIN NULL; "
                        + "EXCEPTION WHEN OTHERS THEN NULL; END;", ExecutionOptions.DEFAULT.confirm()).join();
                var md = s.metadata();
                MetaNode node = md.search("DC_REVIEW", Set.of(MetaKind.PROCEDURE), 0).join().getFirst();
                String source = md.source(node).join();
                CodeReport r = new CodeAnalyzer(PluginRegistry.load().byId("oracle").orElseThrow().codeLanguage()
                        .orElseThrow(), SqlFlavor.ORACLE, RuleSet.DEFAULT).analyze(
                                List.of(new CodeAnalyzer.Source("dc_review", source)), () -> false, n -> { });
                assertTrue(r.unread().isEmpty(), source + r.unread());
                assertTrue(r.findings().stream().anyMatch(f -> f.rule().equals("when-others-null")), source);
            } finally {
                LiveEngine.attempt(s, "DROP PROCEDURE dc_review");
            }
        }
    }
}

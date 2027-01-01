package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sqltools.SourceMatcher;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * La ricerca di un testo nel sorgente, sul motore vero: lo stesso testo in una
 * procedura, una vista e un trigger dà tre oggetti.
 */
@Tag(LiveEngine.TAG)
class LiveSourceSearchTest {

    @Test
    void ilTestoSiTrovaInProceduraVistaETrigger() throws Exception {
        LiveEngine engine = LiveEngine.require();
        boolean oracle = engine.id().startsWith("oracle");
        boolean sqlserver = engine.id().startsWith("sqlserver");
        boolean postgres = engine.id().startsWith("postgresql");
        org.junit.jupiter.api.Assumptions.assumeTrue(oracle || sqlserver || postgres,
                "Oracle, SQL Server e PostgreSQL");
        List<String> create = oracle
                ? List.of("CREATE TABLE cerca_t (id NUMBER)",
                        "CREATE VIEW cerca_v AS SELECT id AS parolacercata FROM cerca_t",
                        "CREATE PACKAGE cerca_k AS PROCEDURE p; END;",
                        "CREATE PACKAGE BODY cerca_k AS PROCEDURE p IS parolacercata NUMBER; BEGIN NULL; END; END;",
                        "CREATE TRIGGER cerca_g BEFORE INSERT ON cerca_t FOR EACH ROW "
                                + "DECLARE parolacercata NUMBER; BEGIN NULL; END;")
                : sqlserver
                ? List.of("CREATE TABLE cerca_t (id int)",
                        "CREATE VIEW cerca_v AS SELECT id AS parolacercata FROM cerca_t",
                        "CREATE PROCEDURE cerca_p AS SELECT 1 AS parolacercata",
                        "CREATE TRIGGER cerca_g ON cerca_t AFTER INSERT AS SELECT 1 AS parolacercata")
                : List.of("CREATE TABLE cerca_t (id int)",
                        "CREATE VIEW cerca_v AS SELECT id AS parolacercata FROM cerca_t",
                        "CREATE FUNCTION cerca_p() RETURNS trigger LANGUAGE plpgsql AS "
                                + "$$ DECLARE parolacercata int; BEGIN RETURN NEW; END $$",
                        "CREATE TRIGGER cerca_parolacercata BEFORE INSERT ON cerca_t FOR EACH ROW "
                                + "EXECUTE FUNCTION cerca_p()");
        List<String> drop = oracle
                ? List.of("DROP VIEW cerca_v", "DROP PACKAGE cerca_k", "DROP TABLE cerca_t")
                : sqlserver
                ? List.of("DROP VIEW cerca_v", "DROP PROCEDURE cerca_p", "DROP TABLE cerca_t")
                : List.of("DROP VIEW cerca_v", "DROP TABLE cerca_t", "DROP FUNCTION cerca_p()");
        try (DatabaseSession s = engine.open()) {
            drop.forEach(sql -> LiveEngine.attempt(s, sql));
            try {
                for (String sql : create) {
                    s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
                }
                if (!s.isAutoCommit()) {
                    s.commit().join();
                }
                SourceMatcher matcher = new SourceMatcher(
                        new SourceMatcher.Options("parolacercata", false, false, false, true, true));
                int found = 0;
                for (MetaNode node : s.metadata().sourceObjects(Set.of(MetaKind.VIEW, MetaKind.PROCEDURE,
                        MetaKind.FUNCTION, MetaKind.PACKAGE, MetaKind.TRIGGER)).join()) {
                    if (!node.name().toLowerCase(java.util.Locale.ROOT).startsWith("cerca_")) {
                        continue;
                    }
                    var source = s.metadata().readableSource(node).join();
                    if (source.isPresent()
                            && !matcher.find(source.get(), s.plugin().flavor(), () -> false).isEmpty()) {
                        found++;
                    }
                }
                assertEquals(3, found);
            } finally {
                drop.forEach(sql -> LiveEngine.attempt(s, sql));
            }
        }
    }
}

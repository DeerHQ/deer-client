package deer.client.sqltools.refactor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CatalogView;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuickFixesTest {
    private static final List<SqlFlavor> GRAMMARS = List.of(SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE);

    private static String fix(SqlFlavor flavor, String sql, QuickFixes.Kind kind) {
        return QuickFixes.apply(sql, new QuickFixes(flavor, CatalogView.EMPTY, n -> n).all(sql, kind));
    }

    @Test
    void ugualeNullDiventaIsNullMaNonNelSet() {
        for (SqlFlavor f : GRAMMARS) {
            assertEquals("update t set a = null where \"b\" IS NULL /* = null */ and c IS NOT NULL",
                    fix(f, "update t set a = null where \"b\" = null /* = null */ and c <> null",
                            QuickFixes.Kind.EQ_NULL));
        }
    }

    @Test
    void tabelleConLaVirgolaDiventanoJoin() {
        for (SqlFlavor f : GRAMMARS) {
            assertEquals("select 1 from a JOIN b ON a.id = b.a where a.x > 0",
                    fix(f, "select 1 from a, b where a.id = b.a and a.x > 0", QuickFixes.Kind.COMMA_JOIN));
        }
    }

    @Test
    void aliasESostituzioneDelNumero() {
        for (SqlFlavor f : GRAMMARS) {
            assertEquals("select oi.id from order_items oi order by oi.id",
                    fix(f, "select order_items.id from order_items order by order_items.id",
                            QuickFixes.Kind.ADD_ALIAS));
            assertEquals("select a, b as n from t order by n desc, a",
                    fix(f, "select a, b as n from t order by 2 desc, 1", QuickFixes.Kind.ORDER_NUMBER));
        }
    }

    @Test
    void laRinominaLasciaStareLaSottoqueryConUnAltraTabella() {
        String sql = "select o.id from ordini o where exists (select 1 from righe o where o.n = 1) -- o.id";
        for (SqlFlavor f : GRAMMARS) {
            List<QuickFixes.Edit> edits = new Renaming(f, CatalogView.EMPTY)
                    .rename(sql, sql.indexOf(" o ") + 1, "ord").orElseThrow().edits();
            assertEquals("select ord.id from ordini ord where exists (select 1 from righe o where o.n = 1) -- o.id",
                    QuickFixes.apply(sql, edits));
        }
    }
}

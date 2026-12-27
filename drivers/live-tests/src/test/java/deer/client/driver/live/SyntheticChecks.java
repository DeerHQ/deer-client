package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.util.List;
import java.util.Set;

/** I controlli comuni ai test del generatore, su SQLite e sui motori veri. */
final class SyntheticChecks {
    private SyntheticChecks() {}

    static List<Object> one(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return rows.rows().getFirst();
    }

    static BigDecimal decimal(Object value) {
        return new BigDecimal(String.valueOf(value).strip()).setScale(2, RoundingMode.HALF_UP);
    }

    /** Conteggi e somme della tabella a tipi misti uguali a quelli attesi dal generatore. */
    static void mixedMatches(DatabaseSession s, String table, long seed, long rows) {
        String t = s.plugin().quoteIdentifier(table);
        List<Object> got = one(s, "SELECT COUNT(*), SUM(\"intero\"), SUM(\"numero\"), COUNT(\"testo\"), "
                + "COUNT(\"contenuto\"), MIN(\"id\"), MAX(\"id\") FROM " + t);
        SyntheticData.Expected want = SyntheticData.expected(seed, rows);
        assertEquals(want.rows(), Long.parseLong(String.valueOf(got.get(0))), "righe");
        assertEquals(want.sumInteger(), Long.parseLong(String.valueOf(got.get(1))), "somma degli interi");
        assertEquals(want.sumDecimal(), decimal(got.get(2)), "somma dei decimali");
        assertEquals(want.nonNullText(), Long.parseLong(String.valueOf(got.get(3))), "testi non nulli");
        assertEquals(want.nonNullBlob(), Long.parseLong(String.valueOf(got.get(4))), "byte non nulli");
        assertEquals(1L, Long.parseLong(String.valueOf(got.get(5))), "prima chiave");
        assertEquals(rows, Long.parseLong(String.valueOf(got.get(6))), "ultima chiave");
    }

    /** I tipi JDBC delle colonne della tabella a tipi misti sono quelli che il tipo logico vuole. */
    static void mixedTypes(DatabaseSession s, MetaNode table, boolean temporalAsText) throws Exception {
        TableInfo info = s.metadata().tableInfo(table).join();
        List<String> names = info.columns().stream().map(ColumnDef::name).toList();
        assertEquals(SyntheticData.mixedColumns().stream().map(SyntheticData.Column::name).toList(), names);
        assertTrue(Set.of(Types.BIGINT, Types.INTEGER).contains(info.columns().get(0).jdbcType()), "id");
        assertTrue(Set.of(Types.NUMERIC, Types.DECIMAL, Types.REAL, Types.DOUBLE, Types.FLOAT)
                .contains(info.columns().get(2).jdbcType()), "numero: " + info.columns().get(2).typeName());
        assertTrue(Set.of(Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB)
                .contains(info.columns().get(6).jdbcType()), "contenuto: " + info.columns().get(6).typeName());
        if (!temporalAsText) {
            assertTrue(Set.of(Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE)
                    .contains(info.columns().get(4).jdbcType()), "quando: " + info.columns().get(4).typeName());
        }
    }
}

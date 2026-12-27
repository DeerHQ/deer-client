package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Operator;
import java.sql.Types;
import org.junit.jupiter.api.Test;

class CostruttoreSenzaValoreTest {
    private static final ColumnDef NUMERO = column("id", "int4", Types.INTEGER);
    private static final ColumnDef TESTO = column("nome", "text", Types.VARCHAR);

    private static ColumnDef column(String name, String type, int jdbcType) {
        return new ColumnDef(name, type, jdbcType, 0, 0, true, null, false, "", 1);
    }

    private static Condition condition(Operator op, String value, boolean expression) {
        return new Condition("t", "c", op, value, expression);
    }

    @Test
    void senzaValoreUnaColonnaNonDiTestoNonEntraNellSql() {
        assertTrue(QueryBuilderView.waitsForValue(condition(Operator.EQ, "", false), NUMERO));
        assertTrue(QueryBuilderView.waitsForValue(condition(Operator.IN, "  ", false), NUMERO));
    }

    @Test
    void suUnaColonnaDiTestoLaStringaVuotaEUnValore() {
        assertFalse(QueryBuilderView.waitsForValue(condition(Operator.EQ, "", false), TESTO));
    }

    @Test
    void conUnValoreUnEspressioneOUnOperatoreSenzaValoreLaCondizioneResta() {
        assertFalse(QueryBuilderView.waitsForValue(condition(Operator.EQ, "7", false), NUMERO));
        assertFalse(QueryBuilderView.waitsForValue(condition(Operator.EQ, "", true), NUMERO));
        assertFalse(QueryBuilderView.waitsForValue(condition(Operator.IS_NULL, "", false), NUMERO));
    }
}

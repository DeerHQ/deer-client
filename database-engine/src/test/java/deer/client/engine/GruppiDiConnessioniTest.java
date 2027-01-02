package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GruppiDiConnessioniTest {
    private static final MergedRows.Texts TEXTS = new MergedRows.Texts() {
        public String serverColumn() {
            return "server";
        }

        public String anomalyColumn() {
            return "anomalia";
        }

        public String noAnswer(String error) {
            return "muto: " + error;
        }

        public String missingColumns(String columns) {
            return "manca: " + columns;
        }
    };

    private static InstanceQuery.Rows rows(List<Object> values, String... names) {
        List<ColumnInfo> columns = new ArrayList<>();
        for (String n : names) {
            columns.add(new ColumnInfo(n, "INTEGER", Types.INTEGER, "", 0, 0));
        }
        return new InstanceQuery.Rows(columns, List.of(values), false, Duration.ZERO);
    }

    @Test
    void laGrigliaUnitaSegnalaServerMutoEColonnaInMeno() {
        MergedRows.Result r = MergedRows.merge(List.of(
                new MergedRows.Source("uno", rows(List.of(1, 2), "a", "b"), ""),
                new MergedRows.Source("due", rows(List.of(3), "A"), ""),
                new MergedRows.Source("tre", null, "spento")), TEXTS);
        assertEquals(List.of("tre"), r.silent());
        assertEquals(Map.of("due", List.of("b")), r.missing());
        assertEquals(3, r.rows().size());
        assertEquals("manca: b", r.rows().get(1).get(1));
        assertEquals("muto: spento", r.rows().get(2).get(1));
    }

    @Test
    void leTreRegoleDopoUnErroreSulSecondo() throws Exception {
        assertEquals(List.of(1, 2), eseguiti(GroupRun.OnError.STOP, false));
        assertEquals(List.of(1, 2, 3), eseguiti(GroupRun.OnError.CONTINUE, false));
        assertEquals(List.of(1, 2), eseguiti(GroupRun.OnError.ASK, false));
        assertEquals(List.of(1, 2, 3), eseguiti(GroupRun.OnError.ASK, true));
    }

    private static List<Integer> eseguiti(GroupRun.OnError rule, boolean answer) throws InterruptedException {
        List<Integer> done = new ArrayList<>();
        GroupRun.run(List.of(1, 2, 3), 1, rule, true, t -> {
            done.add(t);
            return t != 2;
        }, () -> false, t -> answer, (t, s) -> { });
        return done;
    }
}

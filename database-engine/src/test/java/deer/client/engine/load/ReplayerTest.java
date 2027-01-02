package deer.client.engine.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReplayerTest {
    @Test
    void ordineScritturaEValori() throws Exception {
        var workload = ReplayWorkload.parse("""
                session,time,sql
                1,2027-01-01 10:00:00.000,SELECT 'segreto'
                1,2027-01-01 10:00:00.010,DELETE FROM t
                1,2027-01-01 10:00:00.020,SELECT 2
                1,2027-01-01 10:00:00.030,SELECT ?
                """);
        List<String> sent = new ArrayList<>();
        var report = new Replayer(workload, new Replayer.Limits(1, 4, 60, false), SqlFlavor.STANDARD,
                () -> new Replayer.Client() {
                    public long run(String sql) {
                        sent.add(sql);
                        return 1;
                    }

                    public void cancel() {
                    }

                    public void close() {
                    }
                }).run();

        assertEquals(List.of("SELECT 'segreto'", "SELECT 2"), sent);
        assertEquals(1, report.incomplete());
        assertEquals(1, report.writesSkipped());
        assertFalse(report.save().contains("segreto"));
        assertEquals(report, ReplayReport.read(report.save()));
    }
}

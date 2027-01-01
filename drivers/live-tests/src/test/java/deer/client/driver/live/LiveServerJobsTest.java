package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.jobs.ServerJob;
import deer.client.db.jobs.ServerJobs;
import deer.client.engine.DatabaseSession;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Le letture dei job del server girano sul catalogo vero: solo letture, nulla da pulire. */
@Tag(LiveEngine.TAG)
class LiveServerJobsTest {

    @Test
    void elencoStoriaEScriptSiLeggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession session = engine.open()) {
            Optional<ServerJobs> jobs = session.plugin().admin().jobs();
            assumeTrue(jobs.isPresent(), engine.id() + ": il motore non ha job del server");
            assertDoesNotThrow(() -> session.metadata().read(jobs.get()::notices).join());
            var list = session.metadata().read(jobs.get()::list).join();
            assertDoesNotThrow(() -> session.metadata().read(jobs.get()::options).join());
            for (ServerJob job : list.stream().limit(3).toList()) {
                assertDoesNotThrow(() -> session.metadata().read(c -> jobs.get().history(c, job)).join());
                assertTrue(session.metadata().read(c -> jobs.get().read(c, job)).join().name().equals(job.name()));
            }
        }
    }
}

package deer.client.ai.local;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il download vero, dalle release pubbliche: 3,4 GB di modello e il motore di
 * questo sistema. Parte solo con {@code DEER_CLIENT_TEST_DOWNLOAD=1}; non
 * avvia il motore.
 */
class LocalAiDownloadLiveTest {
    @TempDir
    Path dir;

    @Test
    void scaricaModelloEMotoreDalleReleasePubbliche() throws Exception {
        assumeTrue("1".equals(System.getenv("DEER_CLIENT_TEST_DOWNLOAD")), "download vero spento");
        Optional<LlamaEngine.Build> build = LlamaEngine.current();
        assumeTrue(build.isPresent(), "nessun motore per questo sistema");
        LocalAi local = new LocalAi(dir, null, LocalModel.DEER_AI_SQL_1, build, Optional.empty());
        long started = System.nanoTime();
        local.install((step, done, total) -> {}, () -> false);
        long seconds = (System.nanoTime() - started) / 1_000_000_000L;
        LocalAi.Status s = local.status();
        assertTrue(s.ready(), s.toString());
        assertEquals(LocalModel.DEER_AI_SQL_1.size(), Files.size(local.modelFile()));
        Path exe = local.executable().orElseThrow();
        assertTrue(Files.isExecutable(exe) || exe.toString().endsWith(".exe"), exe.toString());
        System.out.println("[download] " + build.get().platform() + " in " + seconds + " s, motore " + exe);
    }
}

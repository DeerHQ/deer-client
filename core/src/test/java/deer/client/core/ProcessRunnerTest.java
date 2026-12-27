package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import org.junit.jupiter.api.Test;

class ProcessRunnerTest {
    /** Un programma lento, come un backup, non deve fermare quello che legge una password. */
    @Test
    void unProgrammaFinisceAncheSeIThreadCondivisiSonoOccupati() throws Exception {
        CountDownLatch end = new CountDownLatch(1);
        try {
            for (int i = 0; i < Math.max(1, ForkJoinPool.getCommonPoolParallelism()); i++) {
                ForkJoinPool.commonPool().execute(() -> {
                    try {
                        end.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            ProcessRunner.Result result = assertTimeoutPreemptively(Duration.ofSeconds(30),
                    () -> ProcessRunner.run(List.of(java, "-version"), Duration.ofSeconds(25)));
            assertTrue(result.ok(), result.stderr());
            assertTrue(result.stderr().contains("version"), result.stderr());
        } finally {
            end.countDown();
        }
    }

    @Test
    void leRigheArrivanoUnaAllaVoltaENonRestanoNelRisultato() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> lines = new ArrayList<>();
        ProcessRunner.Result result = ProcessRunner.run(List.of(java, "--version"), null, null,
                Duration.ofSeconds(25), lines::add);
        assertTrue(result.ok(), result.stderr());
        assertEquals("", result.stdout());
        assertTrue(lines.size() > 1, lines.toString());
    }
}

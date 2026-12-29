package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Una copia sola dell'app salva la sessione di una cartella. */
class SessionLockTest {
    @TempDir
    Path data;

    @Test
    void laSessioneEDellaPrimaCopiaFinoAllaSuaChiusura() {
        try (SessionLock first = SessionLock.take(data)) {
            assertTrue(first.owner());
            try (SessionLock second = SessionLock.take(data)) {
                assertFalse(second.owner());
            }
            // Chiudere la seconda non libera la prima.
            try (SessionLock third = SessionLock.take(data)) {
                assertFalse(third.owner());
            }
        }
        try (SessionLock next = SessionLock.take(data)) {
            assertTrue(next.owner());
        }
    }

    @Test
    void unAltroProcessoNonLaPrende() throws Exception {
        try (SessionLock mine = SessionLock.take(data)) {
            assertTrue(mine.owner());
            assertFalse(ownerInAnotherProcess());
        }
        assertTrue(ownerInAnotherProcess());
    }

    private boolean ownerInAnotherProcess() throws Exception {
        Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                System.getProperty("java.class.path"), Other.class.getName(), data.toString()).inheritIO().start();
        int exit = p.waitFor();
        assertTrue(exit == Other.OWNER || exit == Other.NOT_OWNER, "uscita " + exit);
        return exit == Other.OWNER;
    }

    /** L'altra copia, ridotta a chiedere la sessione. */
    static final class Other {
        static final int OWNER = 10;
        static final int NOT_OWNER = 11;

        private Other() {}

        public static void main(String[] args) {
            System.exit(SessionLock.take(Path.of(args[0])).owner() ? OWNER : NOT_OWNER);
        }
    }
}

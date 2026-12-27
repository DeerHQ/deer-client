package deer.client.platform.linux;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import deer.client.platform.CredentialException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class SecretServiceCredentialStoreTest {

    /**
     * Scrive davvero nel Secret Service: gira solo con
     * DEER_CLIENT_TEST_SECRET_SERVICE=1, dentro una sessione D-Bus con un
     * portachiavi sbloccato (BUILD.md). La password di prova è casuale.
     */
    @Test
    @EnabledOnOs(OS.LINUX)
    @EnabledIfEnvironmentVariable(named = "DEER_CLIENT_TEST_SECRET_SERVICE", matches = "1")
    void unaPasswordConCaratteriSpecialiSiRileggeESiCancella() throws Exception {
        var store = new SecretServiceCredentialStore();
        assertTrue(store.isAvailable());
        String key = "test:" + UUID.randomUUID();
        String password = "pà$$ \"wörd\" -w ; " + UUID.randomUUID();
        store.store(key, Secret.of(password));
        try {
            assertEquals(password, store.read(key).orElseThrow().reveal());
            // Un altro store, come dopo un riavvio del client, la ritrova.
            assertEquals(password, new SecretServiceCredentialStore().read(key).orElseThrow().reveal());
        } finally {
            store.delete(key);
        }
        assertTrue(store.read(key).isEmpty());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void senzaUnServizioSulBusNonEDisponibile(@TempDir Path dir) throws Exception {
        // Così risponde secret-tool quando nessuno offre org.freedesktop.secrets.
        Path tool = script(dir, """
                #!/bin/sh
                echo "secret-tool: The name org.freedesktop.secrets was not provided by any .service files" >&2
                exit 1
                """);
        var store = new SecretServiceCredentialStore(Optional.of(tool), true);
        assertFalse(store.isAvailable());
        assertThrows(CredentialException.class, () -> store.store("test:chiave", Secret.of(UUID.randomUUID().toString())));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void conUnServizioCheRispondeEDisponibile(@TempDir Path dir) throws Exception {
        // Chiave assente: uscita 1 e nessun messaggio.
        Path tool = script(dir, """
                #!/bin/sh
                exit 1
                """);
        assertTrue(new SecretServiceCredentialStore(Optional.of(tool), true).isAvailable());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void unServizioCheNonRispondeNonFermaLAvvio(@TempDir Path dir) throws Exception {
        Path tool = script(dir, """
                #!/bin/sh
                exec sleep 60
                """);
        long start = System.nanoTime();
        assertFalse(new SecretServiceCredentialStore(Optional.of(tool), true).isAvailable());
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        assertTrue(seconds < 10, "attesa di " + seconds + " s");
    }

    @Test
    void senzaSecretToolOSenzaBusNonEDisponibile(@TempDir Path dir) {
        assertFalse(new SecretServiceCredentialStore(Optional.empty(), true).isAvailable());
        assertFalse(new SecretServiceCredentialStore(Optional.of(dir.resolve("secret-tool")), false).isAvailable());
    }

    private static Path script(Path dir, String body) throws Exception {
        Path tool = dir.resolve("secret-tool");
        Files.writeString(tool, body);
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
        return tool;
    }
}

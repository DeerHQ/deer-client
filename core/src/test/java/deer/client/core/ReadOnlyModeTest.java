package deer.client.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReadOnlyModeTest {
    @AfterEach
    void spegni() {
        ReadOnlyMode.reset();
    }

    @Test
    void senzaFileESpentoEAccesoConLaPresentazione(@TempDir Path dir) {
        ReadOnlyMode.State s = ReadOnlyMode.open(dir);
        assertFalse(s.on());
        assertTrue(s.withPresentation());
        assertFalse(ReadOnlyMode.isOn());
    }

    @Test
    void loStatoSiSalvaESiRilegge(@TempDir Path dir) {
        ReadOnlyMode.open(dir);
        List<Boolean> seen = new ArrayList<>();
        ReadOnlyMode.addListener(seen::add);
        ReadOnlyMode.set(true);
        ReadOnlyMode.set(true);
        ReadOnlyMode.setWithPresentation(false);
        assertEquals(List.of(true), seen);
        assertTrue(Files.exists(dir.resolve(ReadOnlyMode.FILE)));
        ReadOnlyMode.reset();
        assertFalse(ReadOnlyMode.isOn());
        ReadOnlyMode.State again = ReadOnlyMode.open(dir);
        assertTrue(again.on());
        assertFalse(again.withPresentation());
        assertTrue(ReadOnlyMode.isOn());
    }

    @Test
    void conUnFileLentoLoStatoValeSubitoESiScrivePiuTardi(@TempDir Path dir) throws Exception {
        List<Runnable> later = new ArrayList<>();
        assertFalse(ReadOnlyMode.opened(dir));
        ReadOnlyMode.open(dir, (file, state) -> later.add(() -> {
            try {
                file.write(state);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }));
        assertTrue(ReadOnlyMode.opened(dir));
        assertFalse(ReadOnlyMode.opened(dir.resolve("altra")));
        ReadOnlyMode.set(true);
        assertTrue(ReadOnlyMode.isOn(), "vale prima che il file sia scritto");
        assertFalse(Files.exists(dir.resolve(ReadOnlyMode.FILE)));
        ReadOnlyMode.setWithPresentation(false);
        assertEquals(2, later.size());
        later.forEach(Runnable::run);
        ReadOnlyMode.reset();
        assertEquals(new ReadOnlyMode.State(true, false), ReadOnlyMode.open(dir));
    }

    @Test
    void unFileIlleggibileValeComeSpento(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve(ReadOnlyMode.FILE), "{non json", StandardCharsets.UTF_8);
        assertFalse(ReadOnlyMode.open(dir).on());
        assertFalse(ReadOnlyMode.isOn());
    }
}

package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

/**
 * Il .rpm chiede ogni libreria di sistema che le librerie native di JavaFX
 * collegano: jpackage non guarda dentro i jar, e senza l'elenco di
 * build.gradle.kts «dnf» installa il client senza GTK 3. La prova legge le
 * librerie dal jar di JavaFX dell'architettura della build: se un
 * aggiornamento di JavaFX ne collega una nuova, lo dice.
 */
@EnabledOnOs(OS.LINUX)
class DipendenzeRpmTest {

    /** Le librerie di glibc, che ogni sistema rpm ha già. */
    private static final Set<String> GLIBC = Set.of("libc.so.6", "libm.so.6", "libdl.so.2", "libpthread.so.0",
            "librt.so.1", "ld-linux-x86-64.so.2", "ld-linux-aarch64.so.1");

    @Test
    void ilRpmChiedeLeLibrerieCheJavaFxCollega() throws IOException {
        Set<String> declared = Set.of(System.getProperty("test.rpm.requires").split("\\|"));
        Set<String> linked = linkedByJavaFx();
        assertFalse(linked.isEmpty(), "Nessuna libreria nativa nel jar di JavaFX");

        List<String> missing = new ArrayList<>();
        for (String soname : linked) {
            if (!GLIBC.contains(soname) && !declared.contains(soname + "()(64bit)")) {
                missing.add(soname);
            }
        }
        assertEquals(List.of(), missing, "Da aggiungere a rpmRequires in app-desktop/build.gradle.kts");
    }

    /** I soname che le librerie nel jar di javafx-graphics chiedono al sistema, non a JavaFX stesso. */
    private static Set<String> linkedByJavaFx() throws IOException {
        URL glass = DipendenzeRpmTest.class.getClassLoader().getResource("libglass.so");
        JarURLConnection connection = (JarURLConnection) glass.openConnection();
        connection.setUseCaches(false);
        Set<String> needed = new TreeSet<>();
        Set<String> bundled = new TreeSet<>();
        try (JarFile jar = connection.getJarFile()) {
            for (JarEntry entry : jar.stream().filter(e -> e.getName().endsWith(".so")).toList()) {
                bundled.add(entry.getName());
                try (InputStream in = jar.getInputStream(entry)) {
                    needed.addAll(needed(in.readAllBytes()));
                }
            }
        }
        needed.removeAll(bundled);
        return needed;
    }

    /** Le voci DT_NEEDED di una libreria ELF a 64 bit little-endian (x86_64 e aarch64). */
    private static List<String> needed(byte[] elf) {
        ByteBuffer file = ByteBuffer.wrap(elf).order(ByteOrder.LITTLE_ENDIAN);
        int sections = (int) file.getLong(0x28);
        int sectionSize = file.getShort(0x3A);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < file.getShort(0x3C); i++) {
            int section = sections + i * sectionSize;
            if (file.getInt(section + 4) != 6) { // SHT_DYNAMIC
                continue;
            }
            // sh_link è la sezione delle stringhe dei nomi.
            int strings = (int) file.getLong(sections + file.getInt(section + 0x28) * sectionSize + 0x18);
            for (int at = (int) file.getLong(section + 0x18); file.getLong(at) != 0; at += 16) {
                if (file.getLong(at) == 1) { // DT_NEEDED
                    int start = strings + (int) file.getLong(at + 8);
                    int end = start;
                    while (elf[end] != 0) {
                        end++;
                    }
                    names.add(new String(elf, start, end - start, StandardCharsets.UTF_8));
                }
            }
        }
        return names;
    }
}

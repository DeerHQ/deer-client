package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Ogni componente di altri che viaggia nei pacchetti porta il testo della sua licenza: nel suo jar, o in
 * src/packaging/licenses, che finisce nella cartella «legal» accanto ai jar.
 */
class LicenzeNeiPacchettiTest {
    private static final Path LICENSES = Path.of("src/packaging/licenses");
    /** Dove un jar tiene la licenza sua. Altrove può essere quella di una libreria che contiene. */
    private static final Pattern IN_JAR = Pattern.compile("(META-INF/(maven/[^/]+/[^/]+/)?)?LICENSE(\\.txt|\\.md)?");

    /** Artefatto e versione dei componenti nei pacchetti, da build.gradle.kts. */
    private final Map<String, String> shipped = shipped();
    /** Artefatto, poi versione e cartella: components.properties. */
    private final Map<String, String[]> collected = collected();

    @Test
    void ogni_componente_ha_il_testo_della_sua_licenza() throws IOException {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, String> component : shipped.entrySet()) {
            String[] text = collected.get(component.getKey());
            if (text == null ? !hasLicense(jar(component)) : !text[0].equals(component.getValue())) {
                missing.add(component.getKey() + " " + component.getValue());
            }
        }

        assertTrue(shipped.containsKey("richtextfx"), "Manca l'elenco dei componenti: " + shipped);
        assertEquals(List.of(), missing, "Copia il testo della licenza, a quella versione, in " + LICENSES
                + " e scrivilo in components.properties");
    }

    @Test
    void in_ogni_cartella_c_e_un_testo_e_nessuna_e_di_troppo() throws IOException {
        TreeSet<String> used = new TreeSet<>();
        for (String[] text : collected.values()) {
            used.add(text[1]);
            Path license = LICENSES.resolve(text[1]).resolve("LICENSE");
            assertTrue(Files.isRegularFile(license) && Files.size(license) > 0, "Manca " + license);
        }
        try (Stream<Path> folders = Files.list(LICENSES).filter(Files::isDirectory)) {
            assertEquals(used, new TreeSet<>(folders.map(f -> f.getFileName().toString()).toList()));
        }

        List<String> gone = collected.keySet().stream().filter(c -> !shipped.containsKey(c)).toList();
        assertEquals(List.of(), gone, "Non sono più nei pacchetti: togli le righe da components.properties");
    }

    @Test
    void gli_avvisi_nominano_ogni_cartella() throws IOException {
        String notices = Files.readString(Path.of("../THIRD-PARTY-NOTICES.md"));

        List<String> missing = collected.values().stream().map(t -> "`legal/" + t[1] + "`").distinct()
                .filter(folder -> !notices.contains(folder)).toList();
        assertEquals(List.of(), missing, "Da scrivere in THIRD-PARTY-NOTICES.md");
    }

    private static boolean hasLicense(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return file.stream().map(JarEntry::getName).anyMatch(n -> IN_JAR.matcher(n).matches());
        }
    }

    /** Il jar di un componente nel class path di questa prova, che contiene anche quelli del pacchetto. */
    private static Path jar(Map.Entry<String, String> component) {
        String name = component.getKey() + "-" + component.getValue();
        return Stream.of(System.getProperty("java.class.path").split(Pattern.quote(System.getProperty("path.separator"))))
                .map(Path::of).filter(p -> p.getFileName().toString().equals(name + ".jar")).findFirst()
                .orElseThrow(() -> new AssertionError("Manca nel class path: " + name));
    }

    private static Map<String, String> shipped() {
        Map<String, String> components = new TreeMap<>();
        for (String component : System.getProperty("test.shipped.components").split("\\|")) {
            String[] parts = component.split(":");
            components.put(parts[0], parts[1]);
        }
        return components;
    }

    private static Map<String, String[]> collected() {
        Properties table = new Properties();
        try (Reader in = Files.newBufferedReader(LICENSES.resolve("components.properties"))) {
            table.load(in);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        Map<String, String[]> texts = new TreeMap<>();
        table.forEach((artifact, value) -> texts.put((String) artifact, ((String) value).trim().split("\\s+")));
        return texts;
    }
}

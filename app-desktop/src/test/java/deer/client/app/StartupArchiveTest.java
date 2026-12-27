package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La preparazione dell'archivio CDS dell'avvio: la cartella, l'archivio vecchio, il file che non è un archivio. */
class StartupArchiveTest {
    private static final String SHARING = "mixed mode, sharing";
    private static final String NO_SHARING = "mixed mode";
    private static final String VM = "25.0.5+2";
    private static final byte[] CONTENT = {1, 2, 3};

    @TempDir
    Path dir;
    private Path archive;
    private Path jar;
    private String classPath;

    @BeforeEach
    void files() throws IOException {
        archive = dir.resolve("cache/deer-client/deer-client.jsa");
        jar = Files.writeString(dir.resolve("app.jar"), "classi");
        classPath = jar.toString();
    }

    private void prepare(String vmInfo, String vmVersion) {
        StartupArchive.prepare(archive.toString(), vmInfo, vmVersion, classPath, true);
    }

    /** Un avvio senza finestra: la CLI o il lanciatore MCP. */
    private void prepareHeadless() {
        StartupArchive.prepare(archive.toString(), SHARING, VM, classPath, false);
    }

    /** Il primo avvio prepara, la JVM uscendo scrive l'archivio. */
    private void firstRun() throws IOException {
        prepare(SHARING, VM);
        Files.write(archive, CONTENT);
    }

    @Test
    void creaLaCartellaDellArchivio() {
        prepare(SHARING, VM);

        assertTrue(Files.isDirectory(archive.getParent()));
        assertFalse(Files.exists(archive));
    }

    @Test
    void lasciaLArchivioScrittoPerGliStessiJar() throws IOException {
        firstRun();

        prepare(SHARING, VM);

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }

    @Test
    void toglieLArchivioSeUnJarHaUnAltraOra() throws IOException {
        firstRun();
        Files.setLastModifiedTime(jar, FileTime.fromMillis(Files.getLastModifiedTime(jar).toMillis() + 60_000));

        prepare(SHARING, VM);

        assertFalse(Files.exists(archive));
    }

    @Test
    void toglieLArchivioSeUnJarHaUnAltraDimensione() throws IOException {
        firstRun();
        FileTime time = Files.getLastModifiedTime(jar);
        Files.writeString(jar, "altre classi");
        Files.setLastModifiedTime(jar, time);

        prepare(SHARING, VM);

        assertFalse(Files.exists(archive));
    }

    @Test
    void toglieLArchivioDiUnAltraJvm() throws IOException {
        firstRun();

        prepare(SHARING, "26+35");

        assertFalse(Files.exists(archive));
    }

    @Test
    void dopoAverToltoLArchivioVecchioQuelloNuovoResta() throws IOException {
        firstRun();
        Files.setLastModifiedTime(jar, FileTime.fromMillis(Files.getLastModifiedTime(jar).toMillis() + 60_000));
        prepare(SHARING, VM);
        // L'avvio dopo: l'archivio manca, la JVM lo scrive uscendo.
        prepare(SHARING, VM);
        Files.write(archive, CONTENT);

        prepare(SHARING, VM);

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }

    @Test
    void toglieUnArchivioDiCuiNonSaPerQualiJar() throws IOException {
        Files.createDirectories(archive.getParent());
        Files.write(archive, CONTENT);

        prepare(SHARING, VM);

        assertFalse(Files.exists(archive));
    }

    @Test
    void toglieIlFileCheHaSpentoLeClassiCondivise() throws IOException {
        firstRun();
        Files.write(archive, new byte[0]);

        prepare(NO_SHARING, VM);

        assertFalse(Files.exists(archive));
    }

    @Test
    void ignoraUnPercorsoConLaVariabileNonEspansa() {
        // Il launcher lascia «$HOME/...» com'è se HOME non è definita: non si crea nulla.
        StartupArchive.prepare("$HOME/.cache/deer-client/deer-client.jsa", SHARING, VM, classPath, true);

        assertFalse(Files.exists(Path.of("$HOME")));
    }

    @Test
    void senzaProprietaNonFaNulla() {
        StartupArchive.prepare(null, SHARING, VM, classPath, true);
        StartupArchive.prepare(" ", NO_SHARING, VM, classPath, true);

        assertFalse(Files.exists(archive.getParent()));
    }

    @Test
    void unaCartellaCheNonSiPuoCreareNonFerma() throws IOException {
        Path file = Files.writeString(dir.resolve("occupato"), "x");

        StartupArchive.prepare(file.resolve("sotto/deer-client.jsa").toString(), SHARING, VM, classPath, true);

        assertTrue(Files.isRegularFile(file));
    }

    @Test
    void laCliTieneLArchivioDellaFinestra() throws IOException {
        firstRun();

        prepareHeadless();

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }

    @Test
    void laCliTieneIlProprioArchivio() throws IOException {
        prepareHeadless();
        Files.write(archive, CONTENT);

        prepareHeadless();

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }

    @Test
    void laFinestraToglieLArchivioScrittoDallaCli() throws IOException {
        prepareHeadless();
        Files.write(archive, CONTENT);

        prepare(SHARING, VM);

        assertFalse(Files.exists(archive));
    }

    @Test
    void dopoLArchivioDellaCliQuelloDellaFinestraResta() throws IOException {
        prepareHeadless();
        Files.write(archive, CONTENT);
        prepare(SHARING, VM);
        // L'avvio dopo: l'archivio manca, la JVM lo scrive uscendo dalla finestra.
        prepare(SHARING, VM);
        Files.write(archive, CONTENT);

        prepare(SHARING, VM);
        prepareHeadless();

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }

    @Test
    void laCliToglieLArchivioPerAltriJar() throws IOException {
        firstRun();
        Files.setLastModifiedTime(jar, FileTime.fromMillis(Files.getLastModifiedTime(jar).toMillis() + 60_000));

        prepareHeadless();

        assertFalse(Files.exists(archive));
    }

    @Test
    void unArchivioScrittoPrimaDellaRigaDelModoValeComeDellaFinestra() throws IOException {
        // Il file accanto all'archivio delle versioni precedenti: solo la JVM e i jar.
        Files.createDirectories(archive.getParent());
        Files.write(archive, CONTENT);
        Files.writeString(archive.resolveSibling(archive.getFileName() + StartupArchive.STAMP_SUFFIX),
                StartupArchive.identity(VM, classPath));

        prepare(SHARING, VM);

        assertArrayEquals(CONTENT, Files.readAllBytes(archive));
    }
}

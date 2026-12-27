package deer.client.app.filerule;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.filerule.FileRule.Access;
import deer.client.core.PrivateFiles;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.channels.AsynchronousFileChannel;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La regola del thread JavaFX, con l'agente vero e un thread sorvegliato di prova. */
class FileRuleTest {
    private static final String WATCHED = "thread-sorvegliato-di-prova";
    private static final String FAKE = "deer.client.app.filerule.FileRuleTest$Fake#";

    private static final String PACKAGE = "deer.client.app.filerule.";
    private static final Set<Class<?>> FAKES =
            Set.of(Fake.class, FakeStore.class, FakeWindow.class, OtherFakeWindow.class);

    @TempDir
    Path dir;

    /** Le classi finte, con quelle anonime e locali che contengono. */
    private static boolean isFake(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
            if (FAKES.contains(c)) {
                return true;
            }
        }
        return false;
    }

    /** Fa la parte del codice dell'app. */
    private static final class Fake {
        static void exists(Path file) {
            Files.exists(file);
        }

        /** Fa la parte di {@code AppContext#close}. */
        static void close(Path file) {
            Files.exists(file);
        }

        static void inLambda(Path file) {
            Runnable r = () -> Files.exists(file);
            r.run();
        }

        static void relayed(Path file) {
            FakeWindow.relay(() -> Files.exists(file));
        }

        static void twoLevels(Path file) {
            exists(file);
        }

        /** Una finestra annidata in una classe che non nomina tipi di finestra. */
        private static final class Inner {
            static javafx.scene.Node content;

            static void go(Path file) {
                Files.exists(file);
            }
        }

        static void nestedWindow(Path file) {
            Inner.go(file);
        }

        static void oldApi(File file) throws IOException {
            file.exists();
            try (var in = new FileInputStream(file)) {
                in.read();
            }
        }

        static void force(Path file) throws IOException {
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
        }

        static void openings(Path file) throws Exception {
            try (var out = new FileOutputStream(file.toFile(), true)) {
                out.flush();
            }
            new RandomAccessFile(file.toFile(), "r").close();
            file.toRealPath();
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.lock().release();
                channel.truncate(0);
            }
            AsynchronousFileChannel.open(file).close();
        }

        static void anonymous(Path file) {
            new Runnable() {
                @Override
                public void run() {
                    Files.exists(file);
                }
            }.run();
        }

        static void local(Path file) {
            class Local {
                void check() {
                    Files.exists(file);
                }
            }
            new Local().check();
        }

        static void oldExists(File file) {
            file.exists();
        }

        static void resource(ClassLoader loader) {
            loader.getResource("risorsa");
        }

        static void loads() throws ClassNotFoundException {
            Class.forName("deer.client.app.filerule.NotLoadedYet", true, Fake.class.getClassLoader());
            Fake.class.getResource("/file-sul-thread-grafico.txt");
        }
    }

    private interface Step {
        void run() throws Exception;
    }

    /** Esegue {@code step} su un thread con il nome dato e restituisce ciò che la regola ha visto. */
    private static List<Access> watch(String threadName, Step step) throws InterruptedException {
        return watch(threadName, step, c -> false);
    }

    private static List<Access> watch(String threadName, Step step, Predicate<Class<?>> relay)
            throws InterruptedException {
        // Le prove qui sotto fanno partire il codice finto come farebbe l'app: nessuna classe è «la prova».
        return watch(threadName, step, relay, c -> false);
    }

    private static List<Access> watch(String threadName, Step step, Predicate<Class<?>> relay,
            Predicate<Class<?>> driver) throws InterruptedException {
        FileRule rule = new FileRule(WATCHED, c -> isFake(c) || FileRule.isProduction(c), relay, driver,
                Set.of(FAKE + "close"));
        Throwable[] failure = {null};
        rule.install();
        try {
            Thread thread = new Thread(() -> {
                try {
                    step.run();
                } catch (Exception e) {
                    failure[0] = e;
                }
            }, threadName);
            thread.start();
            thread.join();
        } finally {
            rule.remove();
        }
        if (failure[0] != null) {
            throw new AssertionError(failure[0]);
        }
        return rule.found();
    }

    @Test
    void unAccessoDalThreadSorvegliatoSiSegnalaUnaVoltaSola() throws Exception {
        Path file = dir.resolve("a");
        List<Access> found = watch(WATCHED, () -> {
            Fake.exists(file);
            Fake.exists(file);
        });
        assertEquals(List.of(new Access("Files.exists", FAKE + "exists")), found);
        assertEquals(found, FileRule.unknown(found, Set.of()), "un punto non in elenco fa fallire la prova");
    }

    @Test
    void unAccessoInSottofondoNonSiSegnala() throws Exception {
        assertEquals(List.of(), watch("sottofondo", () -> Fake.exists(dir.resolve("a"))));
    }

    @Test
    void unPuntoInElencoNonFaFallire() throws Exception {
        List<Access> found = watch(WATCHED, () -> Fake.inLambda(dir.resolve("a")));
        var known = FileRule.parse(List.of("# commento", "", "Files.exists " + FAKE + "inLambda #12"));
        assertEquals(List.of(), FileRule.unknown(found, known.keySet()));
    }

    @Test
    void vedeAncheJavaIoELeScrittureForzate() throws Exception {
        Path file = Files.writeString(dir.resolve("a"), "x");
        List<Access> found = watch(WATCHED, () -> {
            Fake.oldApi(file.toFile());
            Fake.force(file);
        });
        assertTrue(found.containsAll(List.of(new Access("File.exists", FAKE + "oldApi"),
                new Access("FileInputStream.new", FAKE + "oldApi"), new Access("FileChannel.open", FAKE + "force"),
                new Access("FileChannel.force", FAKE + "force"))), found.toString());
    }

    @Test
    void vedeLeAltreAperture() throws Exception {
        Path file = Files.writeString(dir.resolve("a"), "x");
        List<String> found = watch(WATCHED, () -> Fake.openings(file)).stream().map(Access::operation).toList();
        assertTrue(found.containsAll(List.of("FileOutputStream.new", "RandomAccessFile.new", "Path.toRealPath",
                "FileChannel.lock", "FileChannel.truncate", "AsynchronousFileChannel.open")), found.toString());
    }

    @Test
    void unaClasseOUnaRisorsaCaricataNonConta() throws Exception {
        assertEquals(List.of(), watch(WATCHED, Fake::loads));
    }

    /** La cartella non è nel class path: vale solo l'esclusione di chi carica. */
    @Test
    void ciòCheLeggeUnClassLoaderNonConta() throws Exception {
        Files.writeString(dir.resolve("risorsa"), "x");
        try (var loader = new URLClassLoader(new URL[] {dir.toUri().toURL()}, null)) {
            assertEquals(List.of(), watch(WATCHED, () -> Fake.resource(loader)));
        }
    }

    /** Senza class loader di mezzo: vale solo l'esclusione dei file del JDK. */
    @Test
    void unFileDelJdkNonConta() throws Exception {
        Path release = Path.of(System.getProperty("java.home"), "release");
        assertEquals(List.of(), watch(WATCHED, () -> Fake.exists(release)));
    }

    /** Il punto è la finestra: con una in elenco, l'altra che usa lo stesso servizio fa fallire. */
    @Test
    void dueFinestreSulloStessoServizioSonoDuePunti() throws Exception {
        Path file = dir.resolve("a.json");
        List<Access> found = watch(WATCHED, () -> {
            FakeWindow.open(file);
            OtherFakeWindow.open(file);
        });
        Access first = new Access("Files.exists", PACKAGE + "FakeWindow#open");
        Access second = new Access("Files.exists", PACKAGE + "OtherFakeWindow#open");
        assertEquals(List.of(first, second), found);
        assertEquals(List.of(second), FileRule.unknown(found, Set.of(first)));
    }

    @Test
    void unaClasseAnonimaOLocaleValeIlMetodoCheLaContiene() throws Exception {
        List<Access> found = watch(WATCHED, () -> {
            Fake.anonymous(dir.resolve("a"));
            Fake.local(dir.resolve("a"));
        });
        assertEquals(List.of(new Access("Files.exists", FAKE + "anonymous"),
                new Access("Files.exists", FAKE + "local")), found);
    }

    @Test
    void unaCallbackPortataDaUnAltroValeChiLHaScritta() throws Exception {
        assertEquals(List.of(new Access("Files.exists", FAKE + "relayed")),
                watch(WATCHED, () -> Fake.relayed(dir.resolve("a")), c -> c == FakeWindow.class));
    }

    @Test
    void unaFinestraAnnidataEUnaFinestra() throws Exception {
        assertEquals(List.of(new Access("Files.exists", FAKE.replace("#", "$Inner#go"))),
                watch(WATCHED, () -> Fake.nestedWindow(dir.resolve("a"))));
    }

    @Test
    void senzaFinestraValeIlMetodoPiùInAlto() throws Exception {
        assertEquals(List.of(new Access("Files.exists", FAKE + "twoLevels")),
                watch(WATCHED, () -> Fake.twoLevels(dir.resolve("a"))));
    }

    @Test
    void gliAccessiDellaProvaNonSonoDellApp() throws Exception {
        assertEquals(List.of(), watch(WATCHED, () -> Files.exists(dir.resolve("a"))));
    }

    /** Come {@link #watch(String, Step)}, con questa classe nella parte di chi pilota la prova. */
    private static List<Access> watchDriven(Step step) throws InterruptedException {
        return watch(WATCHED, step, c -> false, c -> c == FileRuleTest.class);
    }

    /** La prova chiama da sé un servizio, per prepararsi o per controllare: l'accesso è suo. */
    @Test
    void unServizioChiamatoDirettamenteDallaProvaNonConta() throws Exception {
        assertEquals(List.of(), watchDriven(() -> {
            PrivateFiles.ensureDirectory(dir.resolve("b"));
            FakeStore.load(dir.resolve("a.json"));
        }));
    }

    /** La chiusura dell'app la prova la chiama da sé, ma l'app vera la fa dal thread JavaFX. */
    @Test
    void unMetodoCheLAppFaDalThreadJavaFxContaAncheSeLoChiamaLaProva() throws Exception {
        assertEquals(List.of(new Access("Files.exists", FAKE + "close")),
                watchDriven(() -> Fake.close(dir.resolve("a"))));
    }

    @Test
    void iMetodiCheLAppFaDalThreadJavaFxEsistono() throws Exception {
        assertTrue(FileRule.APP_CALLS.contains("deer.client.app.AppContext#close"));
        for (String point : FileRule.APP_CALLS) {
            String[] parts = point.split("#");
            Class<?> type = Class.forName(parts[0], false, getClass().getClassLoader());
            assertTrue(Arrays.stream(type.getDeclaredMethods()).anyMatch(m -> m.getName().equals(parts[1])), point);
        }
    }

    @Test
    void unaFinestraChiamataDallaProvaConta() throws Exception {
        assertEquals(List.of(new Access("Files.exists", PACKAGE + "FakeWindow#open")),
                watchDriven(() -> FakeWindow.open(dir.resolve("a.json"))));
    }

    /** Come un pulsante premuto dalla prova: tra la prova e il metodo c'è chi esegue il gestore. */
    @Test
    void unMetodoDellAppEseguitoDalJdkConta() throws Exception {
        Path file = dir.resolve("a.json");
        List<Access> found = watchDriven(() -> Stream.of(file).forEach(FakeStore::load));
        assertEquals(List.of(new Access("Files.exists", PACKAGE + "FakeStore#load")), found);
    }

    /** JavaFX prova a leggere come nome di file l'URL di un'immagine dentro un jar. */
    @Test
    void lUrlDiUnaRisorsaInUnJarNonConta() throws Exception {
        assertEquals(List.of(), watch(WATCHED, () -> Fake.oldExists(new File("jar:file:/a.jar!/b.png"))));
    }

    @Test
    void unaRigaPuòAverePiùOperazioni() {
        var known = FileRule.parse(List.of("Files.exists,Files.move " + FAKE + "exists #12"));
        assertEquals(Set.of(new Access("Files.exists", FAKE + "exists"), new Access("Files.move", FAKE + "exists")),
                known.keySet());
        assertThrows(IllegalArgumentException.class,
                () -> FileRule.parse(List.of("Files.exists,Files.exists " + FAKE + "exists #12")));
        assertThrows(IllegalArgumentException.class,
                () -> FileRule.parse(List.of("Files.exists, " + FAKE + "exists #12")));
    }

    @Test
    void unaVoceSuperataSiDiceSoloQuandoCiSonoTuttiIModi() {
        Access seen = new Access("Files.exists", FAKE + "exists");
        Access gone = new Access("Files.delete", FAKE + "exists");
        Set<Access> known = Set.of(seen, gone);
        for (String mode : FileRule.CI_MODES.subList(1, FileRule.CI_MODES.size())) {
            assertEquals(List.of(), FileRule.reportStale(dir, mode, List.of(), known));
        }
        assertEquals(List.of(gone), FileRule.reportStale(dir, FileRule.CI_MODES.getFirst(), List.of(seen), known));
    }

    @Test
    void unaRigaSenzaIssueNonVale() {
        assertThrows(IllegalArgumentException.class,
                () -> FileRule.parse(List.of("Files.exists deer.client.app.X#y")));
    }

    /** Una classe o un metodo tolti o rinominati si vedono qui, senza aprire finestre. */
    @Test
    void ogniVoceDellElencoNominaUnMetodoCheEsiste() {
        for (Access access : FileRule.known().keySet()) {
            String[] point = access.point().split("#");
            assertDoesNotThrow(() -> {
                Class<?> type = Class.forName(point[0], false, getClass().getClassLoader());
                assertTrue(point[1].startsWith("<")
                        || Arrays.stream(type.getDeclaredMethods()).anyMatch(m -> m.getName().equals(point[1])),
                        "voce superata, da togliere dall'elenco: " + access);
            }, "voce superata, da togliere dall'elenco: " + access);
        }
    }
}

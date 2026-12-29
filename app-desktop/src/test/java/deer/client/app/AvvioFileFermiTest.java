package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.ai.mcp.McpService;
import deer.client.app.ai.mcp.McpServiceAvvio;
import deer.client.app.ai.mcp.McpSettings;
import deer.client.app.automation.Automation;
import deer.client.app.automation.TraceSupport;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.objects.ConnectionFilter;
import deer.client.app.objects.NavigatorStore;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.Presentation;
import deer.client.app.readonly.ReadOnlySwitch;
import deer.client.app.save.WriteBehind;
import deer.client.app.shell.ShellSettings;
import deer.client.core.Explanation;
import deer.client.core.JsonFileStore;
import deer.client.core.ReadOnlyMode;
import deer.client.db.SqlComment;
import deer.client.platform.common.DirectoryResolver;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * I file che la finestra principale vuole all'avvio, fermi: una pipe
 * con nome che non risponde finché la prova non ci scrive. La preparazione
 * prima della finestra, che gira fuori dal thread JavaFX, la aspetta, e quando
 * è finita ciò che il file dice vale già. Che poi {@code MainWindowExtras.init},
 * sul thread JavaFX, non rilegga preferenze, mascheramento, legami delle note e
 * sola lettura si controlla chiamandolo con quei file fermi; per i filtri lo si
 * controlla su chi li apre. La pulizia dei risultati salvati non si ferma con
 * una pipe (non apre nessun file): si ferma l'esecutore di sottofondo.
 */
class AvvioFileFermiTest {
    private static final Duration LIMIT = Duration.ofSeconds(30);

    @TempDir
    Path dir;

    private String home;
    private Path config;
    private Path data;
    private AppContext app;

    @BeforeEach
    void cartella() throws IOException {
        home = System.getProperty(DirectoryResolver.HOME_PROPERTY);
        System.setProperty(DirectoryResolver.HOME_PROPERTY, dir.resolve("home").toString());
        var dirs = DirectoryResolver.resolve();
        config = Files.createDirectories(dirs.config());
        data = Files.createDirectories(dirs.data());
    }

    @AfterEach
    void ripristina() {
        Automation.stop();
        if (app != null) {
            app.close();
        }
        ReadOnlyMode.reset();
        Presentation.setSecrets(null);
        Masking.init(dir.resolve("vuota"));
        ObjectNotes.init(dir.resolve("vuota"));
        // La preparazione sceglie la lingua del sistema: le altre prove si aspettano l'italiano.
        I18n.init("it");
        SqlComment.setWords(Explanation::message);
        if (home == null) {
            System.clearProperty(DirectoryResolver.HOME_PROPERTY);
        } else {
            System.setProperty(DirectoryResolver.HOME_PROPERTY, home);
        }
    }

    @Test
    void salvareLaGeometriaConservaLePreferenzeRecuperabiliDaUnFileTroncato() throws Exception {
        Path file = config.resolve("settings.json");
        String partial = "{\"theme\":\"dark\",\"language\":\"it\",\"pageSize\":535,\"editor\":{";
        Files.writeString(file, partial);
        app = new AppContext();
        app.updateSettings(app.settings().withWindow(1100, 900, false, 0.3));

        assertTrue(app.writes().drain(LIMIT));
        assertEquals(1100, new JsonFileStore<>(file, Settings.class).read().orElseThrow().width());
        try (var files = Files.list(config)) {
            var backups = files.filter(path -> path.getFileName().toString().endsWith(".recovery.json")).toList();
            assertEquals(1, backups.size());
            assertEquals(partial, Files.readString(backups.getFirst()));
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void lePreferenzeDellaFinestraValgonoPrimaDellaFinestra() throws Exception {
        Path file = config.resolve("shell.json");
        WriteBehind writes = new WriteBehind();
        new ShellSettings(file, writes).update(p -> p.withWorkspace("lavoro"));
        assertTrue(writes.drain(LIMIT));
        preparaConFileFermo(file);
        senzaRileggere(file, () -> assertEquals("lavoro", ShellSettings.open(config, app.writes()).get().workspace()));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void ilMascheramentoValePrimaDellaFinestra() throws Exception {
        Masking.init(data);
        Masking.setPatterns("c1", List.of("iban"));
        Masking.init(dir.resolve("vuota"));
        preparaConFileFermo(data.resolve("masking.json"));
        assertEquals(List.of("iban"), Masking.patterns("c1"));
    }

    /**
     * {@code notes-projects.json} si legge solo se è un file normale, quindi non
     * si può fare di una pipe: si tiene fermo il lucchetto di chi lo legge.
     */
    @Test
    void iLegamiDelleNoteValgonoPrimaDellaFinestra() throws Exception {
        Path project = Files.createDirectories(dir.resolve("progetto"));
        ObjectNotes.init(config);
        ObjectNotes.linkProject(project, List.of("c1"));
        ObjectNotes.init(dir.resolve("vuota"));
        CompletableFuture<AppContext> ready;
        synchronized (ObjectNotes.class) {
            ready = prepara();
            aspetta(ready, "notes-projects.json");
        }
        app = ready.get(LIMIT.toSeconds(), TimeUnit.SECONDS);
        assertEquals(project.toAbsolutePath().normalize(), ObjectNotes.project("c1").orElseThrow());
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void laSolaLetturaValePrimaDellaFinestra() throws Exception {
        ReadOnlyMode.open(config);
        ReadOnlyMode.set(true);
        ReadOnlyMode.reset();
        Path file = config.resolve(ReadOnlyMode.FILE);
        preparaConFileFermo(file);
        assertTrue(ReadOnlyMode.isOn());
        senzaRileggere(file, () -> ReadOnlySwitch.preload(config, app.writes()));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void iFiltriDelNavigatorValgonoPrimaDellaFinestra() throws Exception {
        ConnectionFilter filter = new ConnectionFilter("vend*", "", "", "");
        Path file = config.resolve(NavigatorStore.FILE_NAME);
        new NavigatorStore(file).setFilter("c1", filter);
        preparaConFileFermo(file);
        senzaRileggere(file, () -> assertEquals(filter, NavigatorStore.open(config).filter("c1")));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void laTracciaValePrimaDellaPrimaConnessione() throws Exception {
        new TraceSupport(config, data).setEnabled("c1", true);
        preparaConFileFermo(config.resolve("jdbc-trace.json"));
        assertTrue(Automation.current().orElseThrow().trace().isEnabled("c1"));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void leScelteDelServerMcpNonSiRileggonoPerAccenderlo() throws Exception {
        Path file = config.resolve("ai-mcp.json");
        Files.writeString(file, "{\"enabled\":false,\"port\":4711,\"alwaysAllow\":[]}");
        preparaConFileFermo(file);
        assertEquals(4711, McpSettings.load(app).port());
        senzaRileggere(file, () -> {
            McpService.startIfEnabled(app);
            McpService.of(app).settled().join();
        });
    }

    @Test
    void chiudereNonAspettaIlTokenDelServerMcp() throws Exception {
        app = DeerClientApp.prepare();
        McpServiceAvvio.chiudeSenzaAspettareIlToken(app, LIMIT);
    }

    @Test
    void ilServerMcpLeggeIlTokenUnaVolta() throws Exception {
        app = DeerClientApp.prepare();
        McpServiceAvvio.siAccendeConUnaLetturaDelToken(app, LIMIT);
    }

    @Test
    void ilServerMcpNonRestaAccesoSenzaIlSuoFile() throws Exception {
        app = DeerClientApp.prepare();
        McpServiceAvvio.senzaIlFileNonSiAccende(app, LIMIT);
    }

    /**
     * Sul thread di chi chiama, una lettura di {@code shell.json} o di
     * {@code masking.json} resterebbe sulla pipe, una di
     * {@code notes-projects.json} sul lucchetto tenuto dalla prova: in tutti e
     * tre i casi {@code init} non tornerebbe entro il limite. Lo stesso per la
     * sola lettura, se {@code ReadOnlySwitch.install} rileggesse il suo file.
     */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void initNonRileggeIFileLettiPrimaDellaFinestra() throws Exception {
        app = DeerClientApp.prepare();
        Path[] files = {config.resolve(ShellSettings.FILE_NAME), data.resolve("masking.json"),
                config.resolve(ReadOnlyMode.FILE)};
        for (Path file : files) {
            pipe(file);
        }
        try {
            synchronized (ObjectNotes.class) {
                assertTimeoutPreemptively(LIMIT, () -> MainWindowExtras.init(app));
            }
        } finally {
            sblocca(files);
        }
    }

    /**
     * L'applicazione non è passata da {@code preload}: la pulizia la chiede
     * {@code init}. Fatta sul thread di chi chiama, al ritorno di {@code init} il
     * risultato vecchio non ci sarebbe più.
     */
    @Test
    void initMandaInSottofondoLaPuliziaDeiRisultatiSalvati() throws Exception {
        Path old = Files.createDirectories(data.resolve("results")).resolve("vecchio.json");
        Files.writeString(old, "{}");
        Files.setLastModifiedTime(old, FileTime.fromMillis(0));
        app = new AppContext();
        ExecutorService real = app.background();
        Held held = new Held();
        sottofondo(app, held);
        try {
            assertTimeoutPreemptively(LIMIT, () -> MainWindowExtras.init(app));
            assertTrue(Files.exists(old), "init non aspetta la pulizia");
            held.release();
            assertFalse(Files.exists(old), "sbloccato il sottofondo, il risultato vecchio si toglie");
        } finally {
            sottofondo(app, real);
        }
    }

    /** Solo per la prova, senza un aggancio nell'applicazione. */
    private static void sottofondo(AppContext app, ExecutorService executor) throws ReflectiveOperationException {
        var field = AppContext.class.getDeclaredField("background");
        field.setAccessible(true);
        field.set(app, executor);
    }

    /** Un esecutore fermo: tiene i lavori finché la prova non li fa girare. */
    private static final class Held extends AbstractExecutorService {
        private final Queue<Runnable> waiting = new ConcurrentLinkedQueue<>();

        @Override
        public void execute(Runnable task) {
            waiting.add(task);
        }

        void release() {
            for (Runnable task = waiting.poll(); task != null; task = waiting.poll()) {
                task.run();
            }
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long time, TimeUnit unit) {
            return false;
        }
    }

    /** Ferma il file, prepara l'avvio su un altro thread, controlla che aspetti e poi risponde. */
    private void preparaConFileFermo(Path file) throws Exception {
        byte[] content = Files.readAllBytes(file);
        pipe(file);
        CompletableFuture<AppContext> ready = prepara();
        aspetta(ready, file.getFileName().toString());
        assertTimeoutPreemptively(LIMIT, () -> {
            Files.write(file, content);
        });
        app = ready.get(LIMIT.toSeconds(), TimeUnit.SECONDS);
    }

    private static CompletableFuture<AppContext> prepara() {
        CompletableFuture<AppContext> ready = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> {
            try {
                ready.complete(DeerClientApp.prepare());
            } catch (Throwable e) {
                ready.completeExceptionally(e);
            }
        });
        return ready;
    }

    private static void aspetta(CompletableFuture<AppContext> ready, String file) {
        assertThrows(TimeoutException.class, () -> ready.get(3, TimeUnit.SECONDS),
                "la finestra non può nascere senza " + file);
    }

    /** Il file torna fermo, senza nessuno che risponda: chi lo rileggesse non tornerebbe. */
    private static void senzaRileggere(Path file, Runnable use) throws Exception {
        pipe(file);
        try {
            assertTimeoutPreemptively(LIMIT, use::run);
        } finally {
            sblocca(file);
        }
    }

    /**
     * Una lettura rimasta su una pipe non si interrompe e tiene i lucchetti
     * statici che {@code @AfterEach} vuole: si risponde a chi aspetta e si
     * tolgono le pipe, così la prova fallisce invece di bloccare la JVM. Le
     * pipe si chiudono dopo averle tolte tutte: chi passa da una all'altra non
     * ne trova una ancora senza risposta.
     */
    private static void sblocca(Path... pipes) throws IOException {
        List<RandomAccessFile> open = new ArrayList<>();
        try {
            for (Path pipe : pipes) {
                // In lettura e scrittura l'apertura di una pipe non aspetta nessuno.
                RandomAccessFile both = new RandomAccessFile(pipe.toFile(), "rw");
                open.add(both);
                both.write("{}".getBytes(StandardCharsets.UTF_8));
            }
            for (Path pipe : pipes) {
                Files.delete(pipe);
            }
        } finally {
            for (RandomAccessFile both : open) {
                both.close();
            }
        }
    }

    private static void pipe(Path file) throws Exception {
        Files.deleteIfExists(file);
        assertEquals(0, new ProcessBuilder("mkfifo", file.toString()).inheritIO().start().waitFor());
    }
}

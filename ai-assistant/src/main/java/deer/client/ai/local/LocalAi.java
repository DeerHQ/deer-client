package deer.client.ai.local;

import deer.client.ai.AiProblem;
import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.ProcessRunner;
import deer.client.core.Secret;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Il modello che gira su questo computer: lo scarica con il suo motore
 * llama.cpp, controlla le impronte, avvia {@code llama-server} solo su
 * 127.0.0.1 con una chiave casuale (passata nell'ambiente del processo, mai
 * negli argomenti) e lo ferma alla chiusura. L'assistente lo usa come un
 * servizio compatibile con OpenAI (ADR 0029).
 *
 * <p>Nella cartella: {@code engine/<versione>/} per il motore,
 * {@code models/<modello>.gguf} per il modello. Un {@code llama-server} già
 * installato si può usare al posto del motore scaricato con la proprietà
 * {@value #SERVER_PROPERTY} o la variabile {@value #SERVER_VARIABLE}.
 */
public final class LocalAi implements AutoCloseable {
    /** La proprietà di sistema con il percorso di un {@code llama-server} da usare. */
    public static final String SERVER_PROPERTY = "deer.client.llamaServer";
    /** La variabile d'ambiente con il percorso di un {@code llama-server} da usare. */
    public static final String SERVER_VARIABLE = "DEER_CLIENT_LLAMA_SERVER";
    /** Il contesto del modello, in token: basta per lo schema scelto e la risposta. */
    static final int CONTEXT = 8192;
    private static final Duration START_TIMEOUT = Duration.ofMinutes(2);
    private static final String READY = ".ready";

    /** A che punto è il download. */
    public enum Step { ENGINE, MODEL, CHECK }

    /** Riceve l'avanzamento, da un thread qualsiasi. */
    @FunctionalInterface
    public interface Progress {
        void update(Step step, long done, long total);
    }

    /**
     * Che cosa c'è sul computer.
     *
     * @param supported vero se c'è un motore per questo sistema, scaricabile o indicato
     * @param engineReady vero se il motore c'è
     * @param modelReady vero se il modello c'è, completo
     * @param running vero se il server è acceso
     * @param externalServer il {@code llama-server} indicato dall'utente, se c'è
     * @param missingBytes quanti byte restano da scaricare
     */
    public record Status(boolean supported, boolean engineReady, boolean modelReady, boolean running,
            Optional<Path> externalServer, long missingBytes) {
        /** Vero se l'assistente lo può usare. */
        public boolean ready() {
            return engineReady && modelReady;
        }
    }

    /** Dove risponde il server acceso. */
    public record Endpoint(String baseUrl, String model) {}

    private static volatile LocalAi shared;

    private final Path directory;
    /** Il client dei download; se nessuno lo ha dato nasce alla prima richiesta, non all'avvio. */
    private HttpClient http;
    private final LocalModel model;
    private final Optional<LlamaEngine.Build> build;
    private final Optional<Path> externalServer;
    /** Si legge anche senza il lucchetto: chi lo tiene può aspettare minuti che il server risponda. */
    private volatile Process server;
    private Endpoint endpoint;
    private char[] key;
    private boolean modelChecked;
    private Thread shutdownHook;
    /** Un controllo del disco alla volta: l'ultimo cominciato è l'ultimo che si vede. */
    private final Object looking = new Object();
    private volatile Status known;

    /**
     * @param directory la cartella del motore e dei modelli
     * @param http il client dei download
     * @param model il modello
     * @param build l'archivio del motore per questo sistema, se c'è
     * @param externalServer un {@code llama-server} da usare al posto di quello scaricato
     */
    public LocalAi(Path directory, HttpClient http, LocalModel model, Optional<LlamaEngine.Build> build,
            Optional<Path> externalServer) {
        this.directory = directory;
        this.http = http;
        this.model = model;
        this.build = build;
        this.externalServer = externalServer;
    }

    private synchronized HttpClient http() {
        if (http == null) {
            http = Download.client();
        }
        return http;
    }

    /** Prepara il modello di Deer Client in questa cartella, per tutta l'applicazione. */
    public static synchronized void configure(Path directory) {
        if (shared != null) {
            shared.close();
        }
        shared = new LocalAi(directory, null, LocalModel.DEER_AI_SQL_1, LlamaEngine.current(), configuredServer());
    }

    /** Per le prove: un altro modello, con il suo motore, al posto di quello dell'applicazione. */
    public static synchronized void configure(LocalAi local) {
        if (shared != null) {
            shared.close();
        }
        shared = local;
    }

    /** Il modello dell'applicazione; vuoto se {@link #configure} non è stato chiamato. */
    public static Optional<LocalAi> shared() {
        return Optional.ofNullable(shared);
    }

    /** Il {@code llama-server} indicato con la proprietà o la variabile, se c'è. */
    static Optional<Path> configuredServer() {
        String value = System.getProperty(SERVER_PROPERTY);
        if (value == null || value.isBlank()) {
            value = System.getenv(SERVER_VARIABLE);
        }
        return value == null || value.isBlank() ? Optional.empty() : Optional.of(Path.of(value.strip()));
    }

    /** Il modello. */
    public LocalModel model() {
        return model;
    }

    /** L'archivio del motore per questo sistema, se llama.cpp ne pubblica uno. */
    public Optional<LlamaEngine.Build> build() {
        return build;
    }

    /** Il file del modello. */
    public Path modelFile() {
        return directory.resolve("models").resolve(model.fileName());
    }

    private Path engineDirectory() {
        return directory.resolve("engine").resolve(LlamaEngine.VERSION);
    }

    /**
     * Che cosa c'è e che cosa manca, guardando sul disco: non sul thread
     * dell'interfaccia. Non aspetta un server che si sta accendendo.
     */
    public Status status() {
        synchronized (looking) {
            boolean engine = executable().isPresent();
            boolean modelReady = modelPresent();
            // Con un llama-server indicato dall'utente il motore non si scarica: se manca, lo dice lo stato.
            long missing = (modelReady ? 0 : model.size())
                    + (engine || build.isEmpty() || externalServer.isPresent() ? 0 : build.get().size());
            Process s = server;
            Status now = new Status(externalServer.isPresent() || build.isPresent(), engine, modelReady,
                    s != null && s.isAlive(), externalServer, missing);
            known = now;
            return now;
        }
    }

    /**
     * L'ultimo {@link #status} visto, senza toccare il disco; vuoto se nessuno
     * ha ancora guardato. Un download, una cancellazione o un avvio non riuscito
     * lo aggiornano.
     */
    public Optional<Status> known() {
        return Optional.ofNullable(known);
    }

    private boolean modelPresent() {
        Path file = modelFile();
        try {
            return Files.isRegularFile(file) && Files.size(file) == model.size()
                    && Files.isRegularFile(marker(file))
                    && Files.readString(marker(file)).strip().equals(model.sha256());
        } catch (IOException e) {
            return false;
        }
    }

    private static Path marker(Path file) {
        return file.resolveSibling(file.getFileName() + READY);
    }

    /** Il {@code llama-server} da avviare: quello indicato o quello scaricato. */
    Optional<Path> executable() {
        if (externalServer.isPresent()) {
            return externalServer.filter(Files::isRegularFile);
        }
        if (build.isEmpty() || !Files.isRegularFile(engineDirectory().resolve(READY))) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.walk(engineDirectory(), 4)) {
            return files.filter(p -> p.getFileName().toString().equals(build.get().executable()))
                    .filter(Files::isRegularFile).findFirst();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * Scarica quello che manca: il motore e il modello. Ogni file arriva in un
     * {@code .part}, si controlla e solo allora prende il suo posto.
     *
     * @throws java.util.concurrent.CancellationException se {@code cancelled} diventa vero
     */
    public void install(Progress progress, BooleanSupplier cancelled) throws IOException, InterruptedException {
        Status status = status();
        if (!status.supported()) {
            throw new ExplainedIOException(Explanation.of(AiProblem.NO_ENGINE_FOR_SYSTEM));
        }
        long total = status.missingBytes();
        AtomicLong done = new AtomicLong();
        if (externalServer.isPresent() && !status.engineReady()) {
            throw new ExplainedIOException(Explanation.of(AiProblem.SERVER_NOT_FOUND, externalServer.get()));
        }
        try {
            if (!status.engineReady()) {
                installEngine(build.orElseThrow(), n -> progress.update(Step.ENGINE, done.addAndGet(n), total),
                        cancelled);
            }
            if (!status.modelReady()) {
                installModel(n -> progress.update(Step.MODEL, done.addAndGet(n), total), cancelled);
            }
        } finally {
            status();
        }
        progress.update(Step.CHECK, total, total);
    }

    private void installEngine(LlamaEngine.Build b, java.util.function.LongConsumer progress, BooleanSupplier cancelled)
            throws IOException, InterruptedException {
        Path target = engineDirectory();
        Files.createDirectories(target.getParent());
        Path archive = target.resolveSibling(LlamaEngine.VERSION + (b.zip() ? ".zip" : ".tar.gz") + ".part");
        Path unpacked = target.resolveSibling(LlamaEngine.VERSION + ".unpack");
        try {
            try (OutputStream out = Files.newOutputStream(archive)) {
                Download.into(http(), b.uri(), b.size(), b.sha256(), out, null, progress, cancelled);
            }
            deleteTree(unpacked);
            Files.createDirectories(unpacked);
            if (b.zip()) {
                unzip(archive, unpacked);
            } else {
                untar(archive, unpacked);
            }
            Files.writeString(unpacked.resolve(READY), b.sha256());
            deleteTree(target);
            Files.move(unpacked, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(archive);
            deleteTree(unpacked);
        }
    }

    private void installModel(java.util.function.LongConsumer progress, BooleanSupplier cancelled)
            throws IOException, InterruptedException {
        Path target = modelFile();
        Files.createDirectories(target.getParent());
        Files.deleteIfExists(marker(target));
        Path part = target.resolveSibling(target.getFileName() + ".part");
        MessageDigest whole = Download.sha256();
        try {
            try (OutputStream out = Files.newOutputStream(part)) {
                for (LocalModel.Part p : model.parts()) {
                    Download.into(http(), p.uri(), p.size(), p.sha256(), out, whole, progress, cancelled);
                }
            }
            if (!Download.hex(whole).equals(model.sha256())) {
                throw new ExplainedIOException(Explanation.of(AiProblem.WRONG_MODEL_SHA256));
            }
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            Files.writeString(marker(target), model.sha256());
            synchronized (this) {
                modelChecked = true;
            }
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static void untar(Path archive, Path into) throws IOException {
        // tar c'è su macOS e Linux, gli unici sistemi con archivi tar.gz; rifiuta da solo i percorsi con «..».
        ProcessRunner.Result r = ProcessRunner.run(List.of("tar", "-xzf", archive.toString(), "-C", into.toString()),
                Duration.ofMinutes(5));
        if (!r.ok()) {
            throw new ExplainedIOException(Explanation.of(AiProblem.ENGINE_NOT_EXTRACTED, r.stderr().strip()));
        }
    }

    static void unzip(Path archive, Path into) throws IOException {
        Path root = into.toAbsolutePath().normalize();
        try (InputStream in = Files.newInputStream(archive); ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                Path out = root.resolve(e.getName()).normalize();
                if (!out.startsWith(root)) {
                    throw new ExplainedIOException(Explanation.of(AiProblem.PATH_OUTSIDE_ARCHIVE, e.getName()));
                }
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(zip, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Accende il server, se non è già acceso, e aspetta che il modello sia
     * caricato. Si chiama fuori dal thread dell'interfaccia.
     */
    public synchronized Endpoint start() throws IOException, InterruptedException {
        if (server != null && server.isAlive()) {
            return endpoint;
        }
        try {
            return startServer();
        } finally {
            status();
        }
    }

    private Endpoint startServer() throws IOException, InterruptedException {
        stopQuietly();
        Path exe = executable().orElseThrow(() -> new ExplainedIOException(externalServer.isPresent()
                ? Explanation.of(AiProblem.SERVER_NOT_FOUND, externalServer.get())
                : Explanation.of(AiProblem.ENGINE_NOT_DOWNLOADED)));
        if (!modelPresent()) {
            throw new ExplainedIOException(Explanation.of(AiProblem.MODEL_NOT_DOWNLOADED, model.id()));
        }
        if (!modelChecked) {
            // Una volta per avvio dell'applicazione: il file sul disco è ancora quello scaricato?
            if (!Download.sha256(modelFile()).equals(model.sha256())) {
                Files.deleteIfExists(marker(modelFile()));
                throw new ExplainedIOException(Explanation.of(AiProblem.MODEL_CHANGED));
            }
            modelChecked = true;
        }
        int port = freePort();
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        key = HexFormat.of().formatHex(random).toCharArray();
        List<String> command = new ArrayList<>(List.of(exe.toString(), "-m", modelFile().toString(), "--host",
                "127.0.0.1", "--port", Integer.toString(port), "-c", Integer.toString(CONTEXT), "-np", "1",
                "--jinja", "--alias", model.id(), "--no-webui"));
        ProcessBuilder builder = new ProcessBuilder(command).directory(exe.getParent().toFile())
                .redirectErrorStream(true).redirectOutput(directory.resolve("llama-server.log").toFile());
        // La chiave nell'ambiente del processo, non negli argomenti che gli altri processi vedono.
        builder.environment().put("LLAMA_API_KEY", new String(key));
        Files.createDirectories(directory);
        server = builder.start();
        if (shutdownHook == null) {
            shutdownHook = new Thread(this::stopQuietly, "llama-server-stop");
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        }
        String base = "http://127.0.0.1:" + port;
        long deadline = System.nanoTime() + START_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (!server.isAlive()) {
                server = null;
                throw new ExplainedIOException(Explanation.of(AiProblem.ENGINE_STOPPED, exitCode(),
                        directory.resolve("llama-server.log")));
            }
            if (healthy(base)) {
                endpoint = new Endpoint(base + "/v1", model.id());
                return endpoint;
            }
            Thread.sleep(250);
        }
        stopQuietly();
        throw new ExplainedIOException(Explanation.of(AiProblem.MODEL_TOO_SLOW, START_TIMEOUT.toSeconds()));
    }

    private int exitCode() {
        try {
            return server == null ? -1 : server.exitValue();
        } catch (IllegalThreadStateException e) {
            return -1;
        }
    }

    private boolean healthy(String base) {
        try {
            HttpResponse<Void> r = http().send(HttpRequest.newBuilder(URI.create(base + "/health"))
                    .timeout(Duration.ofSeconds(2)).GET().build(), HttpResponse.BodyHandlers.discarding());
            return r.statusCode() == 200;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    /** Una copia della chiave del server acceso, da chiudere dopo l'uso. */
    public synchronized Secret key() {
        return Secret.of(key == null ? new char[0] : key);
    }

    /** Spegne il server, se è acceso. */
    public synchronized void stop() {
        stopQuietly();
    }

    private synchronized void stopQuietly() {
        if (server != null) {
            server.destroy();
            try {
                if (!server.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    server.destroyForcibly();
                }
            } catch (InterruptedException e) {
                server.destroyForcibly();
                Thread.currentThread().interrupt();
            }
            server = null;
        }
        endpoint = null;
        if (key != null) {
            Arrays.fill(key, '\0');
            key = null;
        }
    }

    /** Spegne il server e cancella dal disco il modello e il motore scaricati. */
    public synchronized void remove() throws IOException {
        stopQuietly();
        try {
            Files.deleteIfExists(marker(modelFile()));
            Files.deleteIfExists(modelFile());
            Files.deleteIfExists(modelFile().resolveSibling(modelFile().getFileName() + ".part"));
            deleteTree(directory.resolve("engine"));
        } finally {
            modelChecked = false;
            status();
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path p : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }

    @Override
    public synchronized void close() {
        stopQuietly();
        if (shutdownHook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException e) {
                // La JVM si sta già chiudendo.
            }
            shutdownHook = null;
        }
    }
}

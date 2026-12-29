package deer.client.drivers;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.RemotePaths;
import deer.client.db.DatabaseException;
import deer.client.db.DriverSource;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MavenArtifact;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Driver;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongConsumer;

/**
 * Procura le istanze di {@link Driver}. I driver inclusi arrivano dal class
 * path dell'applicazione. Quelli scaricabili si scaricano solo quando l'utente
 * lo chiede, si verificano con SHA-256 e dimensione, e si caricano ciascuno nel
 * proprio class loader, così due driver non condividono dipendenze.
 */
public final class DriverLibrary implements AutoCloseable {
    /** Il massimo che si scarica per un driver che non dichiara la sua dimensione. */
    static final long MAX_UNDECLARED_BYTES = 512L << 20;
    /** Il limite in uso: più basso nelle prove. */
    long maxUndeclared = MAX_UNDECLARED_BYTES;
    /** Mette il file verificato al suo posto: le prove ne fanno fallire uno, come un jar bloccato su Windows. */
    Replacer replacer = (from, to) -> Files.move(from, to, StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE);

    interface Replacer {
        void replace(Path from, Path to) throws IOException;
    }

    public static final URI MAVEN_CENTRAL = URI.create("https://repo1.maven.org/maven2/");

    private final Path directory;
    private final URI repository;
    /** Nasce al primo download: costruirlo carica TLS e accende un thread, e all'avvio non serve. */
    private HttpClient http;
    private final Map<String, Driver> loaded = new ConcurrentHashMap<>();
    /**
     * I class loader dei driver scaricati e di quelli personalizzati: tengono
     * aperto il loro jar, e su Windows un jar aperto non si cancella. Si
     * chiudono quando il driver si elimina o la libreria si chiude.
     */
    private final Map<String, URLClassLoader> loaders = new ConcurrentHashMap<>();

    /**
     * Il padre dei class loader dei driver scaricati: le classi della
     * piattaforma e, dell'applicazione, la sola API di SLF4J. Un driver resta
     * isolato dal resto, ma quello che scrive i log con SLF4J senza portarselo
     * nel jar (ClickHouse) la trova; senza, cade al caricamento con
     * {@code NoClassDefFoundError: org/slf4j/LoggerFactory}.
     */
    private static final ClassLoader DOWNLOADED_PARENT = new ClassLoader("driver-parent",
            ClassLoader.getPlatformClassLoader()) {
        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            ClassLoader application = DriverLibrary.class.getClassLoader();
            if (name.startsWith("org.slf4j.") && application != null) {
                return application.loadClass(name);
            }
            throw new ClassNotFoundException(name);
        }
    };

    public DriverLibrary(Path directory) {
        this(directory, MAVEN_CENTRAL);
    }

    public DriverLibrary(Path directory, URI repository) {
        this.directory = directory;
        this.repository = repository.toString().endsWith("/") ? repository : URI.create(repository + "/");
    }

    private synchronized HttpClient http() {
        if (http == null) {
            http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                    .connectTimeout(Duration.ofSeconds(20)).build();
        }
        return http;
    }

    /** Vero se il driver si può usare senza scaricare nulla. */
    public boolean isReady(DriverSource source) {
        return switch (source) {
            case DriverSource.Bundled b -> true;
            case DriverSource.Download d -> Files.isRegularFile(jarOf(d.artifact()));
            case DriverSource.LocalJars l -> !l.jars().isEmpty() && !l.driverClass().isEmpty()
                    && l.jars().stream().allMatch(DriverLibrary::isLocalFile);
        };
    }

    private static boolean isLocalFile(String jar) {
        Path p = localPath(jar);
        return p != null && Files.isRegularFile(p);
    }

    /**
     * Il percorso scritto dall'utente, o {@code null} se è un percorso di rete
     * o se questo sistema non lo accetta come percorso: su Windows
     * {@code http://…} contiene «:», che lì non è ammesso, e {@link Path#of}
     * lancia invece di restituire un file che non c'è.
     */
    private static Path localPath(String jar) {
        if (RemotePaths.isRemote(jar)) {
            // Un percorso di rete non si tocca nemmeno per guardare se c'è.
            return null;
        }
        try {
            return Path.of(jar);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    public Path jarOf(MavenArtifact artifact) {
        return directory.resolve(artifact.groupId()).resolve(artifact.fileName());
    }

    /** L'istanza del driver, caricata una volta sola. */
    public Driver driver(DriverSource source) throws DatabaseException {
        String key = switch (source) {
            case DriverSource.Bundled b -> "bundled:" + b.driverClass();
            case DriverSource.Download d -> d.artifact().coordinates();
            case DriverSource.LocalJars l -> localKey(l);
        };
        Driver cached = loaded.get(key);
        if (cached != null) {
            return cached;
        }
        Driver driver = switch (source) {
            case DriverSource.Bundled b -> instantiate(b.driverClass(), DriverLibrary.class.getClassLoader());
            case DriverSource.Download d -> loadDownloaded(d);
            case DriverSource.LocalJars l -> loadLocal(l, key);
        };
        loaded.put(key, driver);
        return driver;
    }

    /**
     * Procura il jar: se al suo posto ce n'è già uno valido non scarica nulla.
     * Altrimenti come {@link #redownload}.
     *
     * @param progress riceve i byte scaricati fin qui
     */
    public Path download(MavenArtifact artifact, LongConsumer progress) throws IOException, InterruptedException {
        Path target = jarOf(artifact);
        return isIntact(target, artifact) ? target : redownload(artifact, progress);
    }

    /** Un jar che c'è ma non si legge vale come guasto: così la copia verificata lo può sostituire. */
    private static boolean isIntact(Path jar, MavenArtifact artifact) {
        try {
            return Files.isRegularFile(jar) && sha256(jar).equals(artifact.sha256());
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Scarica il jar in un file temporaneo anche se quello presente è valido,
     * verifica dimensione e SHA-256 e solo dopo tocca il file al suo posto. Con
     * un errore di rete, una verifica fallita, un annullamento o una
     * sostituzione non riuscita il file di prima resta com'era.
     *
     * <p>Se il file di prima è valido ha già gli stessi byte di quello appena
     * verificato: resta lui, così un class loader che lo tiene aperto (e su
     * Windows lo blocca) non se ne accorge.
     *
     * @param progress riceve i byte scaricati fin qui
     */
    public Path redownload(MavenArtifact artifact, LongConsumer progress) throws IOException, InterruptedException {
        Path target = jarOf(artifact);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), artifact.artifactId(), ".part");
        try {
            URI uri = repository.resolve(artifact.path());
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5)).GET().build();
            HttpResponse<InputStream> response;
            try {
                response = http().send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (IOException e) {
                String repositoryName = MAVEN_CENTRAL.equals(repository) ? "Maven Central" : repository.getHost();
                throw new ExplainedIOException(Explanation.of(DriverProblem.REPOSITORY_UNREACHABLE,
                        artifact.fileName(), repositoryName), e);
            }
            if (response.statusCode() != 200) {
                response.body().close();
                throw new ExplainedIOException(Explanation.of(DriverProblem.SERVER_ANSWERED,
                        response.statusCode(), uri));
            }
            MessageDigest digest = newDigest();
            long total = 0;
            try (InputStream in = new DigestInputStream(response.body(), digest); OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    total += read;
                    if (artifact.size() > 0 && total > artifact.size()) {
                        throw new ExplainedIOException(Explanation.of(DriverProblem.LARGER_THAN_EXPECTED));
                    }
                    if (total > maxUndeclared && artifact.size() <= 0) {
                        // Senza dimensione dichiarata un server non riempie il disco.
                        throw new ExplainedIOException(
                                Explanation.of(DriverProblem.TOO_LARGE_UNDECLARED, maxUndeclared >> 20));
                    }
                    progress.accept(total);
                }
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(artifact.sha256())) {
                throw new ExplainedIOException(Explanation.of(DriverProblem.WRONG_SHA256));
            }
            if (artifact.size() > 0 && total != artifact.size()) {
                throw new ExplainedIOException(Explanation.of(DriverProblem.WRONG_SIZE));
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            replace(tmp, target, artifact);
            return target;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void replace(Path verified, Path target, MavenArtifact artifact) throws IOException {
        boolean present = Files.isRegularFile(target);
        if (present && isIntact(target, artifact)) {
            return;
        }
        try {
            replacer.replace(verified, target);
        } catch (IOException e) {
            throw new ExplainedIOException(Explanation.of(DriverProblem.NOT_REPLACED, target.getFileName()), e);
        }
        if (present) {
            // Il file di prima era guasto: la prossima connessione ricarica il driver da quello nuovo.
            loaded.remove(artifact.coordinates());
        }
    }

    /**
     * La chiave di un driver personalizzato: classe, file e data di modifica,
     * così un JAR sostituito sul disco si ricarica.
     */
    private static String localKey(DriverSource.LocalJars source) {
        StringBuilder key = new StringBuilder("local:").append(source.driverClass());
        for (String jar : source.jars()) {
            Path p = localPath(jar);
            if (p == null) {
                // Di rete, o non è un percorso di questo sistema: lo dice loadLocal, con il suo messaggio.
                key.append('|').append(jar).append("@-1");
                continue;
            }
            long modified;
            try {
                modified = Files.getLastModifiedTime(p).toMillis();
            } catch (IOException e) {
                modified = -1;
            }
            key.append('|').append(p.toAbsolutePath()).append('@').append(modified);
        }
        return key.toString();
    }

    /**
     * Carica un driver personalizzato dai JAR scelti dall'utente, in un class
     * loader suo che non vede l'applicazione: come i driver scaricati. Il
     * class loader tiene aperti i JAR: si chiude con la libreria.
     */
    private Driver loadLocal(DriverSource.LocalJars source, String key) throws DatabaseException {
        if (source.driverClass().isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(DriverProblem.NO_DRIVER_CLASS));
        }
        if (source.jars().isEmpty()) {
            throw new ExplainedDatabaseException(Explanation.of(DriverProblem.NO_JARS));
        }
        URL[] urls = new URL[source.jars().size()];
        for (int i = 0; i < urls.length; i++) {
            // Un JAR su un percorso di rete non si carica: chi controlla il server deciderebbe il codice.
            if (RemotePaths.isRemote(source.jars().get(i))) {
                throw new ExplainedDatabaseException(Explanation.of(DriverProblem.REMOTE_JAR, source.jars().get(i)));
            }
            Path jar;
            try {
                jar = Path.of(source.jars().get(i));
            } catch (InvalidPathException e) {
                throw new ExplainedDatabaseException(Explanation.of(DriverProblem.INVALID_PATH, source.jars().get(i)),
                        e);
            }
            if (!Files.isRegularFile(jar)) {
                throw new ExplainedDatabaseException(Explanation.of(DriverProblem.MISSING_FILE, jar));
            }
            try {
                urls[i] = jar.toUri().toURL();
            } catch (IOException e) {
                throw new ExplainedDatabaseException(Explanation.of(DriverProblem.INVALID_PATH, jar), e);
            }
        }
        URLClassLoader loader = new URLClassLoader("driver-custom", urls, ClassLoader.getPlatformClassLoader());
        Driver driver;
        try {
            driver = instantiate(source.driverClass(), loader);
        } catch (DatabaseException e) {
            closeQuietly(loader);
            throw e;
        }
        URLClassLoader previous = loaders.put(key, loader);
        if (previous != null) {
            closeQuietly(previous);
        }
        return driver;
    }

    private static void closeQuietly(URLClassLoader loader) {
        try {
            loader.close();
        } catch (IOException ignored) {
            // Il jar resta aperto fino all'uscita: non c'è altro da fare.
        }
    }

    /**
     * Un driver scaricabile e il suo stato sul disco, per la gestione dei driver.
     *
     * @param artifact le coordinate
     * @param jar il file al suo posto
     * @param present vero se il file c'è
     * @param size dimensione del file in byte, 0 se non c'è
     */
    public record Installed(MavenArtifact artifact, Path jar, boolean present, long size) {}

    /**
     * Lo stato sul disco di un driver scaricabile.
     *
     * @param artifact il driver
     * @return il file e se c'è
     */
    public Installed status(MavenArtifact artifact) {
        Path jar = jarOf(artifact);
        long size = 0;
        boolean present = Files.isRegularFile(jar);
        if (present) {
            try {
                size = Files.size(jar);
            } catch (IOException e) {
                size = 0;
            }
        }
        return new Installed(artifact, jar, present, size);
    }

    /**
     * Elimina il file di un driver scaricato. Un driver già caricato resta
     * in memoria fino alla chiusura dell'applicazione; il prossimo uso dopo
     * un nuovo download lo ricarica dal file nuovo.
     *
     * @param artifact il driver
     * @return vero se il file c'era
     * @throws IOException se il file non si può cancellare
     */
    public boolean delete(MavenArtifact artifact) throws IOException {
        loaded.remove(artifact.coordinates());
        URLClassLoader loader = loaders.remove(artifact.coordinates());
        if (loader != null) {
            loader.close();
        }
        return Files.deleteIfExists(jarOf(artifact));
    }

    private Driver loadDownloaded(DriverSource.Download source) throws DatabaseException {
        Path jar = jarOf(source.artifact());
        if (!Files.isRegularFile(jar)) {
            throw new ExplainedDatabaseException(
                    Explanation.of(DriverProblem.NOT_DOWNLOADED, source.artifact().coordinates()));
        }
        try {
            if (!sha256(jar).equals(source.artifact().sha256())) {
                throw new ExplainedDatabaseException(Explanation.of(DriverProblem.CHANGED_ON_DISK, jar.getFileName()));
            }
            URLClassLoader loader = new URLClassLoader("driver-" + source.artifact().artifactId(),
                    new URL[] {jar.toUri().toURL()}, DOWNLOADED_PARENT);
            URLClassLoader previous = loaders.put(source.artifact().coordinates(), loader);
            if (previous != null) {
                previous.close();
            }
            return instantiate(source.driverClass(), loader);
        } catch (IOException e) {
            throw new ExplainedDatabaseException(Explanation.of(DriverProblem.UNREADABLE, jar.getFileName()), e);
        }
    }

    private static Driver instantiate(String className, ClassLoader loader) throws DatabaseException {
        try {
            Class<?> type = Class.forName(className, true, loader);
            return (Driver) type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException e) {
            throw new ExplainedDatabaseException(Explanation.of(DriverProblem.CLASS_NOT_FOUND, className), e);
        }
    }

    static String sha256(Path file) throws IOException {
        MessageDigest digest = newDigest();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Chiude i class loader dei driver scaricati e personalizzati e libera i loro jar. Le
     * connessioni aperte con questi driver vanno chiuse prima.
     */
    @Override
    public void close() {
        loaded.clear();
        for (URLClassLoader loader : loaders.values()) {
            closeQuietly(loader);
        }
        loaders.clear();
    }
}

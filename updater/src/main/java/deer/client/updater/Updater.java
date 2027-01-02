package deer.client.updater;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/**
 * Controlla e scarica gli aggiornamenti. La catena di fiducia:
 *
 * <ol>
 *   <li>il manifesto e la sua firma arrivano solo da {@code https};
 *   <li>la firma Ed25519 si verifica con la chiave pubblica della build prima
 *       di leggere qualunque campo del manifesto;
 *   <li>si accetta solo una versione più nuova di quella installata, con un
 *       pacchetto per questa piattaforma, scaricato da {@code https};
 *   <li>il pacchetto si scarica in un file {@code .part} e prende il suo nome
 *       solo se dimensione e SHA-256 sono quelli del manifesto firmato.
 * </ol>
 *
 * <p>Senza configurazione ({@link UpdateConfig#configured()}) nessun metodo
 * usa la rete: il client HTTP non viene neppure creato.
 */
public final class Updater {
    private final UpdateConfig config;
    private final Optional<PlatformId> platform;
    private final PackageKind preferred;
    private final Path downloads;
    private final Supplier<HttpClient> httpFactory;
    private HttpClient http;
    /** Vero per le build senza manifesto firmato: si leggono le release su GitHub. */
    private boolean releases;

    /**
     * @param config feed, chiave e versione della build
     * @param platform la piattaforma di questo client, vuota se non ha pacchetti
     * @param preferred il tipo di pacchetto preferito: portatile per l'app
     *     portatile, installer altrimenti
     * @param downloads la cartella dei pacchetti scaricati
     * @param httpFactory crea il client HTTP alla prima richiesta
     */
    public Updater(UpdateConfig config, Optional<PlatformId> platform, PackageKind preferred, Path downloads,
            Supplier<HttpClient> httpFactory) {
        this.config = config;
        this.platform = platform;
        this.preferred = preferred;
        this.downloads = downloads;
        this.httpFactory = httpFactory;
    }

    /** Un updater per questa macchina, con il client HTTP predefinito. */
    public Updater(UpdateConfig config, PackageKind preferred, Path downloads) {
        this(config, PlatformId.current(), preferred, downloads, Updater::defaultClient);
    }

    /**
     * L'updater di questa macchina: con il manifesto firmato se la build è
     * configurata, altrimenti con le release pubbliche su GitHub.
     */
    public static Updater of(UpdateConfig config, PackageKind preferred, Path downloads) {
        Updater updater = new Updater(config, preferred, downloads);
        updater.releases = !config.configured();
        return updater;
    }

    /** Vero se c'è da dove leggere le versioni nuove. */
    public boolean configured() {
        return releases || config.configured();
    }

    /** Vero se si leggono le release su GitHub: c'è l'impronta, non la firma. */
    public boolean unsigned() {
        return releases;
    }

    /** Il client HTTP predefinito: non segue redirezioni da https a http. */
    public static HttpClient defaultClient() {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20)).build();
    }

    public UpdateConfig config() {
        return config;
    }

    /** La versione installata. */
    public Version currentVersion() throws UpdateException {
        try {
            return Version.parse(config.currentVersion());
        } catch (IllegalArgumentException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.UNKNOWN_CURRENT_VERSION, config.currentVersion()));
        }
    }

    /**
     * Scarica manifesto e firma, verifica la firma e cerca la versione più
     * nuova con un pacchetto per questa piattaforma.
     *
     * @throws UpdateException se la firma non è valida o il manifesto non torna
     */
    public CheckResult check() throws IOException, InterruptedException {
        if (releases) {
            Version installed = currentVersion();
            PlatformId mine = platform.orElseThrow(() -> new UpdateException(
                    Explanation.of(UpdateProblem.NO_PACKAGE_FOR_PLATFORM)));
            Optional<Update> found = GitHubFeed.newest(fetch(GitHubFeed.RELEASES, Manifest.MAX_BYTES), installed, mine,
                    preferred, Files.exists(Path.of("/etc/debian_version")));
            if (found.isEmpty()) {
                return new CheckResult.UpToDate(installed);
            }
            checkPackage(found.get());
            return new CheckResult.Available(found.get());
        }
        if (!config.configured()) {
            return new CheckResult.NotConfigured();
        }
        Version current = currentVersion();
        PlatformId here = platform.orElseThrow(() -> new UpdateException(
                Explanation.of(UpdateProblem.NO_PACKAGE_FOR_PLATFORM)));
        byte[] manifestBytes = fetch(config.feed().orElseThrow(), Manifest.MAX_BYTES);
        byte[] signature = fetch(config.signatureUri().orElseThrow(), ManifestSignature.MAX_BYTES);
        ManifestSignature.verify(manifestBytes, signature, config.publicKey().orElseThrow());
        Manifest manifest = Manifest.parse(manifestBytes);
        manifest.requireFresh(java.time.Instant.now());
        List<Manifest.Release> newer = manifest.releases().stream()
                .filter(r -> r.parsedVersion().isNewerThan(current))
                .sorted(Comparator.comparing(Manifest.Release::parsedVersion).reversed())
                .toList();
        for (Manifest.Release r : newer) {
            Optional<Manifest.PackageEntry> entry = choose(r, here);
            if (entry.isPresent()) {
                Update update = new Update(current, r.parsedVersion(), r.date(), r.notes(), here,
                        kindOf(entry.get(), here), entry.get());
                checkPackage(update);
                return new CheckResult.Available(update);
            }
        }
        return new CheckResult.UpToDate(current);
    }

    private Optional<Manifest.PackageEntry> choose(Manifest.Release release, PlatformId here)
            throws UpdateException {
        List<Manifest.PackageEntry> mine = release.packages().stream()
                .filter(p -> p.platform().equals(here.id())).toList();
        // Un pacchetto dichiarato per questa piattaforma ma fatto per un'altra
        // non si scarta in silenzio: il manifesto è sbagliato e si rifiuta.
        for (Manifest.PackageEntry p : mine) {
            checkFileName(p, here);
        }
        Optional<Manifest.PackageEntry> best = mine.stream()
                .filter(p -> PackageKind.of(p.fileName(), here.os()).orElse(null) == preferred).findFirst();
        // L'app portatile può anche aprire un installer; quella installata non
        // ha dove scompattare un archivio portatile.
        if (best.isEmpty() && preferred == PackageKind.PORTABLE) {
            best = mine.stream().filter(p -> PackageKind.of(p.fileName(), here.os())
                    .orElse(null) == PackageKind.INSTALLER).findFirst();
        }
        return best;
    }

    private static PackageKind kindOf(Manifest.PackageEntry entry, PlatformId here) {
        return PackageKind.of(entry.fileName(), here.os()).orElse(PackageKind.INSTALLER);
    }

    /**
     * I controlli che valgono prima di scaricare: versione più nuova,
     * piattaforma giusta, https, tipo di file adatto al sistema.
     *
     * @throws UpdateException se uno non torna
     */
    public void checkPackage(Update update) throws UpdateException {
        Version current = currentVersion();
        if (!update.version().isNewerThan(current)) {
            throw new UpdateException(Explanation.of(UpdateProblem.NOT_NEWER, update.version(), current));
        }
        PlatformId here = platform.orElseThrow(() -> new UpdateException(
                Explanation.of(UpdateProblem.NO_PACKAGE_FOR_PLATFORM)));
        Manifest.PackageEntry entry = update.entry();
        if (update.platform() != here || !here.id().equals(entry.platform())) {
            throw new UpdateException(Explanation.of(UpdateProblem.OTHER_PLATFORM, entry.platform(), here.id()));
        }
        Manifest.requireHttps(entry.url());
        checkFileName(entry, here);
        if (entry.size() <= 0) {
            throw new UpdateException(Explanation.of(UpdateProblem.BAD_PACKAGE_SIZE));
        }
    }

    private static void checkFileName(Manifest.PackageEntry entry, PlatformId here) throws UpdateException {
        String name = entry.fileName().toLowerCase(Locale.ROOT);
        if (PackageKind.of(name, here.os()).isEmpty() || namesOtherPlatform(name, here)) {
            throw new UpdateException(Explanation.of(UpdateProblem.NOT_A_PACKAGE, entry.fileName(), here.id()));
        }
    }

    /** Vero se il nome del file dichiara un altro sistema o un'altra architettura. */
    private static boolean namesOtherPlatform(String name, PlatformId here) {
        for (PlatformId p : PlatformId.values()) {
            if (p != here && name.contains(p.id())) {
                return true;
            }
        }
        String os = here.os().name().toLowerCase(Locale.ROOT);
        for (String other : List.of("windows", "macos", "linux")) {
            if (!other.equals(os) && name.contains(other)) {
                return true;
            }
        }
        boolean arm = here.id().endsWith("aarch64");
        return arm ? name.contains("x64") || name.contains("amd64") : name.contains("aarch64") || name.contains("arm64");
    }

    /**
     * Scarica il pacchetto nella cartella degli aggiornamenti, attraverso un
     * file {@code .part} che prende il nome vero solo dopo la verifica di
     * dimensione e SHA-256. Un file che non corrisponde si cancella.
     *
     * @param progress riceve i byte scaricati fin qui
     * @return il pacchetto verificato
     * @throws UpdateException se il pacchetto non è quello del manifesto
     */
    public Path download(Update update, LongConsumer progress) throws IOException, InterruptedException {
        if (!configured()) {
            throw new UpdateException(Explanation.of(UpdateProblem.NOT_CONFIGURED));
        }
        checkPackage(update);
        Manifest.PackageEntry entry = update.entry();
        Path target = downloads.resolve(safeName(update));
        if (Files.isRegularFile(target)) {
            try {
                verifyFile(target, entry);
                return target;
            } catch (UpdateException e) {
                Files.delete(target);
            }
        }
        Files.createDirectories(downloads);
        Path part = downloads.resolve(target.getFileName() + ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(entry.uri()).timeout(Duration.ofMinutes(30)).GET().build();
            HttpResponse<InputStream> response = client().send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                response.body().close();
                throw new ExplainedIOException(
                        Explanation.of(UpdateProblem.SERVER_ANSWERED, response.statusCode(), entry.url()));
            }
            if (!"https".equalsIgnoreCase(response.uri().getScheme())) {
                response.body().close();
                throw new UpdateException(Explanation.of(UpdateProblem.PACKAGE_LEFT_HTTPS));
            }
            long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
            if (declared >= 0 && declared != entry.size()) {
                response.body().close();
                throw new UpdateException(Explanation.of(UpdateProblem.PACKAGE_SIZE_MISMATCH));
            }
            MessageDigest digest = sha256();
            long total = 0;
            try (InputStream in = new DigestInputStream(response.body(), digest);
                    OutputStream out = Files.newOutputStream(part)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException("Download annullato");
                    }
                    total += read;
                    if (total > entry.size()) {
                        throw new UpdateException(Explanation.of(UpdateProblem.PACKAGE_TOO_LARGE));
                    }
                    out.write(buffer, 0, read);
                    progress.accept(total);
                }
            }
            if (total != entry.size()) {
                throw new UpdateException(Explanation.of(UpdateProblem.PACKAGE_SIZE_MISMATCH));
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(entry.sha256().toLowerCase(Locale.ROOT))) {
                throw new UpdateException(Explanation.of(UpdateProblem.PACKAGE_SHA256_MISMATCH));
            }
            try {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return target;
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /**
     * Verifica di nuovo un pacchetto già scaricato, subito prima di usarlo.
     *
     * @throws UpdateException se dimensione o SHA-256 non sono quelli del manifesto
     */
    public static void verifyFile(Path file, Manifest.PackageEntry entry) throws IOException {
        if (Files.size(file) != entry.size()) {
            throw new UpdateException(Explanation.of(UpdateProblem.FILE_SIZE_MISMATCH, file.getFileName()));
        }
        MessageDigest digest = sha256();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(entry.sha256().toLowerCase(Locale.ROOT))) {
            throw new UpdateException(Explanation.of(UpdateProblem.FILE_SHA256_MISMATCH, file.getFileName()));
        }
    }

    /** Il nome del file scaricato: quello dell'indirizzo, se è semplice. */
    private static String safeName(Update update) {
        String name = update.entry().fileName();
        if (name.matches("[A-Za-z0-9._+-]{1,200}") && !name.startsWith(".")) {
            return name;
        }
        String ext = name.lastIndexOf('.') < 0 ? "bin" : name.substring(name.lastIndexOf('.') + 1)
                .replaceAll("[^A-Za-z0-9]", "");
        return "deer-client-" + update.version() + "-" + update.platform().id() + "." + ext;
    }

    private byte[] fetch(URI uri, int max) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<InputStream> response = client().send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            if (response.statusCode() != 200) {
                throw new ExplainedIOException(
                        Explanation.of(UpdateProblem.FEED_SERVER_ANSWERED, response.statusCode(), uri));
            }
            if (!"https".equalsIgnoreCase(response.uri().getScheme())) {
                throw new UpdateException(Explanation.of(UpdateProblem.FEED_LEFT_HTTPS));
            }
            byte[] body = in.readNBytes(max + 1);
            if (body.length > max) {
                throw new UpdateException(Explanation.of(UpdateProblem.RESPONSE_TOO_LARGE, uri));
            }
            return body;
        }
    }

    private synchronized HttpClient client() {
        if (http == null) {
            http = httpFactory.get();
        }
        return http;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

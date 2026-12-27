package deer.client.updater;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.Explanation;
import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Il manifesto degli aggiornamenti, {@code manifest.json}. Si legge solo
 * dopo averne verificato la firma ({@link ManifestSignature}).
 *
 * <pre>{@code
 * {
 *   "expires": "2027-02-15T00:00:00Z",
 *   "releases": [
 *     {
 *       "version": "0.2.0",
 *       "date": "2027-01-15",
 *       "notes": "Novità della versione",
 *       "packages": [
 *         { "platform": "linux-x64",
 *           "url": "https://…/deer-client-0.2.0-linux-x64.deb",
 *           "size": 123456789,
 *           "sha256": "…64 cifre esadecimali…" }
 *       ]
 *     }
 *   ]
 * }
 * }</pre>
 *
 * <p>{@code expires} dice fino a quando il manifesto vale: la firma non ha
 * una data, quindi senza scadenza chi controlla il server (o la rete)
 * potrebbe riproporre per sempre un manifesto vecchio ma firmato, e
 * nascondere le versioni nuove. Un manifesto scaduto si rifiuta
 * ({@link #requireFresh(Instant)}). Il campo è facoltativo, perché i
 * manifesti già pubblicati non lo hanno: chi pubblica deve metterlo.
 *
 * @param expires l'istante dopo il quale il manifesto non vale più; {@code null} se non scade
 * @param releases le versioni pubblicate
 */
public record Manifest(Instant expires, List<Release> releases) {
    /** Il manifesto più grande che si accetta. */
    public static final int MAX_BYTES = 1024 * 1024;

    private static final ObjectMapper MAPPER = JsonFileStore.newMapper();

    public Manifest {
        releases = releases == null ? List.of() : List.copyOf(releases);
    }

    /**
     * Una versione pubblicata.
     *
     * @param version la versione, per esempio {@code 0.2.0}
     * @param date la data di rilascio
     * @param notes le note di rilascio, testo semplice
     * @param packages i pacchetti, uno o più per piattaforma
     */
    public record Release(String version, LocalDate date, String notes, List<PackageEntry> packages) {
        public Release {
            notes = notes == null ? "" : notes;
            packages = packages == null ? List.of() : List.copyOf(packages);
        }

        /** La versione letta. */
        public Version parsedVersion() {
            return Version.parse(version);
        }
    }

    /**
     * Un pacchetto di una versione.
     *
     * @param platform la piattaforma ({@link PlatformId#id()})
     * @param url l'indirizzo, solo {@code https}
     * @param size la dimensione esatta in byte
     * @param sha256 l'impronta SHA-256 in esadecimale
     */
    public record PackageEntry(String platform, String url, long size, String sha256) {
        /** L'indirizzo come URI. */
        public URI uri() {
            return URI.create(url);
        }

        /** Il nome del file, dall'ultima parte del percorso dell'indirizzo. */
        public String fileName() {
            String path = uri().getPath();
            return path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        }
    }

    /**
     * Rifiuta un manifesto scaduto.
     *
     * @param now l'istante di adesso
     * @throws UpdateException se {@code expires} c'è ed è passato
     */
    public void requireFresh(Instant now) throws UpdateException {
        if (expires != null && now.isAfter(expires)) {
            throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_EXPIRED, expires));
        }
    }

    /**
     * Legge e controlla un manifesto già verificato.
     *
     * @throws UpdateException se il JSON non è valido o un campo non torna
     */
    public static Manifest parse(byte[] json) throws UpdateException {
        Manifest manifest;
        try {
            manifest = MAPPER.readValue(json, Manifest.class);
        } catch (IOException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_NOT_JSON), e);
        }
        if (manifest == null) {
            throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_EMPTY));
        }
        for (Release r : manifest.releases()) {
            check(r);
        }
        return manifest;
    }

    private static void check(Release r) throws UpdateException {
        try {
            r.parsedVersion();
        } catch (IllegalArgumentException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_BAD_VERSION, r.version()));
        }
        for (PackageEntry p : r.packages()) {
            if (p.platform() == null || PlatformId.byId(p.platform()).isEmpty()) {
                throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_UNKNOWN_PLATFORM, p.platform()));
            }
            requireHttps(p.url());
            if (p.size() <= 0) {
                throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_BAD_SIZE, p.url()));
            }
            if (p.sha256() == null || !p.sha256().toLowerCase(Locale.ROOT).matches("[0-9a-f]{64}")) {
                throw new UpdateException(Explanation.of(UpdateProblem.MANIFEST_BAD_SHA256, p.url()));
            }
        }
    }

    /**
     * Controlla che un indirizzo sia {@code https} con un host.
     *
     * @throws UpdateException se non lo è
     */
    static URI requireHttps(String url) throws UpdateException {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw new UpdateException(Explanation.of(UpdateProblem.BAD_ADDRESS, url));
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new UpdateException(Explanation.of(UpdateProblem.ONLY_HTTPS, url));
        }
        return uri;
    }
}

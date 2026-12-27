package deer.client.db;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Un driver JDBC che non viene distribuito con l'applicazione e si scarica da
 * un repository Maven, solo con il consenso dell'utente.
 *
 * @param groupId gruppo Maven
 * @param artifactId artefatto
 * @param version versione esatta
 * @param sha256 impronta attesa del jar, in esadecimale minuscolo
 * @param size dimensione attesa in byte
 * @param license nome della licenza, mostrato prima di scaricare
 * @param licenseUrl indirizzo del testo della licenza
 * @param classifier classificatore Maven del jar (per esempio {@code all} per
 *     un jar con le dipendenze dentro), vuoto per il jar principale
 */
public record MavenArtifact(String groupId, String artifactId, String version, String sha256, long size,
        String license, String licenseUrl, String classifier) {
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]+");
    private static final Pattern HEX = Pattern.compile("[0-9a-f]{64}");

    public MavenArtifact {
        for (String part : new String[] {groupId, artifactId, version}) {
            if (part == null || !SAFE.matcher(part).matches() || part.startsWith(".")) {
                throw new IllegalArgumentException("Coordinate Maven non valide: " + part);
            }
        }
        Objects.requireNonNull(sha256, "sha256");
        if (!HEX.matcher(sha256).matches()) {
            throw new IllegalArgumentException("SHA-256 non valido");
        }
        classifier = classifier == null ? "" : classifier;
        if (!classifier.isEmpty() && (!SAFE.matcher(classifier).matches() || classifier.startsWith("."))) {
            throw new IllegalArgumentException("Classificatore Maven non valido: " + classifier);
        }
    }

    /** Il jar principale dell'artefatto, senza classificatore. */
    public MavenArtifact(String groupId, String artifactId, String version, String sha256, long size,
            String license, String licenseUrl) {
        this(groupId, artifactId, version, sha256, size, license, licenseUrl, "");
    }

    /**
     * Percorso relativo nel repository:
     * {@code gruppo/artefatto/versione/artefatto-versione[-classificatore].jar}.
     */
    public String path() {
        return groupId.replace('.', '/') + "/" + artifactId + "/" + version + "/" + fileName();
    }

    public String fileName() {
        return artifactId + "-" + version + (classifier.isEmpty() ? "" : "-" + classifier) + ".jar";
    }

    public String coordinates() {
        return groupId + ":" + artifactId + ":" + version + (classifier.isEmpty() ? "" : ":" + classifier);
    }
}

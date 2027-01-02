package deer.client.updater;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Le release pubbliche su GitHub, per le build senza manifesto firmato. Un
 * pacchetto si propone solo se GitHub ne pubblica l'impronta SHA-256: senza,
 * non c'è modo di verificarlo.
 */
final class GitHubFeed {
    static final URI RELEASES =
            URI.create("https://api.github.com/repos/DeerHQ/deer-client/releases?per_page=20");

    private static final String DOWNLOADS = "https://github.com/DeerHQ/deer-client/releases/download/";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private GitHubFeed() {}

    /** La versione più nuova di {@code current} con un pacchetto verificabile per {@code here}. */
    static Optional<Update> newest(byte[] json, Version current, PlatformId here, PackageKind preferred,
            boolean debian) throws IOException {
        List<Update> found = new ArrayList<>();
        for (JsonNode release : MAPPER.readTree(json)) {
            if (release.path("draft").asBoolean()) {
                continue;
            }
            Version version;
            try {
                version = Version.parse(release.path("tag_name").asText().replaceFirst("^v", ""));
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (!version.isNewerThan(current)) {
                continue;
            }
            Manifest.PackageEntry best = null;
            PackageKind bestKind = null;
            for (JsonNode asset : release.path("assets")) {
                String name = asset.path("name").asText().toLowerCase(Locale.ROOT);
                String url = asset.path("browser_download_url").asText();
                String digest = asset.path("digest").asText();
                Optional<PackageKind> kind = PackageKind.of(name, here.os());
                if (kind.isEmpty() || !fits(name, here, debian) || !url.startsWith(DOWNLOADS)
                        || !digest.matches("sha256:[0-9a-fA-F]{64}")) {
                    continue;
                }
                if (best == null || kind.get() == preferred) {
                    best = new Manifest.PackageEntry(here.id(), url, asset.path("size").asLong(),
                            digest.substring("sha256:".length()));
                    bestKind = kind.get();
                }
            }
            // L'app installata non ha dove scompattare un archivio portatile.
            if (best != null && !(bestKind == PackageKind.PORTABLE && preferred != PackageKind.PORTABLE)) {
                String date = release.path("published_at").asText();
                found.add(new Update(current, version, date.length() < 10 ? null : LocalDate.parse(date.substring(0, 10)),
                        release.path("body").asText(""), here, bestKind, best));
            }
        }
        return found.stream().max(Comparator.comparing(Update::version));
    }

    /** Vero se il nome non dichiara un altro sistema, un'altra architettura o un altro formato. */
    private static boolean fits(String name, PlatformId here, boolean debian) {
        boolean arm = here.id().endsWith("aarch64");
        boolean armName = name.contains("arm64") || name.contains("aarch64");
        boolean x64Name = name.contains("x64") || name.contains("x86_64") || name.contains("amd64");
        if (arm ? x64Name : armName) {
            return false;
        }
        // Sui Mac Intel non si pubblicano pacchetti: un .dmg senza architettura è per Apple Silicon.
        if (here == PlatformId.MACOS_X64 && !x64Name) {
            return false;
        }
        if (name.endsWith(".zip")) {
            String os = here.os().name().toLowerCase(Locale.ROOT);
            return name.contains(os);
        }
        return !(debian && name.endsWith(".rpm")) && !(!debian && name.endsWith(".deb"));
    }
}

package deer.client.ai.local;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Il motore che fa girare i modelli: {@code llama-server} di llama.cpp
 * (licenza MIT), una versione fissata, con l'archivio di ogni sistema e la
 * sua impronta scritta nel codice. Si scarica con il modello, la prima volta,
 * e non si aggiorna da solo: una versione nuova vuol dire nuove impronte qui.
 */
public final class LlamaEngine {
    private LlamaEngine() {}

    /** La versione di llama.cpp. */
    public static final String VERSION = "b13507";

    private static final String RELEASES = "https://github.com/ggml-org/llama.cpp/releases/download/" + VERSION
            + "/";

    /**
     * L'archivio di un sistema.
     *
     * @param platform il sistema, come {@code macos-arm64}
     * @param uri dove si scarica
     * @param size la dimensione, in byte
     * @param sha256 l'impronta
     */
    public record Build(String platform, URI uri, long size, String sha256) {
        public Build {
            Objects.requireNonNull(platform, "platform");
            Objects.requireNonNull(uri, "uri");
            sha256 = sha256.toLowerCase(Locale.ROOT);
        }

        /** Vero se l'archivio è uno zip; altrimenti è un tar.gz. */
        public boolean zip() {
            return uri.getPath().endsWith(".zip");
        }

        /** Il nome del programma, con l'estensione di Windows dove serve. */
        public String executable() {
            return platform.startsWith("windows") ? "llama-server.exe" : "llama-server";
        }
    }

    /** Gli archivi per CPU (e Metal sul Mac), quelli che girano senza driver della scheda video. */
    public static final List<Build> BUILDS = List.of(
            new Build("macos-arm64", URI.create(RELEASES + "llama-" + VERSION + "-bin-macos-arm64.tar.gz"), 17_854_582L,
                    "b3bd554e745f7549698cdb0bcc70e6bc337641cbf379d46c1f404ba181b70018"),
            new Build("linux-x64", URI.create(RELEASES + "llama-" + VERSION + "-bin-ubuntu-x64.tar.gz"), 24_788_675L,
                    "176821471f6bb1449933d41836e18b8df9ba024371da34309a9418bdeb861c52"),
            new Build("linux-arm64", URI.create(RELEASES + "llama-" + VERSION + "-bin-ubuntu-arm64.tar.gz"),
                    20_189_822L, "8d3311243ce0d86ad58de8f0f393884466345abba0ea28339ae455064676f3e2"),
            new Build("windows-x64", URI.create(RELEASES + "llama-" + VERSION + "-bin-win-cpu-x64.zip"), 27_716_872L,
                    "6bfcfade5cbfec679932aaf2d81bcaf043359e5c93d7cbc9f163eb774b39030a"),
            new Build("windows-arm64", URI.create(RELEASES + "llama-" + VERSION + "-bin-win-cpu-arm64.zip"),
                    15_549_990L, "5b0dae785836a3f51d32fc0017c68d7b09b79fff9286c7ec8d65462a11c6e2d2"));

    /** Il sistema di questo processo, come lo chiamano gli archivi. */
    public static String platform(String osName, String osArch) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        String arch = osArch == null ? "" : osArch.toLowerCase(Locale.ROOT);
        String a = arch.equals("aarch64") || arch.equals("arm64") ? "arm64"
                : arch.equals("amd64") || arch.equals("x86_64") ? "x64" : arch;
        String o = os.startsWith("mac") || os.contains("darwin") ? "macos" : os.startsWith("windows") ? "windows"
                : os.contains("linux") ? "linux" : os;
        return o + "-" + a;
    }

    /** L'archivio per un sistema; vuoto se llama.cpp non ne pubblica uno, come per i Mac Intel. */
    public static Optional<Build> forPlatform(String platform) {
        return BUILDS.stream().filter(b -> b.platform().equals(platform)).findFirst();
    }

    /** L'archivio per questo computer. */
    public static Optional<Build> current() {
        return forPlatform(platform(System.getProperty("os.name"), System.getProperty("os.arch")));
    }
}

package deer.client.platform;

import java.util.Map;

/**
 * I programmi del sistema che l'applicazione avvia, con il percorso intero.
 * Avviati per nome si cercherebbero nel {@code PATH}, e su Windows anche
 * nella cartella corrente prima che in quella di sistema: un file con lo
 * stesso nome messo lì da altri partirebbe al loro posto.
 */
public final class SystemPrograms {
    /** Il programma di macOS che apre un file o un indirizzo con l'applicazione predefinita. */
    public static final String MAC_OPEN = "/usr/bin/open";

    private SystemPrograms() {}

    /**
     * Un programma della cartella di sistema di Windows, per esempio
     * {@code msiexec.exe}: {@code %SystemRoot%\System32\<nome>}.
     */
    public static String windows(String name) {
        return windows(name, System.getenv());
    }

    /** Come {@link #windows(String)}, con l'ambiente dato: per le prove. */
    public static String windows(String name, Map<String, String> env) {
        String root = env.get("SystemRoot");
        if (root == null || root.isBlank()) {
            root = "C:\\Windows";
        }
        return root + "\\System32\\" + name;
    }
}

package deer.client.updater;

import deer.client.platform.OperatingSystem;
import java.util.Locale;
import java.util.Optional;

/**
 * Il tipo di un pacchetto, dall'estensione del file: l'archivio portatile o
 * un installer del sistema.
 */
public enum PackageKind {
    /** Archivio portatile {@code .zip}: si scompatta in una cartella nuova. */
    PORTABLE,
    /** Installer del sistema ({@code .msi}, {@code .exe}, {@code .dmg}, {@code .pkg}, {@code .deb}, {@code .rpm}). */
    INSTALLER;

    /**
     * Il tipo di un file, se l'estensione si può usare su quel sistema.
     *
     * @param fileName il nome del file
     * @param os il sistema che lo installerà
     * @return vuoto per un'estensione sconosciuta o di un altro sistema
     */
    public static Optional<PackageKind> of(String fileName, OperatingSystem os) {
        String name = fileName.toLowerCase(Locale.ROOT);
        String ext = name.lastIndexOf('.') < 0 ? "" : name.substring(name.lastIndexOf('.') + 1);
        if (ext.equals("zip")) {
            return Optional.of(PORTABLE);
        }
        boolean ok = switch (os) {
            case WINDOWS -> ext.equals("msi") || ext.equals("exe");
            case MACOS -> ext.equals("dmg") || ext.equals("pkg");
            case LINUX -> ext.equals("deb") || ext.equals("rpm");
            case OTHER -> false;
        };
        return ok ? Optional.of(INSTALLER) : Optional.empty();
    }
}

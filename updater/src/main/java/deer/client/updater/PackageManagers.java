package deer.client.updater;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Riconosce l'installazione fatta da un gestore di pacchetti: l'app indica il comando da dare e non
 * scarica niente.
 */
public final class PackageManagers {
    private PackageManagers() {}

    /** Il comando per l'installazione di questo processo; guarda il disco, fuori dal thread dell'interfaccia. */
    public static Optional<String> command() {
        return command(Optional.ofNullable(System.getProperty("jpackage.app-path")).orElse(""),
                System.getProperty("os.name", ""), Path.of("/"));
    }

    static Optional<String> command(String launcher, String os, Path root) {
        String path = launcher.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (path.isEmpty()) {
            return Optional.empty();
        }
        String system = os.toLowerCase(Locale.ROOT);
        if (system.startsWith("linux") && path.startsWith("/opt/")) {
            if (Files.exists(root.resolve("etc/apt/sources.list.d/deer-client.sources"))) {
                return Optional.of("sudo apt update && sudo apt install --only-upgrade deer-client");
            }
            if (Files.exists(root.resolve("etc/yum.repos.d/deer-client.repo"))) {
                return Optional.of("sudo dnf upgrade deer-client");
            }
        } else if (system.startsWith("mac")) {
            if (Files.isDirectory(root.resolve("opt/homebrew/Caskroom/deer-client"))
                    || Files.isDirectory(root.resolve("usr/local/Caskroom/deer-client"))) {
                return Optional.of("brew upgrade --cask deer-client");
            }
        } else if (system.startsWith("windows") && path.contains("/scoop/apps/")) {
            return Optional.of("scoop update deer-client");
        }
        return Optional.empty();
    }
}

package deer.client.platform.common;

import deer.client.platform.AppDirectories;
import deer.client.platform.OperatingSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Sceglie le cartelle dell'applicazione secondo le convenzioni di ogni
 * sistema.
 *
 * <ul>
 *   <li>Windows: {@code %APPDATA%\deer-client} per la configurazione,
 *       {@code %LOCALAPPDATA%\deer-client} per dati, cache e log.
 *   <li>macOS: {@code ~/Library/Application Support/deer-client}, con cache e
 *       log in {@code ~/Library/Caches} e {@code ~/Library/Logs}.
 *   <li>Linux e altri: XDG Base Directory ({@code XDG_CONFIG_HOME},
 *       {@code XDG_DATA_HOME}, {@code XDG_CACHE_HOME}, {@code XDG_STATE_HOME}),
 *       con {@code $HOME/.config}, {@code $HOME/.local/share},
 *       {@code $HOME/.cache} e {@code $HOME/.local/state} quando mancano.
 * </ul>
 *
 * <p>La modalità portatile mette tutto in una cartella: la indica la
 * proprietà {@code deerclient.home}, la variabile {@code DEER_CLIENT_HOME},
 * oppure una cartella {@code deer-client-portable} accanto all'eseguibile.
 */
public final class DirectoryResolver {
    public static final String APP = "deer-client";
    public static final String HOME_PROPERTY = "deerclient.home";
    public static final String HOME_ENV = "DEER_CLIENT_HOME";
    public static final String PORTABLE_DIR = "deer-client-portable";

    private DirectoryResolver() {}

    public static AppDirectories resolve() {
        return resolve(OperatingSystem.current(), System.getenv(), Path.of(System.getProperty("user.home")),
                Optional.ofNullable(System.getProperty(HOME_PROPERTY)),
                Optional.ofNullable(System.getProperty("jpackage.app-path")).map(Path::of));
    }

    static AppDirectories resolve(OperatingSystem os, Map<String, String> env, Path home,
            Optional<String> homeProperty, Optional<Path> launcher) {
        Optional<Path> portable = homeProperty.filter(s -> !s.isBlank()).map(Path::of)
                .or(() -> Optional.ofNullable(env.get(HOME_ENV)).filter(s -> !s.isBlank()).map(Path::of))
                .or(() -> launcher.flatMap(DirectoryResolver::portableNear));
        if (portable.isPresent()) {
            Path root = portable.get().toAbsolutePath();
            return new AppDirectories(root.resolve("config"), root.resolve("data"), root.resolve("cache"),
                    root.resolve("logs"), true);
        }
        return switch (os) {
            case WINDOWS -> {
                Path roaming = envPath(env, "APPDATA").orElse(home.resolve("AppData").resolve("Roaming"));
                Path local = envPath(env, "LOCALAPPDATA").orElse(home.resolve("AppData").resolve("Local"));
                yield new AppDirectories(roaming.resolve(APP), local.resolve(APP).resolve("data"),
                        local.resolve(APP).resolve("cache"), local.resolve(APP).resolve("logs"), false);
            }
            case MACOS -> {
                Path library = home.resolve("Library");
                Path support = library.resolve("Application Support").resolve(APP);
                yield new AppDirectories(support.resolve("config"), support.resolve("data"),
                        library.resolve("Caches").resolve(APP), library.resolve("Logs").resolve(APP), false);
            }
            case LINUX, OTHER -> {
                // XDG parte da $HOME. Java prende user.home dal database degli
                // utenti e ignora $HOME: quando sono diversi vale l'ambiente,
                // come per ogni altro programma del desktop.
                Path base = envPath(env, "HOME").filter(Path::isAbsolute).orElse(home);
                yield new AppDirectories(
                        xdg(env, "XDG_CONFIG_HOME", base.resolve(".config")).resolve(APP),
                        xdg(env, "XDG_DATA_HOME", base.resolve(".local/share")).resolve(APP),
                        xdg(env, "XDG_CACHE_HOME", base.resolve(".cache")).resolve(APP),
                        xdg(env, "XDG_STATE_HOME", base.resolve(".local/state")).resolve(APP).resolve("logs"),
                        false);
            }
        };
    }

    /**
     * La cartella portatile accanto all'applicazione. L'eseguibile di
     * jpackage sta più in basso dell'applicazione che l'utente vede:
     * {@code deer-client.exe} nella cartella dell'app su Windows,
     * {@code bin/} su Linux, {@code deer-client.app/Contents/MacOS/} su macOS.
     * Si risale quindi al massimo di tre livelli dalla cartella dell'eseguibile.
     */
    static Optional<Path> portableNear(Path launcher) {
        Path dir = launcher.toAbsolutePath().getParent();
        for (int level = 0; dir != null && level <= 3; level++, dir = dir.getParent()) {
            Path candidate = dir.resolve(PORTABLE_DIR);
            if (Files.isDirectory(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static Optional<Path> envPath(Map<String, String> env, String name) {
        return Optional.ofNullable(env.get(name)).filter(s -> !s.isBlank()).map(Path::of);
    }

    /** XDG accetta solo percorsi assoluti: uno relativo si ignora, come dice la specifica. */
    private static Path xdg(Map<String, String> env, String name, Path fallback) {
        return envPath(env, name).filter(Path::isAbsolute).orElse(fallback);
    }
}

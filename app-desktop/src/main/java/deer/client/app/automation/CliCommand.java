package deer.client.app.automation;

import deer.client.platform.common.DirectoryResolver;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Il comando che esegue Deer Client da riga di comando, per i job del
 * sistema: il lanciatore dell'applicazione installata, o la JVM con il class
 * path corrente se l'applicazione gira da Gradle o da un JAR. Non contiene
 * mai segreti: la CLI li legge dal portachiavi del sistema.
 */
public final class CliCommand {
    private CliCommand() {}

    /** Il programma e gli argomenti fino a {@code --cli} incluso. */
    public static List<String> base() {
        Optional<String> launcher = Optional.ofNullable(System.getProperty("jpackage.app-path"));
        List<String> out = new ArrayList<>();
        if (launcher.isPresent()) {
            out.add(launcher.get());
        } else {
            out.add(Path.of(System.getProperty("java.home"), "bin", isWindows() ? "javaw.exe" : "java").toString());
            // Il job può partire da un'altra cartella e senza l'ambiente del client.
            var dirs = DirectoryResolver.resolve();
            if (dirs.portable()) {
                out.add("-D" + DirectoryResolver.HOME_PROPERTY + "=" + dirs.config().getParent());
            }
            out.add("-cp");
            out.add(System.getProperty("java.class.path"));
            out.add("deer.client.app.Launcher");
        }
        out.add("--cli");
        return out;
    }

    /** Il comando che esegue un'attività. */
    public static List<String> runTask(String task, boolean yesIKnow) {
        List<String> out = new ArrayList<>(base());
        out.addAll(List.of("run", "--task", task));
        if (yesIKnow) {
            out.add("--yes-i-know");
        }
        return out;
    }

    /** Il comando che esegue un insieme di regole di qualità. */
    public static List<String> runQuality(String ruleSet) {
        List<String> out = new ArrayList<>(base());
        out.addAll(List.of("run", "--quality", ruleSet));
        return out;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
    }
}

package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.core.perf.PerfTrace;
import deer.client.db.DatabasePlugin;
import deer.client.engine.plugins.ExternalPlugin;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.stage.FileChooser;
import javafx.stage.Window;

/**
 * Raccoglie dall'applicazione ciò che va nel {@link DiagnosticsReport} e lo
 * salva dove sceglie l'utente. Non manda nulla da nessuna parte.
 */
public final class Diagnostics {
    private Diagnostics() {}

    /** Il contenuto del rapporto per questa applicazione. */
    public static DiagnosticsReport.Contents contents(AppContext app, Throwable crash) {
        List<String> system = new ArrayList<>();
        system.add("sistema: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                + System.getProperty("os.arch"));
        system.add("java: " + Runtime.version() + " (" + System.getProperty("java.vendor") + ", "
                + System.getProperty("java.vm.name") + ")");
        system.add("javafx: " + System.getProperty("javafx.runtime.version", "?"));
        system.addAll(GraphicsStatus.describe());
        system.add("lingua: " + Locale.getDefault() + " · interfaccia: " + I18n.locale());
        system.add("memoria: " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB massimo, "
                + Runtime.getRuntime().availableProcessors() + " processori");
        List<String> plugins = new ArrayList<>();
        List<Path> settings = new ArrayList<>();
        Path logs = null;
        if (app != null) {
            system.add("portatile: " + app.platform().directories().portable());
            for (DatabasePlugin p : app.plugins().all()) {
                plugins.add(p.id() + " · " + p.displayName() + (app.plugins().isExternal(p.id()) ? " · esterno" : ""));
            }
            for (ExternalPlugin e : app.plugins().external()) {
                plugins.add("file " + e.file() + " · " + e.id() + " " + e.version() + " · " + e.status()
                        + (e.reason() == null ? "" : " · " + e.reason()));
            }
            Path config = app.platform().directories().config();
            settings.add(config.resolve("settings.json"));
            settings.add(config.resolve("shell.json"));
            settings.add(config.resolve("plugins.json"));
            logs = app.platform().directories().logs();
        }
        return new DiagnosticsReport.Contents(AppContext.version(), system, plugins, logs, settings,
                ErrorLog.events(), crash == null ? "" : stackTrace(crash));
    }

    /** La pila di un'eccezione, come testo. */
    public static String stackTrace(Throwable t) {
        StringWriter w = new StringWriter();
        t.printStackTrace(new PrintWriter(w));
        return w.toString();
    }

    /**
     * Chiede dove salvare il rapporto e lo scrive, fuori dal thread JavaFX:
     * legge e comprime i log.
     *
     * @param app {@code null} se l'errore è arrivato prima dell'applicazione
     */
    public static void save(AppContext app, Throwable crash, Window owner) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("diag.saveTitle"));
        chooser.setInitialFileName("deer-client-diagnostica-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".zip");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("ZIP", "*.zip"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, owner == null ? Fx.owner() : owner);
        if (f == null) {
            return;
        }
        DiagnosticsReport.Contents contents = contents(app, crash);
        files(app).show(I18n.t("diag.title"), f.toPath(), () -> {
            DiagnosticsReport.write(f.toPath(), contents);
            return f.getAbsolutePath();
        }, written -> Fx.info(I18n.t("diag.title"), I18n.t("diag.saved", written)));
    }

    private static FileWork files(AppContext app) {
        return app == null ? FileWork.alone() : app.fileWork();
    }

    /**
     * Chiede dove salvare le fasi delle esecuzioni dell'ultimo minuto
     * ({@link PerfTrace}) e le scrive in JSON: tempi, impronte e prime parole,
     * mai testo SQL, valori o connessioni. Serve solo con
     * {@code -Ddeerclient.perf=on} (o {@code jfr}): spento, la voce non si vede.
     */
    public static void savePerf(AppContext app, Window owner) {
        String json = PerfTrace.exportJson(Duration.ofMinutes(1));
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("diag.perfSaveTitle"));
        chooser.setInitialFileName("deer-client-fasi-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, owner == null ? Fx.owner() : owner);
        if (f == null) {
            return;
        }
        files(app).write(I18n.t("diag.title"), f.toPath(), json,
                () -> Fx.info(I18n.t("diag.title"), I18n.t("diag.perfSaved", f.getAbsolutePath())));
    }
}

package deer.client.app;

import deer.client.app.automation.Notifications;
import java.io.IOException;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** L'applicazione JavaFX. */
public final class DeerClientApp extends Application {
    private static final Logger LOG = LoggerFactory.getLogger(DeerClientApp.class);
    /**
     * Con questa proprietà a {@code true} l'app si chiude da sola appena la
     * prima finestra è disegnata, dopo aver scritto {@link #FIRST_FRAME} sullo
     * standard output: serve alle prove e alle misure dell'avvio (task
     * {@code cdsCheck} e {@code aotCache}).
     */
    static final String AOT_TRAINING = "deerclient.aot.addestramento";
    /** La riga che segna la prima finestra disegnata, nella corsa di addestramento. */
    static final String FIRST_FRAME = "Deer Client: prima finestra disegnata";

    private AppContext app;
    /** Perché i servizi non si sono preparati: lo dice {@link #start}, che può aprire una finestra. */
    private IOException startFailure;

    /**
     * Gira fuori dal thread JavaFX, prima di {@link #start}: qui si aspettano i
     * file che servono alla finestra, e il thread JavaFX non li aspetta.
     */
    @Override
    public void init() {
        // I servizi si stanno ancora preparando su un altro thread: intanto il thread JavaFX carica ciò
        // che la finestra userà comunque, e che non dipende da loro.
        Platform.runLater(() -> {
            StartupTrace.mark("toolkit");
            warmUp();
        });
        try {
            app = prepare();
        } catch (IOException e) {
            startFailure = e;
        }
    }

    /** I servizi pronti per la finestra: i file che le servono sono già letti. Non va sul thread JavaFX. */
    static AppContext prepare() throws IOException {
        AppContext ready = EarlyContext.take();
        MainWindowExtras.preload(ready);
        Notifications.restore(ready.platform().directories().data(), ready.writes(), ready.ownsSession());
        I18n.init(ready.settings().language());
        // I commenti del SQL generato dai moduli nella lingua dell'interfaccia; la riga di comando resta in italiano.
        deer.client.db.SqlComment.setWords(ExplanationTexts::text);
        // Pianificatore e crescita. La traccia JDBC l'ha già installata AppContext.
        deer.client.app.automation.Automation.start(ready);
        return ready;
    }

    @Override
    public void start(Stage stage) {
        if (startFailure != null) {
            LOG.error("Avvio non riuscito", startFailure);
            I18n.init("");
            deer.client.app.ui.JavaFxTexts.install();
            Fx.error("Deer Client", I18n.t("app.startFailed", Fx.message(startFailure)));
            Platform.exit();
            return;
        }
        FramePacing.install();
        // Il cane da guardia del thread JavaFX, solo se chiesto (deerclient.fxwatchdog o deerclient.perf).
        PerfFrames.startWatchdog(false);
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            LOG.error("Errore non gestito nel thread {}", t.getName(), e);
            // Una finestra con i dettagli e «Salva rapporto»: nulla viene inviato.
            Fx.later(() -> deer.client.app.shell.CrashDialog.show(app, e));
        });
        MainWindow window = new MainWindow(app, stage);
        StartupTrace.mark("finestra");
        Fx.setOwner(stage);
        stage.getIcons().setAll(deer.client.app.ui.AppIcons.all());
        stage.setScene(window.scene());
        deer.client.app.shell.WindowFit.toScreen(stage);
        stage.setMaximized(app.settings().maximized());
        stage.setOnCloseRequest(e -> {
            // Una registrazione accesa sul server si spegne prima di chiudere le connessioni.
            if (deer.client.app.events.EventRecordings.stopBeforeClosing(() -> stage.fireEvent(
                    new javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)))) {
                e.consume();
            } else if (deer.client.app.tools.TraceRecordings.stopBeforeClosing(app, () -> stage.fireEvent(
                    new javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST)))) {
                e.consume();
            } else if (!window.close()) {
                e.consume();
            }
        });
        stage.show();
        if (app.settingsUnreadable()) {
            Notifications.notify(Notifications.Level.WARNING, I18n.t("app.settingsUnreadable"),
                    I18n.t("app.settingsDefaults"));
        }
        deer.client.app.shell.GraphicsStatus.warnIfSoftware();
        if (Boolean.getBoolean(AOT_TRAINING)) {
            // L'addestramento dell'archivio AOT misura solo l'avvio: alla prima finestra disegnata esce.
            exitAfterFirstFrame(stage);
            return;
        }
        StartupTrace.shown(stage.getScene());
        window.restoreWorkspace();
        window.acceptFileDrops();
        window.openFromOutside(StartArguments.parse(getParameters().getRaw(), java.nio.file.Path.of("")));
        if (app.platform().os() == deer.client.platform.OperatingSystem.MACOS) {
            MacOpenFiles.install(paths -> Platform.runLater(() -> {
                stage.setIconified(false);
                stage.toFront();
                window.openFromOutside(new StartArguments(
                        paths.stream().map(java.nio.file.Path::of).toList(), null, null, java.util.List.of()));
            }));
        }
        SingleInstance.listen(app.platform().directories().data(), lines -> Platform.runLater(() -> {
            stage.setIconified(false);
            stage.toFront();
            window.openFromOutside(StartArguments.parse(lines, java.nio.file.Path.of("")));
        }));
        app.connections().recoveryProblem().ifPresent(problem ->
                Fx.error(I18n.t("conn.title"), ExplanationTexts.text(problem)));
        if (app.settingsBackup() != null) {
            Notifications.notify(Notifications.Level.WARNING, I18n.t("prefs.title"),
                    I18n.t("prefs.recovery.saved", app.settingsBackup()));
        } else if (!app.settingsWritable()) {
            Notifications.notify(Notifications.Level.WARNING, I18n.t("prefs.title"),
                    I18n.t("prefs.recovery.blocked"));
        }
        remindPlans();
        // Le cartelle delle finestre di scelta si controllano a finestra disegnata: l'avvio non le aspetta.
        Fx.afterFrame(() -> deer.client.app.shell.FileDialogs.refresh());
        // Solo se la build ha un feed, l'utente non l'ha spento e non è già stato fatto oggi.
        deer.client.app.tools.UpdateDialog.checkAtStartup(app);
    }

    /** Il promemoria dei piani fissati arrivati alla data del controllo, letto fuori dal thread JavaFX. */
    private void remindPlans() {
        var notes = new deer.client.app.admin.PlanNotes(app.platform().directories().data());
        Fx.on(java.util.concurrent.CompletableFuture.supplyAsync(() -> notes.due(java.time.LocalDate.now())),
                due -> {
                    if (!due.isEmpty()) {
                        String list = due.stream().map(n -> app.connections().byId(n.connectionId())
                                .map(c -> c.name()).orElse(n.connectionId()) + ": " + n.queryId() + "/" + n.planId())
                                .collect(java.util.stream.Collectors.joining(", "));
                        Notifications.notify(Notifications.Level.WARNING, I18n.t("plans.title"),
                                I18n.t("plans.reminder", due.size(), list));
                    }
                }, e -> LOG.warn("Note dei piani non lette: {}", e.getMessage()));
    }

    /** Il font predefinito, lo stile dei controlli e il primo suggerimento: li paga una volta il primo che li usa. */
    private static void warmUp() {
        javafx.scene.text.Font.getDefault();
        new javafx.scene.control.Button().setTooltip(new javafx.scene.control.Tooltip());
    }

    @Override
    public void stop() {
        deer.client.app.automation.Automation.stop();
        // Anche uscendo senza passare dalla chiusura della finestra principale.
        deer.client.app.events.EventRecordings.stopNow();
        if (app != null) {
            deer.client.app.tools.TraceRecordings.stopNow(app);
            app.close();
        }
        if (Boolean.getBoolean(AOT_TRAINING)) {
            // L'archivio si scrive all'uscita della JVM: nessun thread rimasto deve tenerla in vita.
            System.exit(0);
        }
    }

    private static void exitAfterFirstFrame(Stage stage) {
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            stage.getScene().removePostLayoutPulseListener(listener[0]);
            System.out.println(FIRST_FRAME);
            System.out.flush();
            Platform.runLater(Platform::exit);
        };
        stage.getScene().addPostLayoutPulseListener(listener[0]);
    }
}

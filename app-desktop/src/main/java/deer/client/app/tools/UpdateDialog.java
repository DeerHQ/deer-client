package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.OpenWindows;
import deer.client.updater.CheckResult;
import deer.client.updater.Installer;
import deer.client.updater.PackageKind;
import deer.client.updater.PackageManagers;
import deer.client.updater.Update;
import deer.client.updater.UpdateConfig;
import deer.client.updater.UpdateService;
import deer.client.updater.Updater;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gli aggiornamenti firmati: controllo, download con verifica e
 * installazione, ognuno solo dopo un clic. Senza feed e chiave nella build la
 * finestra lo dice e non usa la rete. Il lavoro sta nel modulo
 * {@code updater}; qui solo l'interfaccia.
 */
public final class UpdateDialog {
    private static final Logger LOG = LoggerFactory.getLogger(UpdateDialog.class);

    private UpdateDialog() {}

    /** Il servizio degli aggiornamenti di questa build e di questa installazione. */
    public static UpdateService service(AppContext app) {
        Updater updater = Updater.of(UpdateConfig.fromResources(), Installer.Installation.current().preferred(),
                app.platform().directories().data().resolve("updates"));
        return new UpdateService(updater, app.platform().directories().config(), Clock.systemUTC());
    }

    /** Apre la finestra e cerca subito gli aggiornamenti (menu Aiuto). */
    public static void show(AppContext app) {
        if (!OpenWindows.front(UpdateDialog.class)) {
            new View(app, service(app)).open(null);
        }
    }

    /**
     * Il controllo automatico all'avvio: se è acceso e non è già stato fatto
     * nelle ultime 24 ore. Apre la finestra solo se c'è una versione nuova;
     * un errore finisce nel log, senza disturbare.
     */
    public static void checkAtStartup(AppContext app) {
        UpdateService service = service(app);
        if (app.policy().forbidUpdateCheck() || !service.configured()) {
            return;
        }
        // Se tocca lo decide checkAutomatically, che legge il file fuori dal thread JavaFX.
        CompletableFuture.supplyAsync(() -> {
            try {
                return service.checkAutomatically();
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background()).whenComplete((result, error) -> {
            if (error != null) {
                LOG.warn("Controllo automatico degli aggiornamenti non riuscito: {}", Fx.message(error));
            } else if (result.isPresent() && result.get() instanceof CheckResult.Available a) {
                Fx.later(() -> new View(app, service).open(a.update()));
            }
        });
    }

    /** La finestra, con il suo stato. */
    private static final class View {
        private final AppContext app;
        private final UpdateService service;
        private final Label status = new Label();
        private final Label details = new Label();
        private final TextArea notes = new TextArea();
        private final ProgressBar bar = new ProgressBar(0);
        private final Button check = new Button(I18n.t("updates.checkAgain"));
        private final Button download = new Button(I18n.t("updates.download"));
        private final Button install = new Button(I18n.t("updates.install"));
        private final Button skip = new Button(I18n.t("updates.skip"));
        private final AtomicReference<Update> update = new AtomicReference<>();
        private final AtomicReference<Path> verified = new AtomicReference<>();

        /** Il comando del gestore di pacchetti che ha installato l'app, se c'è: allora non si scarica niente. */
        private final CompletableFuture<java.util.Optional<String>> manager;
        private final Button copy = new Button(I18n.t("updates.copyCommand"));

        View(AppContext app, UpdateService service) {
            this.app = app;
            this.service = service;
            this.manager = CompletableFuture.supplyAsync(PackageManagers::command, app.background());
        }

        private boolean forbidden() {
            return app.policy().forbidUpdateCheck();
        }

        void open(Update found) {
            Label current = new Label(I18n.t("updates.current", service.updater().config().currentVersion()));
            current.getStyleClass().add("tool-title");
            status.setWrapText(true);
            details.setWrapText(true);
            notes.setEditable(false);
            notes.setWrapText(true);
            notes.setPrefRowCount(8);
            notes.setPromptText(I18n.t("updates.notes"));
            bar.setMaxWidth(Double.MAX_VALUE);
            for (javafx.scene.Node n : java.util.List.of(bar, details, notes, download, install, skip, copy)) {
                n.managedProperty().bind(n.visibleProperty());
            }
            Button close = new Button(I18n.t("updates.close"));
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            copy.setVisible(false);
            HBox buttons = new HBox(8, check, spacer, copy, skip, download, install, close);
            VBox root = new VBox(10, current, status, details, notes, bar, buttons);
            VBox.setVgrow(notes, Priority.ALWAYS);
            root.setPadding(new Insets(12));
            Stage stage = ToolWindow.open(I18n.t("updates.title"), root, 620, 420);
            OpenWindows.opened(stage, UpdateDialog.class);
            close.setOnAction(e -> stage.close());
            check.setOnAction(e -> check());
            download.setOnAction(e -> download());
            install.setOnAction(e -> install());
            skip.setOnAction(e -> {
                Update u = update.get();
                if (u != null) {
                    CompletableFuture<Void> saved = CompletableFuture.runAsync(() -> {
                        try {
                            service.skip(u.version());
                        } catch (java.io.IOException x) {
                            throw new java.io.UncheckedIOException(x);
                        }
                    }, app.background());
                    Fx.on(saved, done -> stage.close(), x -> show(I18n.t("updates.failed") + ": " + Fx.message(x), false));
                }
            });
            if (forbidden()) {
                show(I18n.t("updates.forbidden"), false);
                check.setDisable(true);
            } else if (!service.configured()) {
                show(I18n.t("updates.notConfigured"), false);
                check.setDisable(true);
            } else if (found != null) {
                showAvailable(found);
            } else {
                check();
            }
        }

        private void show(String text, boolean busy) {
            status.setText(text);
            bar.setVisible(busy || verified.get() != null);
            bar.setProgress(busy ? ProgressBar.INDETERMINATE_PROGRESS : verified.get() != null ? 1 : 0);
            details.setVisible(update.get() != null);
            notes.setVisible(update.get() != null);
            download.setVisible(update.get() != null);
            download.setDisable(busy || verified.get() != null);
            install.setVisible(update.get() != null);
            skip.setVisible(update.get() != null);
            skip.setDisable(busy);
            install.setDisable(busy || verified.get() == null);
            check.setDisable(busy || forbidden() || !service.configured());
        }

        private void check() {
            update.set(null);
            verified.set(null);
            show(I18n.t("updates.checking"), true);
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    return service.checkNow();
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, app.background()), result -> {
                switch (result) {
                    case CheckResult.NotConfigured n -> show(I18n.t("updates.notConfigured"), false);
                    case CheckResult.UpToDate u -> show(I18n.t("updates.upToDate"), false);
                    case CheckResult.Available a -> showAvailable(a.update());
                }
            }, e -> show(I18n.t("updates.failed") + ": " + Fx.message(e), false));
        }

        private void showAvailable(Update u) {
            update.set(u);
            verified.set(null);
            String kind = u.kind() == PackageKind.PORTABLE ? I18n.t("updates.kindPortable")
                    : I18n.t("updates.kindInstaller");
            String size = String.format(Locale.ROOT, "%.1f", u.entry().size() / (1024.0 * 1024.0));
            details.setText((u.date() == null ? "" : I18n.t("updates.released", u.date()) + "\n")
                    + I18n.t("updates.size", size, kind) + "\n" + u.entry().fileName());
            notes.setText(u.notes());
            show(I18n.t("updates.available", u.version()), false);
            // Finché non si sa come è installata l'app, niente download.
            download.setDisable(true);
            Fx.on(manager, command -> {
                if (command.isEmpty()) {
                    download.setDisable(verified.get() != null);
                    return;
                }
                download.setVisible(false);
                install.setVisible(false);
                details.setText(I18n.t("updates.managed", command.get()));
                copy.setVisible(true);
                copy.setOnAction(e -> {
                    var content = new javafx.scene.input.ClipboardContent();
                    content.putString(command.get());
                    javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
                });
            }, e -> download.setDisable(false));
        }

        private void download() {
            Update u = update.get();
            if (u == null) {
                return;
            }
            show(I18n.t("updates.downloading"), true);
            bar.setProgress(0);
            long size = Math.max(1, u.entry().size());
            CompletableFuture<Path> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return service.updater().download(u, n -> Fx.later(() -> bar.setProgress((double) n / size)));
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, app.background());
            Fx.on(app.tasks().track(I18n.t("updates.downloading"), future), file -> {
                verified.set(file);
                show(verifiedText(), false);
            }, e -> show(I18n.t("updates.failed") + ": " + Fx.message(e), false));
        }

        private String verifiedText() {
            return I18n.t(service.updater().unsigned() ? "updates.verifiedHash" : "updates.verified");
        }

        private void install() {
            Update u = update.get();
            Path file = verified.get();
            if (u == null || file == null) {
                return;
            }
            Installer.Installation here = Installer.Installation.current();
            boolean portable = u.kind() == PackageKind.PORTABLE && here.portableRoot().isPresent();
            String confirm = portable
                    ? I18n.t("updates.confirmPortable", u.version(), Installer.portableTarget(here.portableRoot().get(), u))
                    : I18n.t("updates.confirmInstaller", u.version(), file);
            if (u.kind() == PackageKind.PORTABLE && !portable) {
                show(I18n.t("updates.noPortableHere", file), false);
                return;
            }
            if (!Fx.confirm(I18n.t("updates.install"), confirm)) {
                return;
            }
            show(I18n.t("updates.installing"), true);
            Fx.on(CompletableFuture.supplyAsync(() -> {
                try {
                    if (portable) {
                        return Installer.unpackPortable(file, here.portableRoot().get(), u);
                    }
                    Installer.openInstaller(file, u);
                    return file;
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, app.background()), target -> {
                show(verifiedText(), false);
                install.setDisable(true);
                Fx.info(I18n.t("updates.title"), portable
                        ? I18n.t("updates.portableDone", u.version(), target,
                                here.portableRoot().get().resolve(Installer.PORTABLE_DIR))
                        : I18n.t("updates.installerOpened"));
            }, e -> show(I18n.t("updates.failed") + ": " + Fx.message(e), false));
        }
    }
}

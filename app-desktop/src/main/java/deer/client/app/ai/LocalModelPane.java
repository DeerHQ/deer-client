package deer.client.app.ai;

import deer.client.ai.local.LlamaEngine;
import deer.client.ai.local.LocalAi;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import java.io.IOException;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * La sezione «Scarica modello» delle preferenze AI, per il modello di
 * Deer Client sul computer: che cosa c'è, il download con l'avanzamento e
 * l'annullamento, la cancellazione. Il download continua anche a preferenze
 * chiuse e si vede tra le attività; la sezione, riaperta, lo ritrova.
 */
public final class LocalModelPane {
    // Un solo download alla volta per tutta l'applicazione; le proprietà si toccano solo sul thread JavaFX.
    private static final DoubleProperty PROGRESS = new SimpleDoubleProperty(0);
    private static final StringProperty PROGRESS_TEXT = new SimpleStringProperty("");
    private static final AtomicBoolean CANCEL = new AtomicBoolean();
    private static CompletableFuture<Void> download;
    /** Come {@link #download}, ma finisce sul thread JavaFX, quando l'esito si può già mostrare. */
    private static CompletableFuture<Void> outcome;
    private static CompletableFuture<Void> removal;
    private static String lastError = "";

    private final AppContext app;
    private final Function<LocalAi, LocalAi.Status> look;
    private final Optional<LocalAi> local = LocalAi.shared();
    private final VBox root = new VBox(8);
    private final Label status = new Label();
    private final ProgressBar bar = new ProgressBar();
    private final Label barText = new Label();
    private final Button get = new Button(I18n.t("ai.local.download"));
    private final Button cancel = new Button(I18n.t("ai.local.cancel"));
    private final Button remove = new Button(I18n.t("ai.local.remove"));

    public LocalModelPane(AppContext app) {
        this(app, LocalAi::status);
    }

    /** @param look che cosa c'è sul disco: si chiede in sottofondo */
    LocalModelPane(AppContext app, Function<LocalAi, LocalAi.Status> look) {
        this.app = app;
        this.look = look;
        Label title = new Label(I18n.t("ai.local.title", local.map(l -> l.model().id()).orElse("deer-ai-sql")));
        title.getStyleClass().add("section-title");
        Label about = new Label(I18n.t("ai.local.about"));
        about.setWrapText(true);
        about.setMaxWidth(460);
        about.getStyleClass().add("prefs-hint");
        status.setWrapText(true);
        status.setMaxWidth(460);
        bar.setPrefWidth(300);
        bar.progressProperty().bind(PROGRESS);
        barText.textProperty().bind(PROGRESS_TEXT);
        barText.getStyleClass().add("muted");
        get.setOnAction(e -> download());
        cancel.setOnAction(e -> cancelDownload());
        remove.setOnAction(e -> remove());
        root.getChildren().addAll(title, about, status, new HBox(8, bar, barText), new HBox(8, get, cancel, remove));
        root.getStyleClass().add("local-model");
        downloading().ifPresent(this::refreshAfter);
        refresh();
    }

    public Node node() {
        return root;
    }

    /**
     * Ridisegna lo stato: subito quello che si sa, poi quello che c'è sul disco,
     * che si guarda in sottofondo.
     */
    void refresh() {
        show(local.flatMap(LocalAi::known));
        local.ifPresent(l -> Fx.onWhileAlive(CompletableFuture.supplyAsync(() -> look.apply(l), app.background()), this,
                (pane, s) -> pane.show(pane.local.flatMap(LocalAi::known)), (pane, e) -> pane.failed(e)));
    }

    private void failed(Throwable e) {
        status.setText("✗ " + Fx.message(e));
    }

    private void show(Optional<LocalAi.Status> known) {
        boolean busy = download != null && !download.isDone();
        bar.setVisible(busy);
        bar.setManaged(busy);
        barText.setVisible(busy);
        barText.setManaged(busy);
        cancel.setVisible(busy);
        cancel.setManaged(busy);
        if (local.isEmpty()) {
            status.setText(I18n.t("ai.local.unavailable"));
            get.setDisable(true);
            remove.setDisable(true);
            return;
        }
        if (known.isEmpty() || removal != null && !removal.isDone()) {
            status.setText(I18n.t("ai.local.looking"));
            get.setDisable(true);
            remove.setDisable(true);
            return;
        }
        LocalAi.Status s = known.get();
        StringBuilder text = new StringBuilder();
        if (!s.supported()) {
            text.append(I18n.t("ai.local.unsupported",
                    LlamaEngine.platform(System.getProperty("os.name"), System.getProperty("os.arch"))));
        } else if (s.ready()) {
            text.append(I18n.t(s.running() ? "ai.local.running" : "ai.local.ready"));
        } else {
            text.append(I18n.t("ai.local.missing", size(s.missingBytes())));
        }
        s.externalServer().ifPresent(p -> text.append('\n').append(I18n.t(s.engineReady() ? "ai.local.external"
                : "ai.local.externalMissing", p)));
        if (!busy && !lastError.isEmpty()) {
            text.append('\n').append(lastError);
        }
        status.setText(text.toString());
        get.setDisable(busy || !s.supported() || s.missingBytes() == 0);
        remove.setDisable(busy || (!s.modelReady() && !s.engineReady()) || s.externalServer().isPresent()
                && !s.modelReady());
    }

    private void download() {
        LocalAi l = local.orElse(null);
        // Il pulsante si accende quando si sa che cosa manca; il download guarda di nuovo il disco.
        LocalAi.Status s = local.flatMap(LocalAi::known).orElse(null);
        if (l == null || s == null || downloading().isPresent()) {
            return;
        }
        // La finestra delle preferenze, che è modale: con la principale come proprietaria la domanda finirebbe dietro.
        offer(app, l, s, owner()).ifPresent(this::refreshAfter);
        refresh();
    }

    private void refreshAfter(CompletableFuture<Void> end) {
        Fx.onWhileAlive(end, this, (pane, done) -> pane.refresh(), (pane, e) -> pane.refresh());
    }

    /** Lo scaricamento in corso, che finisce sul thread JavaFX; vuoto se non ce n'è uno. */
    public static Optional<CompletableFuture<Void>> downloading() {
        return outcome == null || outcome.isDone() ? Optional.empty() : Optional.of(outcome);
    }

    /** L'avanzamento dello scaricamento in corso, da mostrare. */
    public static ObservableValue<String> progressText() {
        return PROGRESS_TEXT;
    }

    /** Ferma lo scaricamento in corso, se c'è. */
    public static void cancelDownload() {
        CANCEL.set(true);
    }

    /**
     * Dice che cosa si scarica, da dove e con quale licenza, chiede il
     * consenso e, solo con un sì, comincia. Sul thread JavaFX, senza uno
     * scaricamento già in corso.
     *
     * @param s che cosa manca
     * @param owner la finestra sopra cui mostrare la domanda
     * @return lo scaricamento, che finisce sul thread JavaFX; vuoto se l'utente ha detto di no
     */
    public static Optional<CompletableFuture<Void>> offer(AppContext app, LocalAi l, LocalAi.Status s,
            Window owner) {
        StringBuilder what = new StringBuilder("• ").append(I18n.t("ai.local.confirmModel", l.model().id(),
                size(s.modelReady() ? 0 : l.model().size())));
        if (!s.engineReady() && s.externalServer().isEmpty() && l.build().isPresent()) {
            what.append("\n• ").append(I18n.t("ai.local.confirmEngine", LlamaEngine.VERSION,
                    size(l.build().get().size())));
        }
        if (!confirm(owner, I18n.t("ai.local.confirmTitle"), I18n.t("ai.local.confirm", what.toString()))) {
            return Optional.empty();
        }
        CANCEL.set(false);
        lastError = "";
        PROGRESS.set(0);
        PROGRESS_TEXT.set("");
        AtomicLong lastShown = new AtomicLong();
        CompletableFuture<Void> task = CompletableFuture.runAsync(() -> {
            try {
                l.install((step, done, total) -> {
                    long now = System.nanoTime();
                    if (now - lastShown.get() < 200_000_000L && done < total) {
                        return;
                    }
                    lastShown.set(now);
                    String text = switch (step) {
                        case ENGINE -> I18n.t("ai.local.progressEngine", size(done), size(total));
                        case MODEL -> I18n.t("ai.local.progressModel", size(done), size(total));
                        case CHECK -> I18n.t("ai.local.progressCheck");
                    };
                    double fraction = total == 0 ? 1 : (double) done / total;
                    Platform.runLater(() -> {
                        PROGRESS.set(fraction);
                        PROGRESS_TEXT.set(text);
                    });
                }, CANCEL::get);
            } catch (IOException e) {
                throw new CompletionException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            }
        }, r -> Thread.ofVirtual().name("deer-ai-download").start(r));
        download = task;
        CompletableFuture<Void> end = new CompletableFuture<>();
        outcome = end;
        // Annullare dall'elenco delle attività ferma anche il download.
        app.tasks().track(I18n.t("ai.local.task", l.model().id()), task).whenComplete((r, e) -> {
            if (e != null) {
                CANCEL.set(true);
            }
        });
        task.whenComplete((r, e) -> Platform.runLater(() -> {
            Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            if (cause instanceof CancellationException) {
                lastError = I18n.t("ai.local.cancelled");
            } else if (cause != null) {
                lastError = I18n.t("ai.local.failed", Fx.message(cause));
            }
            if (cause == null) {
                end.complete(null);
            } else {
                end.completeExceptionally(cause);
            }
        }));
        return Optional.of(end);
    }

    private void remove() {
        LocalAi l = local.orElse(null);
        if (l == null || !confirm(owner(), I18n.t("ai.local.remove"), I18n.t("ai.local.removeConfirm", l.model().id()))) {
            return;
        }
        get.setDisable(true);
        remove.setDisable(true);
        // Aspetta che il server si fermi e cancella centinaia di MB: in sottofondo.
        removal = CompletableFuture.runAsync(() -> {
            try {
                l.remove();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, app.background());
        // L'errore si mostra anche se nel frattempo le preferenze si sono chiuse.
        Fx.on(removal, done -> lastError = "", e -> Fx.error(I18n.t("ai.local.remove"), e));
        Fx.onWhileAlive(removal, this, (pane, done) -> pane.refresh(), (pane, e) -> pane.refresh());
    }

    /** La finestra di questa sezione. */
    private Window owner() {
        return root.getScene() == null ? Fx.owner() : root.getScene().getWindow();
    }

    /**
     * Una conferma sopra {@code owner}: dalle preferenze, con la finestra
     * principale come proprietaria, finirebbe dietro la loro finestra, che è
     * modale, e il pulsante sembrerebbe non fare nulla.
     */
    private static boolean confirm(Window owner, String title, String message) {
        javafx.scene.control.Alert alert = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.CONFIRMATION, message, javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        if (owner != null) {
            alert.initOwner(owner);
        }
        alert.setTitle(title);
        alert.setHeaderText(title);
        alert.getDialogPane().setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        // Come le altre conferme: il pulsante predefinito è «Annulla».
        ((Button) alert.getDialogPane().lookupButton(javafx.scene.control.ButtonType.OK)).setDefaultButton(false);
        ((Button) alert.getDialogPane().lookupButton(javafx.scene.control.ButtonType.CANCEL)).setDefaultButton(true);
        return alert.showAndWait().filter(b -> b == javafx.scene.control.ButtonType.OK).isPresent();
    }

    /** Una dimensione da leggere: MB sotto il gigabyte, GB con un decimale sopra. */
    static String size(long bytes) {
        Locale locale = Locale.getDefault();
        return bytes >= 1_000_000_000L ? String.format(locale, "%.1f GB", bytes / 1e9)
                : String.format(locale, "%d MB", Math.round(bytes / 1e6));
    }
}

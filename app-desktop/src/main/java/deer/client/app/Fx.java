package deer.client.app;

import deer.client.app.ui.A11y;
import deer.client.app.ui.ActiveWindow;
import java.lang.ref.WeakReference;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.Screen;
import javafx.stage.Window;

/** Piccoli aiuti per JavaFX: tornare sul thread dell'interfaccia, mostrare errori e conferme. */
public final class Fx {
    /** La finestra principale usata per ultima: vedi {@link #mainWindow()} e {@link #owner()}. */
    private static Window owner;

    private Fx() {}

    static void setOwner(Window window) {
        owner = window;
    }

    public static void later(Runnable r) {
        if (Platform.isFxApplicationThread()) {
            r.run();
        } else {
            Platform.runLater(r);
        }
    }

    /**
     * Esegue {@code r} sul thread dell'interfaccia dopo il prossimo fotogramma: quello che è
     * cambiato fin qui si è già vestito, misurato e disegnato. Serve a dividere un lavoro lungo
     * in pezzi tra i quali l'interfaccia risponde. Si chiama dal thread dell'interfaccia.
     */
    public static void afterFrame(Runnable r) {
        new javafx.animation.AnimationTimer() {
            private boolean drawn;

            @Override
            public void handle(long now) {
                // Il timer gira all'inizio di un fotogramma: solo al secondo giro il primo è finito.
                if (!drawn) {
                    drawn = true;
                    return;
                }
                stop();
                // Non qui dentro: il lavoro finirebbe nello stesso giro del CSS e del layout che provoca.
                Platform.runLater(r);
            }
        }.start();
    }

    /**
     * Esegue {@code r} appena finisce il prossimo fotogramma. {@link #afterFrame} ne lascia passare
     * un altro, vuoto se intanto non cambia niente: in un lavoro a passi sarebbe uno perso per passo.
     */
    public static void rightAfterFrame(Runnable r) {
        new javafx.animation.AnimationTimer() {
            @Override
            public void handle(long now) {
                stop();
                // Il primo runLater arriva dopo CSS e layout del fotogramma; il secondo lascia passare ciò
                // che intanto si è messo in coda, tasti compresi, così r non si attacca a quel layout.
                Platform.runLater(() -> Platform.runLater(r));
            }
        }.start();
    }

    /** Quando il future finisce, chiama uno dei due consumer sul thread dell'interfaccia. */
    public static <T> void on(CompletableFuture<T> future, Consumer<T> ok, Consumer<Throwable> error) {
        on(Fx::later, future, ok, error);
    }

    /** Come {@link #on}, con chi porta sul thread dell'interfaccia: nelle prove, senza JavaFX avviato. */
    public static <T> void on(Executor ui, CompletableFuture<T> future, Consumer<T> ok, Consumer<Throwable> error) {
        future.whenComplete((value, failure) -> ui.execute(() -> {
            if (failure == null) {
                ok.accept(value);
            } else {
                error.accept(unwrap(failure));
            }
        }));
    }

    /**
     * Come {@link #on}, per chi aspetta la lettura o la scrittura di un file o
     * archivio condiviso: finché il future non finisce, {@code window} è tenuta
     * solo con un riferimento debole, quindi chiusa non resta in memoria ad
     * aspettare un disco lento. Se nel frattempo è sparita, non si chiama
     * niente.
     *
     * <p>Vale se il resto non la tiene: {@code ok} ed {@code error} la ricevono
     * come argomento e non devono catturarla, e il lavoro del future non deve
     * catturare né lei né un suo pezzo. Aperta, la deve tenere qualcosa della sua
     * scena (un pulsante, un ascoltatore).
     */
    public static <W, T> void onWhileAlive(CompletableFuture<T> future, W window, BiConsumer<W, T> ok,
            BiConsumer<W, Throwable> error) {
        onWhileAlive(Fx::later, future, window, ok, error);
    }

    /** Come {@link #onWhileAlive}, con chi porta sul thread dell'interfaccia. */
    public static <W, T> void onWhileAlive(Executor ui, CompletableFuture<T> future, W window, BiConsumer<W, T> ok,
            BiConsumer<W, Throwable> error) {
        WeakReference<W> ref = new WeakReference<>(window);
        on(ui, future, value -> {
            W open = ref.get();
            if (open != null) {
                ok.accept(open, value);
            }
        }, failure -> {
            W open = ref.get();
            if (open != null) {
                error.accept(open, failure);
            }
        });
    }

    public static Throwable unwrap(Throwable t) {
        Throwable cur = t;
        while ((cur instanceof CompletionException || cur instanceof java.util.concurrent.ExecutionException)
                && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    public static String message(Throwable t) {
        Throwable e = unwrap(t);
        if (e instanceof deer.client.core.ReadOnlyMode.Refusal r) {
            return deer.client.app.readonly.ReadOnlyNotice.text(r.action());
        }
        var explanation = deer.client.core.Explanation.find(e);
        if (explanation.isPresent()) {
            return ExplanationTexts.text(explanation.get());
        }
        return e.getMessage() == null || e.getMessage().isBlank() ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** Vero se è un annullamento dell'utente: chi annulla lo sa già, e non si mostra. */
    public static boolean cancelled(Throwable t) {
        return deer.client.engine.ConnectCancelledException.is(t)
                || unwrap(t) instanceof java.util.concurrent.CancellationException;
    }

    /**
     * Mostra l'errore. Un'apertura di connessione annullata dall'utente non è
     * un errore: non si mostra.
     */
    public static void error(String title, Throwable t) {
        if (cancelled(t)) {
            return;
        }
        if (unwrap(t) instanceof deer.client.core.ReadOnlyMode.Refusal) {
            error(I18n.t("readonly.title"), message(t));
            return;
        }
        error(title, message(t));
    }

    public static void error(String title, String message) {
        later(() -> {
            Alert alert = new Alert(Alert.AlertType.ERROR);
            alert.initOwner(owner());
            alert.setTitle(title);
            alert.setHeaderText(title);
            TextArea area = textArea(message, I18n.t("access.errorDetails"));
            area.setPrefRowCount(Math.min(12, Math.max(3, message.split("\n").length + 1)));
            alert.getDialogPane().setContent(area);
            alert.showAndWait();
        });
    }

    public static void info(String title, String message) {
        Alert alert = infoAlert(title, message);
        fit(alert, owner);
        alert.showAndWait();
    }

    private static TextArea textArea(String text, String accessibleName) {
        TextArea area = A11y.name(new TextArea(text), accessibleName);
        area.setEditable(false);
        area.setWrapText(true);
        return area;
    }

    /**
     * Un testo che porterebbe la finestra oltre i due terzi dello schermo passa
     * in un'area che scorre, così i pulsanti si vedono sempre. Il resto
     * resta com'è. Lo schermo è quello di {@code window}, sopra cui si apre.
     */
    private static void fit(Alert alert, Window window) {
        DialogPane pane = alert.getDialogPane();
        pane.applyCss();
        Screen screen = window == null ? Screen.getPrimary()
                : Screen.getScreensForRectangle(window.getX(), window.getY(), window.getWidth(), window.getHeight())
                        .stream().findFirst().orElse(Screen.getPrimary());
        if (pane.prefHeight(pane.prefWidth(-1)) > screen.getVisualBounds().getHeight() * 2 / 3) {
            TextArea area = textArea(alert.getContentText(), alert.getTitle());
            area.setPrefRowCount(12);
            pane.setContent(area);
        }
    }

    /** Il messaggio di {@link #info}, da mostrare: per chi ne cambia il testo o i pulsanti. */
    public static Alert infoAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION, message, ButtonType.OK);
        alert.initOwner(owner());
        alert.setTitle(title);
        alert.setHeaderText(title);
        return alert;
    }

    /** Una conferma: vero solo con «OK». Il pulsante predefinito è «Annulla». */
    public static boolean confirm(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(owner());
        alert.setTitle(title);
        alert.setHeaderText(title);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(ButtonType.OK)).setDefaultButton(false);
        ((javafx.scene.control.Button) alert.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        fit(alert, owner);
        Optional<ButtonType> answer = alert.showAndWait();
        return answer.isPresent() && answer.get() == ButtonType.OK;
    }

    /**
     * Aspetta la scrittura di un documento prima di chiuderlo, senza fermare il
     * thread dell'interfaccia: con un disco lento compare un avviso con
     * «Annulla», che lascia tutto aperto, e «Chiudi senza aspettare», per un
     * file che non risponde. La scrittura continua in tutti e due i casi.
     *
     * @param done finisce sul thread dell'interfaccia
     * @param window la finestra sotto l'avviso
     * @return vero se l'utente chiude senza aspettare
     */
    public static boolean waitOrLeave(CompletableFuture<?> done, Window window, String title, String text) {
        if (done.isDone()) {
            return false;
        }
        ButtonType leave = new ButtonType(I18n.t("close.dontWait"));
        Alert waiting = new Alert(Alert.AlertType.INFORMATION, text, leave, ButtonType.CANCEL);
        ActiveWindow.closesItself(waiting);
        waiting.initOwner(window);
        waiting.setTitle(title);
        waiting.setHeaderText(title);
        fit(waiting, window);
        // Sempre con un giro in più: la chiusura deve arrivare a finestra aperta.
        Runnable release = whileHeld(done, waiting, alert -> Platform.runLater(alert::close));
        try {
            return waiting.showAndWait().filter(leave::equals).isPresent();
        } finally {
            release.run();
        }
    }

    /**
     * Alla fine di {@code done} passa {@code held} a {@code then}, se non è stato
     * lasciato. Il future può restare in coda quanto un disco fermo: dopo il
     * lascito non tiene più in memoria l'avviso e la finestra sotto.
     *
     * @return lascia {@code held}
     */
    static <T> Runnable whileHeld(CompletableFuture<?> done, T held, Consumer<? super T> then) {
        AtomicReference<T> reference = new AtomicReference<>(held);
        done.thenRun(() -> {
            T still = reference.get();
            if (still != null) {
                then.accept(still);
            }
        });
        return () -> reference.set(null);
    }

    /**
     * La finestra su cui si sta lavorando: sopra compaiono avvisi, conferme,
     * finestre di dialogo e scelta dei file. Da «Transazioni in sospeso» è
     * quella, non la principale.
     */
    public static Window owner() {
        return ActiveWindow.current().map(Window.class::cast).orElse(owner);
    }

    /**
     * La finestra principale usata per ultima. Possiede le finestre non
     * modali: quella da cui sono partite si può chiudere senza chiudere anche
     * loro.
     */
    public static Window mainWindow() {
        return owner;
    }

    /**
     * Alla comparsa della finestra dà il fuoco al campo da scrivere; il testo di un campo a una riga è
     * selezionato. Il fuoco si chiede dopo: {@code setOnShown} arriva prima della finestra, e poi la barra
     * dei pulsanti lo ridà a quello predefinito. Prende il posto di {@code setOnShown} del dialogo.
     */
    public static void focusOnShow(Dialog<?> dialog, Node field) {
        dialog.setOnShown(e -> Platform.runLater(() -> {
            field.requestFocus();
            if (field instanceof TextField line) {
                line.selectAll();
            }
        }));
    }

    /**
     * Ferma il cursore lampeggiante di un'area di testo quando non ha il
     * fuoco. In JavaFX 25 {@code TextAreaSkin} riaccende il lampeggio a ogni
     * spostamento del cursore, anche senza fuoco: un {@code appendText} su
     * un registro nascosto lo accende per sempre, e un'animazione in corso
     * fa ridisegnare la scena 60 volte al secondo anche a riposo.
     *
     * @return la stessa area, per comporre
     */
    public static <T extends javafx.scene.control.TextInputControl> T noIdleCaret(T area) {
        Runnable stopIfIdle = () -> Platform.runLater(() -> {
            if (!area.isFocused()
                    && area.getSkin() instanceof javafx.scene.control.skin.TextInputControlSkin<?> skin) {
                skin.setCaretAnimating(false);
            }
        });
        area.caretPositionProperty().addListener((o, a, b) -> stopIfIdle.run());
        area.focusedProperty().addListener((o, a, b) -> stopIfIdle.run());
        area.skinProperty().addListener((o, a, b) -> stopIfIdle.run());
        return area;
    }
}

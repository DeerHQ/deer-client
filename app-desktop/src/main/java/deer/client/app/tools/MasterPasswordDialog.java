package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.Questions;
import deer.client.connections.CredentialService;
import deer.client.connections.MasterPassword;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/**
 * Le finestre della password principale: lo sblocco, chiesto quando serve
 * leggere o scrivere un segreto cifrato, e l'attivazione, il cambio e la
 * rimozione dalle preferenze. Le password scritte restano in array di
 * caratteri e si cancellano dopo l'uso.
 */
public final class MasterPasswordDialog {
    /** La lunghezza minima di una password principale nuova. */
    public static final int MIN_LENGTH = 8;

    /** Che cosa fa la finestra delle preferenze. */
    public enum Mode {
        ENABLE, CHANGE, DISABLE
    }

    /**
     * Le password scritte nella finestra delle preferenze.
     *
     * @param current quella attuale, vuota per {@link Mode#ENABLE}
     * @param next quella nuova, vuota per {@link Mode#DISABLE}
     */
    public record Request(char[] current, char[] next) {
        /** Cancella le password. */
        public void clear() {
            Arrays.fill(current, '\0');
            Arrays.fill(next, '\0');
        }
    }

    private MasterPasswordDialog() {}

    /**
     * Chi chiede la password principale per {@code master}: la finestra di
     * sblocco sul thread dell'interfaccia, da qualsiasi thread venga chiamata;
     * da un altro thread aspetta che si sia risposto alle altre domande. Se nel
     * frattempo un'altra richiesta ha sbloccato, non chiede. A sbloccare
     * è la finestra, che quindi non dà mai la password a chi la chiede.
     */
    public static MasterPassword.Prompt prompt(MasterPassword master, Questions questions) {
        return retry -> onFx(questions, () -> {
            if (!master.unlocked()) {
                unlockDialog(master).showAndWait();
            }
            return Optional.empty();
        });
    }

    private static <T> Optional<T> onFx(Questions questions, Supplier<Optional<T>> show) {
        if (Platform.isFxApplicationThread()) {
            return show.get();
        }
        try {
            return questions.ask(show).join();
        } catch (CompletionException e) {
            // La finestra non si apre, o JavaFX non è partito: nessuno può rispondere.
            return Optional.empty();
        }
    }

    /**
     * La finestra di sblocco, costruita e non mostrata: chi la riceve la
     * mostra con {@code showAndWait()} (o {@code show()} in un test). Si chiude
     * quando la password è giusta, o se l'utente annulla; una sbagliata si
     * chiede di nuovo. Ricavare la chiave è lento apposta: si fa fuori dal
     * thread dell'interfaccia.
     */
    public static Dialog<ButtonType> unlockDialog(MasterPassword master) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("mp.unlock.title"));
        dialog.setHeaderText(I18n.t("mp.unlock.header"));
        PasswordField field = new PasswordField();
        field.setId("mp-unlock");
        field.setAccessibleText(I18n.t("mp.field.current"));
        Label hint = new Label(I18n.t("mp.unlock.hint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");
        dialog.getDialogPane().setContent(new VBox(8, new Label(I18n.t("mp.field.current")), field, hint));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(dialog, field);
        dialog.setOnHidden(e -> field.clear());
        Node ok = dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.addEventFilter(ActionEvent.ACTION, e -> {
            e.consume();
            char[] password = field.getText().toCharArray();
            field.setDisable(true);
            ok.setDisable(true);
            Fx.on(unlock(master, password), right -> {
                if (right) {
                    dialog.setResult(ButtonType.OK);
                    dialog.close();
                    return;
                }
                dialog.setHeaderText(I18n.t("mp.unlock.retry"));
                field.clear();
                field.setDisable(false);
                ok.setDisable(false);
                field.requestFocus();
            }, error -> {
                dialog.close();
                Fx.error(I18n.t("mp.title"), error);
            });
        });
        return dialog;
    }

    /** Prova la password in un altro thread e la cancella; vero se è quella giusta. */
    private static CompletableFuture<Boolean> unlock(MasterPassword master, char[] password) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return master.unlock(password);
            } catch (IOException e) {
                throw new CompletionException(e);
            } finally {
                Arrays.fill(password, '\0');
            }
        });
    }

    /**
     * La finestra per attivare, cambiare o togliere la password principale,
     * costruita e non mostrata. Controlla che la nuova password sia lunga
     * almeno {@value #MIN_LENGTH} caratteri e ripetuta uguale.
     */
    public static Dialog<Request> setupDialog(Mode mode) {
        Dialog<Request> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("mp.title"));
        dialog.setHeaderText(switch (mode) {
            case ENABLE -> I18n.t("mp.enable.header");
            case CHANGE -> I18n.t("mp.change.header");
            case DISABLE -> I18n.t("mp.disable.header");
        });
        PasswordField current = new PasswordField();
        current.setId("mp-current");
        PasswordField next = new PasswordField();
        next.setId("mp-next");
        PasswordField repeat = new PasswordField();
        repeat.setId("mp-repeat");
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(8);
        int row = 0;
        if (mode != Mode.ENABLE) {
            grid.addRow(row++, label(I18n.t("mp.field.current"), current), current);
        }
        if (mode != Mode.DISABLE) {
            grid.addRow(row++, label(I18n.t("mp.field.new"), next), next);
            grid.addRow(row++, label(I18n.t("mp.field.repeat"), repeat), repeat);
        }
        Label warning = new Label(mode == Mode.DISABLE ? I18n.t("mp.disable.warning") : I18n.t("mp.forgetWarning"));
        warning.setWrapText(true);
        warning.setMaxWidth(440);
        Label error = new Label();
        error.getStyleClass().add("error-text");
        error.setWrapText(true);
        dialog.getDialogPane().setContent(new VBox(10, grid, warning, error));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(dialog, mode == Mode.ENABLE ? next : current);
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, e -> {
            String problem = validate(mode, current.getText(), next.getText(), repeat.getText());
            if (problem != null) {
                error.setText(problem);
                e.consume();
            }
        });
        dialog.setResultConverter(b -> {
            Request r = b == ButtonType.OK ? new Request(current.getText().toCharArray(), next.getText().toCharArray())
                    : null;
            current.clear();
            next.clear();
            repeat.clear();
            return r;
        });
        return dialog;
    }

    /** Il problema delle password scritte, o {@code null} se vanno bene. */
    static String validate(Mode mode, String current, String next, String repeat) {
        if (mode != Mode.ENABLE && current.isEmpty()) {
            return I18n.t("mp.error.current");
        }
        if (mode != Mode.DISABLE) {
            if (next.length() < MIN_LENGTH) {
                return I18n.t("mp.error.short", MIN_LENGTH);
            }
            if (!next.equals(repeat)) {
                return I18n.t("mp.error.repeat");
            }
            if (mode == Mode.CHANGE && next.equals(current)) {
                return I18n.t("mp.error.same");
            }
        }
        return null;
    }

    private static Label label(String text, Node target) {
        Label l = new Label(text);
        l.setLabelFor(target);
        return l;
    }

    /**
     * Chiede le password, conferma e riscrive l'archivio fuori dal thread
     * dell'interfaccia. {@code done} gira sul thread dell'interfaccia alla fine,
     * riuscita o no.
     */
    public static void run(AppContext app, Mode mode, Runnable done) {
        Optional<Request> request = setupDialog(mode).showAndWait();
        if (request.isEmpty()) {
            return;
        }
        Request r = request.get();
        String confirm = switch (mode) {
            case ENABLE -> I18n.t("mp.enable.confirm");
            case CHANGE -> I18n.t("mp.change.confirm");
            case DISABLE -> I18n.t("mp.disable.confirm");
        };
        if (!Fx.confirm(I18n.t("mp.title"), confirm)) {
            r.clear();
            return;
        }
        CredentialService credentials = app.credentials();
        List<String> known = app.knownCredentialKeys();
        CompletableFuture<CredentialService.Rewrite> job = CompletableFuture.supplyAsync(() -> {
            try {
                // Anche le password delle destinazioni di invio vanno cifrate di nuovo.
                List<String> keys = new java.util.ArrayList<>(known);
                new deer.client.analysis.send.SendStore(app.platform().directories().config()).all()
                        .forEach(d -> keys.add(d.secretKey()));
                return switch (mode) {
                    case ENABLE -> credentials.enableMasterPassword(r.next(), keys);
                    case CHANGE -> credentials.changeMasterPassword(r.current(), r.next(), keys);
                    case DISABLE -> credentials.disableMasterPassword(r.current(), keys);
                };
            } catch (deer.client.platform.CredentialException | java.io.IOException e) {
                throw new CompletionException(e);
            } finally {
                r.clear();
            }
        }, app.background());
        Fx.on(job, rewrite -> {
            String text = I18n.t("mp.done", rewrite.rewritten());
            if (!rewrite.failed().isEmpty()) {
                text += "\n" + I18n.t("mp.failed", String.join(", ", rewrite.failed()));
            }
            Fx.info(I18n.t("mp.title"), text);
            done.run();
        }, error -> {
            if (Fx.unwrap(error) instanceof CredentialService.WrongMasterPasswordException) {
                Fx.error(I18n.t("mp.title"), I18n.t("mp.error.wrong"));
            } else {
                Fx.error(I18n.t("mp.title"), error);
            }
            done.run();
        });
    }
}

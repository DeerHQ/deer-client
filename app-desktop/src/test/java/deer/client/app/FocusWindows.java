package deer.client.app;

import deer.client.app.nosql.FocusNoSql;
import deer.client.app.nosql.NoSqlConfirm;
import deer.client.app.tools.MasterPasswordDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.KeyCode;

/**
 * Le finestre che chiedono un testo, per il modo «tastiera»: ognuna si
 * apre, il primo tasto va al controllo che ha il fuoco e deve arrivare nel
 * primo campo da scrivere. Poi {@code Esc}: non si conferma niente. I testi
 * sono finti.
 */
final class FocusWindows {
    /** Ciò che serve della prova da tastiera: passi, finestra in primo piano, tasti. */
    interface Keyboard {
        void step(Runnable r);

        Scene top();

        void press(Scene s, KeyCode code);

        void type(Scene s, String text);

        void check(boolean ok, String what);
    }

    private final Keyboard keyboard;
    private final Scene main;

    private FocusWindows(Keyboard keyboard, Scene main) {
        this.keyboard = keyboard;
        this.main = main;
    }

    static void steps(Keyboard keyboard, Scene main, AppContext app, ConnectionProfile sample) {
        FocusWindows w = new FocusWindows(keyboard, main);
        MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
        w.field("password della connessione", () -> PasswordPrompt.ask(sample));
        w.field("password con salvataggio", () -> PasswordPrompt.ask("Testo di prova", "Salva"));
        w.field("cambio password", () -> deer.client.app.network.ChangePasswordDialog.ask(
                app.plugins().byId(sample.driverId()).orElseThrow(), sample));
        w.field("nota", () -> deer.client.app.notes.NoteDialog.show(app, sample, table));
        w.field("sblocco password principale", () -> MasterPasswordDialog.unlockDialog(null).showAndWait());
        for (MasterPasswordDialog.Mode mode : List.of(MasterPasswordDialog.Mode.ENABLE,
                MasterPasswordDialog.Mode.CHANGE)) {
            w.field("password principale " + mode, () -> MasterPasswordDialog.setupDialog(mode).showAndWait());
        }
        w.field("documento NoSQL", FocusNoSql::insertDocument);
        w.field("rinomina", () -> deer.client.app.objects.ObjectActions.rename(app, sample, table, null, null),
                first -> keyboard.check("z".equals(first.getText()),
                        "in «rinomina» il nome è selezionato e si riscrive: «" + first.getText() + "»"));
        // TextInputDialog di JavaFX dà il fuoco da sé: si controlla che resti così.
        w.field("TextInputDialog", () -> {
            TextInputDialog d = new TextInputDialog("finto");
            d.initOwner(Fx.owner());
            d.showAndWait();
        });
        w.shortcut(app);
        w.noSqlConfirm();
    }

    private void field(String name, Runnable open) {
        field(name, open, first -> { });
    }

    private void field(String name, Runnable open, Consumer<TextInputControl> more) {
        keyboard.step(open);
        keyboard.step(() -> inDialog(name, s -> firstKey(name, s, more)));
    }

    private void firstKey(String name, Scene s, Consumer<TextInputControl> more) {
        TextInputControl first = s.getRoot().lookupAll(".text-input").stream()
                .map(TextInputControl.class::cast).filter(f -> f.isEditable() && !f.isDisabled()).findFirst()
                .orElseThrow();
        Node owner = s.getFocusOwner();
        keyboard.type(s, "z");
        keyboard.check(owner == first && first.getText().contains("z"), "in «" + name
                + "» il primo tasto va nel primo campo (fuoco: " + describe(owner) + ")");
        more.accept(first);
    }

    /** La scorciatoia nuova: la finestra delle scorciatoie, la prima riga, «Cambia». */
    private void shortcut(AppContext app) {
        List<Scene> list = new ArrayList<>();
        keyboard.step(() -> {
            deer.client.app.shell.ShortcutsDialog.show(app.fileWork(), List.of(), false, () -> { });
            list.add(keyboard.top());
        });
        keyboard.step(() -> {
            Scene s = list.getFirst();
            ((TableView<?>) s.getRoot().lookup(".table-view")).getSelectionModel().select(0);
            s.getRoot().lookupAll(".button").stream().map(Button.class::cast)
                    .filter(b -> I18n.t("shortcuts.change").equals(b.getText())).findFirst().orElseThrow().fire();
        });
        keyboard.step(() -> inDialog("scorciatoia", s -> {
            Node owner = s.getFocusOwner();
            keyboard.press(s, KeyCode.F9);
            keyboard.check(owner instanceof Label l && l.getStyleClass().contains("shortcut-capture")
                    && l.getText().contains("F9"), "in «scorciatoia» il primo tasto va nella combinazione (fuoco: "
                            + describe(owner) + ")");
        }));
        keyboard.step(() -> ((javafx.stage.Stage) list.getFirst().getWindow()).close());
    }

    /** La seconda conferma di un comando finto: si scrive e si annulla, non si esegue niente. */
    private void noSqlConfirm() {
        Supplier<Boolean> ask = () -> NoSqlConfirm.dialogs().dangerous("FINTO", "FINTO");
        List<Boolean> confirmed = new ArrayList<>();
        keyboard.step(() -> confirmed.add(ask.get()));
        // La prima conferma porta solo alla seconda.
        keyboard.step(() -> inDialog("conferma NoSQL", s -> ((Button) ((DialogPane) s.getRoot())
                .lookupButton(ButtonType.OK)).fire()));
        keyboard.step(() -> inDialog("seconda conferma NoSQL",
                s -> firstKey("seconda conferma NoSQL", s, first -> { })));
        keyboard.step(() -> keyboard.check(confirmed.equals(List.of(false)), "il comando finto non è confermato"));
    }

    private void inDialog(String name, Consumer<Scene> check) {
        Scene s = keyboard.top();
        if (s == main) {
            keyboard.check(false, "la finestra «" + name + "» è aperta");
            return;
        }
        try {
            check.accept(s);
        } finally {
            // La prima conferma NoSQL si è già chiusa da sé.
            if (s.getWindow() != null && s.getWindow().isShowing() && keyboard.top() == s) {
                keyboard.press(s, KeyCode.ESCAPE);
            }
        }
    }

    private static String describe(Node n) {
        return n == null ? "nessuno" : n instanceof Button b ? "pulsante «" + b.getText() + "»"
                : n.getClass().getSimpleName();
    }
}

package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;
import static deer.client.app.ProvaFile.window;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.automation.Notifications;
import deer.client.app.notes.NoteKey;
import deer.client.app.notes.ObjectNotes;
import deer.client.app.objects.ObjectActions;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.objects.VirtualKeyFiles;
import deer.client.app.transfer.CopyTableDialog;
import deer.client.app.transfer.PasteTableDialog;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.fxmisc.richtext.CodeArea;

/**
 * Il modo «finestre-sql»: «Rinomina», «Elimina», un'azione SQL lunga,
 * «Copia tabella in…» e «Nuova tabella dagli appunti», preceduti da
 * «Esegui su più connessioni» ({@link PiuConnessioniSmoke}), sulla connessione
 * SQLite, a commit manuale, di {@code scripts/smoke-home.py}. Un errore lascia la finestra com'era,
 * l'anteprima vale come conferma tranne per ciò che elimina e per la
 * produzione, e l'esito non è una finestra da chiudere. I testi attesi si
 * chiedono a {@link I18n}: l'app usa la lingua del sistema, e i runner sono
 * in inglese.
 */
final class FinestreSqlSmoke {
    /** Un paio di secondi di lavoro per SQLite. */
    private static final String SLOW = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n"
            + " WHERE i < 15000000) SELECT COUNT(*) AS c FROM n";

    private static final List<List<String>> PASTED =
            List.of(List.of("nome", "quota"), List.of("Ada", "1"), List.of("Grace", "2"));

    private final Stage stage;
    private final AppContext app;
    private final ConnectionProfile profile;
    private final String base;
    private final ProvaFile prova = new ProvaFile("finestre-sql");
    private final AtomicInteger done = new AtomicInteger();

    FinestreSqlSmoke(Stage stage, AppContext app, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run(Consumer<Boolean> finished) {
        prova.run(() -> {
            try {
                new PiuConnessioniSmoke(app, prova,
                        (window, name) -> UiSmoke.snapshot(window, base + "-" + name + ".png")).steps();
                VirtualKeyStore keys = remember();
                rename();
                followed(keys);
                production();
                source();
                drop();
                longRun();
                copy();
                paste();
                pasteProtected();
            } finally {
                settle();
            }
        }, finished);
    }

    /** Dopo un passo fallito: niente dialoghi né transazioni aperte, o la chiusura aspetterebbe una risposta. */
    private void settle() throws Exception {
        fx(() -> {
            dialogs().forEach(Window::hide);
            return null;
        });
        // SQLite, fermata una modifica, ha già annullato la transazione: un altro rollback è un errore.
        app.sessions().session(profile.id()).ifPresent(s -> s.rollback().handle((r, e) -> null).join());
    }

    private void rename() throws Exception {
        String title = I18n.t("objects.rename");
        open(() -> ObjectActions.rename(app, profile, table("clienti"), null, done::incrementAndGet));
        Stage dialog = awaitWindow(title);
        type(dialog, "clienti", "ordini");
        press(dialog, "objects.run");
        prova.check(await(() -> fx(() -> !dialog.isShowing() || dialogs().size() > 1 || !shownError(dialog).isEmpty())),
                "«Rinomina» non risponde");
        prova.check(fx(() -> dialogs().size()) == 1, "«Rinomina» fuori produzione apre un'altra finestra");
        prova.check(fx(dialog::isShowing), "con un nome che esiste già «Rinomina» si chiude");
        prova.check(fx(() -> field(dialog, "ordini") != null), "dopo l'errore il nome scritto è perso");
        prova.check(error(dialog).contains("ordini"), "l'errore non si vede: «" + error(dialog) + "»");
        prova.check(!error(dialog).contains(I18n.t("tools.applyFailed", 1, 1, "").strip()),
                "con una sola istruzione il conto non serve");
        snapshot(dialog, "rinomina-errore");
        type(dialog, "ordini", "clienti2");
        press(dialog, "objects.run");
        prova.check(await(() -> fx(() -> dialogs().isEmpty())), "a rinomina riuscita resta una finestra");
        prova.check(await(() -> done.get() == 1), "a rinomina riuscita il navigator non si aggiorna");
        String said = Notifications.all().getFirst().text();
        prova.check(said.contains(I18n.t("tools.applied", 1)), "l'avviso dice «" + said + "»");
        prova.check(said.contains(I18n.t("data.savedInTransaction")), "l'avviso non parla della transazione aperta");
    }

    /** Una nota e una chiave virtuale su {@code clienti}, che la rinomina deve portare con sé. */
    private VirtualKeyStore remember() throws Exception {
        ObjectNotes.put(profile.id(), NoteKey.table("", "clienti"), "Nota dei clienti");
        VirtualKeyStore keys = fx(() -> VirtualKeyFiles.loading(app.writes(),
                app.platform().directories().data())).join();
        fx(() -> keys.addInMemory(profile.id(), new VirtualKey(null, "ordini", List.of("cliente_id"), null, "clienti",
                List.of("id"))));
        return keys;
    }

    private void followed(VirtualKeyStore keys) throws Exception {
        prova.check(await(() -> remembered(keys, "clienti2", "clienti")), "la rinomina non porta nota e chiave virtuale");
        app.sessions().session(profile.id()).orElseThrow().rollback().join();
        prova.check(await(() -> remembered(keys, "clienti", "clienti2")),
                "annullata la rinomina, nota e chiave virtuale non tornano");
        AtomicInteger again = new AtomicInteger();
        open(() -> ObjectActions.rename(app, profile, table("clienti"), null, again::incrementAndGet));
        Stage dialog = awaitWindow(I18n.t("objects.rename"));
        type(dialog, "clienti", "clienti2");
        press(dialog, "objects.run");
        prova.check(await(() -> again.get() == 1 && remembered(keys, "clienti2", "clienti")),
                "la seconda rinomina non porta nota e chiave virtuale");
    }

    private boolean remembered(VirtualKeyStore keys, String table, String before) {
        List<VirtualKey> now = keys.keys(profile.id());
        boolean caseSensitive = app.plugins().byId(profile.driverId()).orElseThrow().namesDifferByCase();
        return ObjectNotes.text(profile.id(), NoteKey.table("", table)).equals("Nota dei clienti")
                && ObjectNotes.text(profile.id(), NoteKey.table("", before)).isEmpty()
                && now.stream().anyMatch(k -> k.to(null, table, caseSensitive))
                && now.stream().noneMatch(k -> k.to(null, before, caseSensitive));
    }

    private void production() throws Exception {
        ConnectionProfile p = profile;
        ConnectionProfile prod = new ConnectionProfile(p.id(), p.name(), p.driverId(), p.host(), p.port(), p.database(),
                p.user(), p.customUrl(), p.properties(), Environment.PROD, p.folder(), p.readOnly(), p.autoCommit(),
                p.savePassword(), p.options());
        open(() -> ObjectActions.rename(app, prod, table("clienti2"), null, done::incrementAndGet));
        Stage dialog = awaitWindow(I18n.t("objects.rename"));
        type(dialog, "clienti2", "clienti3");
        press(dialog, "objects.run");
        answer(ButtonType.CANCEL, "in produzione «Rinomina»");
        prova.check(fx(() -> dialog.isShowing() && field(dialog, "clienti3") != null),
                "rifiutata la conferma, la finestra non resta com'era");
        press(dialog, ButtonType.CANCEL);
        prova.check(done.get() == 1, "in produzione la rinomina è partita senza conferma");
    }

    /** «Salva» di un sorgente che toglie e ricrea la vista: se la nuova è sbagliata, resta quella di prima. */
    private void source() throws Exception {
        MetaNode view = new MetaNode(MetaKind.VIEW, "totali", null, null, null, null, "", false);
        Stage page = fx(() -> {
            Stage s = new Stage();
            s.setTitle("Sorgente di prova");
            s.setScene(new Scene(new TabPane(new ObjectEditorTab(app, profile, view, ObjectEditorTab.Page.SOURCE,
                    (p, sql) -> { })), 900, 600));
            s.show();
            return s;
        });
        try {
            prova.check(await(() -> fx(() -> code(page) != null && code(page).getText().contains("SUM("))),
                    "il sorgente della vista non si legge");
            fx(() -> {
                code(page).replaceText(code(page).getText().replace("SELECT", "SELEC"));
                return null;
            });
            press(page, "objects.saveSource");
            Stage dialog = awaitWindow(I18n.t("objects.sourceTitle"));
            press(dialog, "objects.run");
            answer(ButtonType.OK, "«Salva» di un sorgente");
            prova.check(await(() -> !error(dialog).isEmpty()), "«Salva» non mostra l'errore");
            prova.check(error(dialog).contains(I18n.t("tools.applyUndone")), "l'errore dice «" + error(dialog) + "»");
            prova.check(fx(() -> !button(dialog, "objects.run").isDisabled()), "annullato tutto, non si riprova");
            snapshot(dialog, "sorgente-errore");
            press(dialog, ButtonType.CANCEL);
            app.sessions().session(profile.id()).orElseThrow()
                    .execute("SELECT * FROM totali", ExecutionOptions.DEFAULT).join();
        } finally {
            fx(() -> {
                page.close();
                return null;
            });
        }
    }

    private static CodeArea code(Stage page) {
        return nodes(page.getScene().getRoot()).filter(CodeArea.class::isInstance).map(CodeArea.class::cast)
                .findFirst().orElse(null);
    }

    private void drop() throws Exception {
        MetaNode view = new MetaNode(MetaKind.VIEW, "totali", null, null, null, null, "", false);
        MetaNode missing = new MetaNode(MetaKind.VIEW, "mai_vista", null, null, null, null, "", false);
        open(() -> ObjectActions.drop(app, profile, List.of(view, missing), null, done::incrementAndGet));
        Stage dialog = awaitWindow(I18n.t("objects.drop"));
        press(dialog, "objects.run");
        answer(ButtonType.OK, "«Elimina»");
        prova.check(await(() -> !error(dialog).isEmpty()), "«Elimina» non mostra l'errore");
        String said = error(dialog);
        prova.check(said.contains(I18n.t("tools.applyFailed", 2, 2, "DROP VIEW \"mai_vista\""))
                && said.contains(I18n.t("tools.applyDone", 1)), "l'errore a metà dice «" + said + "»");
        prova.check(said.contains(I18n.t("data.savedInTransaction")), "l'errore non parla della transazione aperta");
        prova.check(fx(() -> button(dialog, "objects.run").isDisabled()),
                "«Esegui» ripeterebbe l'istruzione già eseguita");
        snapshot(dialog, "elimina-a-meta");
        press(dialog, ButtonType.CANCEL);
    }

    /** Un'azione lunga: si annulla, o si lascia andare e la finestra torna solo se c'è un errore. */
    private void longRun() throws Exception {
        app.sessions().session(profile.id()).orElseThrow().commit().join();
        action("CREATE TABLE lenta AS " + SLOW);
        Stage dialog = awaitWindow("Prova");
        press(dialog, "objects.run");
        prova.check(await(() -> fx(() -> button(dialog, "objects.run").isDisabled())),
                "mentre lavora «Esegui» si può premere due volte");
        snapshot(dialog, "in-corso");
        press(dialog, ButtonType.CANCEL);
        prova.check(await(() -> !error(dialog).isEmpty()), "l'annullamento non arriva");
        prova.check(error(dialog).contains(I18n.t("sqlaction.cancelled")), "annullata dice «" + error(dialog) + "»");
        prova.check(fx(() -> !button(dialog, "objects.run").isDisabled()), "dopo l'annullamento non si riprova");
        press(dialog, ButtonType.CANCEL);

        action("CREATE TABLE lenta AS " + SLOW + ";\nALTER TABLE mai_vista RENAME TO altra;");
        Stage hidden = awaitWindow("Prova");
        press(hidden, "objects.run");
        press(hidden, "sqlaction.background");
        prova.check(await(() -> fx(() -> dialogs().isEmpty())), "in background la finestra resta");
        prova.check(await(() -> fx(() -> window("Prova") != null)), "dopo l'errore la finestra non torna");
        prova.check(error(hidden).contains("mai_vista"), "tornata, la finestra non dice l'errore");
        press(hidden, ButtonType.CANCEL);
        app.sessions().session(profile.id()).orElseThrow().commit().join();
    }

    private void copy() throws Exception {
        String title = I18n.t("copyTable.title", "clienti2");
        open(() -> CopyTableDialog.show(app, profile, table("clienti2"), profile, null, null,
                p -> done.incrementAndGet()));
        Stage dialog = awaitWindow(title);
        type(dialog, "clienti2", "ordini");
        press(dialog, "copyTable.run");
        prova.check(await(() -> fx(() -> !dialog.isShowing() || !shownError(dialog).isEmpty())),
                "«Copia tabella» non risponde");
        prova.check(fx(() -> dialog.isShowing() && field(dialog, "ordini") != null),
                "con un nome che esiste già «Copia tabella» perde ciò che si è scritto");
        prova.check(error(dialog).contains("ordini"), "l'errore della copia non si vede: «" + error(dialog) + "»");
        snapshot(dialog, "copia-errore");
        type(dialog, "ordini", "copia");
        int before = done.get();
        press(dialog, "copyTable.run");
        prova.check(await(() -> fx(() -> dialogs().isEmpty())), "a copia riuscita resta una finestra: "
                + error(dialog));
        prova.check(await(() -> done.get() == before + 1), "a copia riuscita il navigator non si aggiorna");
        String said = Notifications.all().getFirst().text();
        prova.check(said.contains(I18n.t("copyTable.done", "copia", profile.name(), 3))
                && said.contains(I18n.t("data.savedInTransaction")),
                "l'avviso della copia dice «" + said + "»");
        fx(() -> {
            UiSmoke.snapshot(stage, base + "-finestre-sql-esito.png");
            return null;
        });
    }

    /** «Nuova tabella dagli appunti» con un nome che c'è già. */
    private void paste() throws Exception {
        String title = I18n.t("paste.title");
        int before = done.get();
        open(() -> PasteTableDialog.show(app, profile, null, null, PASTED, done::incrementAndGet));
        Stage dialog = awaitWindow(title);
        type(dialog, "appunti", "ordini");
        fx(() -> {
            header(dialog).setSelected(false);
            return null;
        });
        press(dialog, "paste.run");
        prova.check(await(() -> fx(() -> !dialog.isShowing() || !shownError(dialog).isEmpty())),
                "«Nuova tabella dagli appunti» non risponde");
        boolean kept = fx(() -> dialog.isShowing() && field(dialog, "ordini") != null && !header(dialog).isSelected());
        prova.check(kept, "con un nome che esiste già «Nuova tabella dagli appunti» perde ciò che si è scelto");
        if (!kept) {
            return;
        }
        prova.check(error(dialog).contains("ordini"), "l'errore degli appunti non si vede: «" + error(dialog) + "»");
        prova.check(!error(dialog).contains(I18n.t("copyTable.created", "ordini", profile.name())),
                "la tabella c'era già, e l'errore la dà per creata");
        prova.check(done.get() == before, "a tabella non creata il navigator si aggiorna");
        snapshot(dialog, "appunti-errore");
        fx(() -> {
            header(dialog).setSelected(true);
            return null;
        });
        type(dialog, "ordini", "incollata");
        press(dialog, "paste.run");
        prova.check(await(() -> fx(() -> dialogs().isEmpty())), "a tabella creata resta una finestra: " + error(dialog));
        prova.check(await(() -> done.get() == before + 1), "a tabella creata il navigator non si aggiorna");
        String said = Notifications.all().getFirst().text();
        prova.check(said.contains(I18n.t("paste.done", "incollata", 2))
                && said.contains(I18n.t("data.savedInTransaction")), "l'avviso degli appunti dice «" + said + "»");
        app.sessions().session(profile.id()).orElseThrow().commit().join();
    }

    /** In produzione la conferma la chiede la sessione: rifiutata, la finestra resta com'era. */
    private void pasteProtected() throws Exception {
        ConnectionProfile p = profile;
        // Un file e un identificativo suoi: la sessione aperta del profilo di prova non è di produzione.
        ConnectionProfile prod = new ConnectionProfile("smoke-prod", "Produzione", p.driverId(), p.host(), p.port(),
                p.database() + ".prod", p.user(), p.customUrl(), p.properties(), Environment.PROD, p.folder(), false,
                true, p.savePassword(), p.options());
        int before = done.get();
        open(() -> PasteTableDialog.show(app, prod, null, null, PASTED, done::incrementAndGet));
        Stage dialog = awaitWindow(I18n.t("paste.title"));
        press(dialog, "paste.run");
        answer(ButtonType.CANCEL, "in produzione «Nuova tabella dagli appunti»");
        boolean kept = fx(() -> dialog.isShowing() && field(dialog, "appunti") != null);
        prova.check(kept, "rifiutata la conferma, la finestra degli appunti non resta com'era");
        if (!kept) {
            return;
        }
        prova.check(fx(() -> !button(dialog, "paste.run").isDisabled()), "rifiutata la conferma non si riprova");
        prova.check(done.get() == before, "in produzione la tabella è nata senza conferma");
        press(dialog, "paste.run");
        answer(ButtonType.OK, "in produzione «Nuova tabella dagli appunti»");
        prova.check(await(() -> fx(() -> dialogs().isEmpty())), "confermata, la finestra degli appunti resta");
        prova.check(await(() -> done.get() == before + 1), "confermata, il navigator non si aggiorna");
    }

    // ------------------------------------------------------------ attrezzi

    private static CheckBox header(Stage dialog) {
        return nodes(dialog.getScene().getRoot()).filter(CheckBox.class::isInstance).map(CheckBox.class::cast)
                .findFirst().orElseThrow();
    }

    private void action(String sql) {
        open(() -> SqlActionDialog.show(app, profile, SqlActionDialog.Request.of("Prova", "Prova", sql), null,
                done::incrementAndGet));
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    /** Senza aspettare: una finestra modale torna solo alla chiusura. */
    private static void open(Runnable r) {
        Platform.runLater(r);
    }

    private static List<Window> dialogs() {
        return List.copyOf(Window.getWindows()).stream().filter(w -> w.isShowing() && w.getScene() != null
                && w.getScene().getRoot() instanceof DialogPane).toList();
    }

    private static TextField field(Stage dialog, String text) {
        return nodes(dialog.getScene().getRoot()).filter(TextField.class::isInstance).map(TextField.class::cast)
                .filter(f -> text.equals(f.getText())).findFirst().orElse(null);
    }

    private static void type(Stage dialog, String from, String to) throws Exception {
        fx(() -> {
            field(dialog, from).setText(to);
            return null;
        });
    }

    private static String error(Stage dialog) throws Exception {
        return fx(() -> shownError(dialog));
    }

    /** L'errore nella finestra, o vuoto. */
    private static String shownError(Stage dialog) {
        return nodes(dialog.getScene().getRoot()).filter(n -> n instanceof TextArea && n.isVisible()
                && I18n.t("access.errorDetails").equals(n.getAccessibleText())).map(n -> ((TextArea) n).getText())
                .findFirst().orElse("");
    }

    private static Button button(Stage dialog, String key) {
        return ProvaFile.button(dialog, Button.class, I18n.t(key));
    }

    private static void press(Stage dialog, String key) throws Exception {
        Button b = fx(() -> button(dialog, key));
        Platform.runLater(b::fire);
        fx(() -> null);
    }

    private static void press(Stage dialog, ButtonType type) throws Exception {
        Button b = fx(() -> (Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(type));
        Platform.runLater(b::fire);
        fx(() -> null);
    }

    /** La conferma sopra la finestra: c'è, e si risponde. */
    private void answer(ButtonType answer, String what) throws Exception {
        boolean asked = await(() -> fx(() -> dialogs().size() == 2));
        prova.check(asked, what + " non chiede conferma");
        if (asked) {
            press((Stage) fx(() -> dialogs().getLast()), answer);
            prova.check(await(() -> fx(() -> dialogs().size() < 2)), "la conferma resta aperta");
        }
    }

    private void snapshot(Stage dialog, String name) throws Exception {
        fx(() -> {
            UiSmoke.snapshot(dialog, base + "-finestre-sql-" + name + ".png");
            return null;
        });
    }
}

package deer.client.app.notes;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Path;
import java.util.Optional;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La finestra di una nota: il testo in Markdown, dove si salva (il file del
 * progetto, che viaggia con Git, o quello locale) e, dove il database ha i
 * commenti, la proposta di scriverla anche come {@code COMMENT}: l'SQL si
 * vede prima e parte solo con la conferma, come ogni modifica dal navigator.
 */
public final class NoteDialog {
    private final Dialog<ButtonType> dialog = new Dialog<>();
    private final TextArea text = new TextArea();
    private final Label where = new Label();
    private final ButtonType save = new ButtonType(I18n.t("notes.save"), ButtonBar.ButtonData.OK_DONE);
    private final ButtonType remove = new ButtonType(I18n.t("notes.remove"), ButtonBar.ButtonData.OTHER);
    private final ButtonType comment = new ButtonType(I18n.t("notes.asComment"), ButtonBar.ButtonData.LEFT);
    private final AppContext app;
    private final ConnectionProfile profile;
    private final NoteKey key;
    private final MetaNode node;
    private final Optional<DatabasePlugin> plugin;
    /** Vero quando la nota è letta: prima non si salva niente. */
    private boolean loaded;
    /** Vero mentre si salva: la finestra resta aperta finché non è riuscito. */
    private boolean saving;
    /** La nota nel file l'ultima volta che si è vista: salvare non ne copre un'altra senza chiederlo. */
    private String seen = "";

    private NoteDialog(AppContext app, ConnectionProfile profile, NoteKey key, MetaNode node) {
        this.app = app;
        this.profile = profile;
        this.key = key;
        this.node = node;
        this.plugin = app.plugins().byId(profile.driverId());
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("notes.title"));
        dialog.setHeaderText(switch (key.level()) {
            case DATABASE -> I18n.t("notes.header.database", profile.name());
            case SCHEMA -> I18n.t("notes.header.schema", key.label());
            case TABLE -> I18n.t("notes.header.table", key.label());
            case COLUMN -> I18n.t("notes.header.column", key.label());
        });
        dialog.setResizable(true);
        text.setDisable(true);
        text.setWrapText(true);
        text.setPrefRowCount(12);
        text.setPrefColumnCount(60);
        text.setPromptText(I18n.t("nav.loading"));
        A11y.name(text, I18n.t("notes.text"));
        VBox.setVgrow(text, Priority.ALWAYS);
        Label hint = new Label(I18n.t("notes.markdownHint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        where.getStyleClass().add("muted");
        where.setWrapText(true);
        VBox box = new VBox(8, hint, text, where);
        box.getStyleClass().add("note-dialog");
        box.setPrefWidth(620);
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().add(save);
        if (commentable()) {
            dialog.getDialogPane().getButtonTypes().add(comment);
        }
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        text.textProperty().addListener((o, a, b) -> refreshButtons());
        onPress(save, this::pressedSave);
        onPress(comment, this::pressedComment);
        refreshButtons();
        Fx.focusOnShow(dialog, text);
        // La nota e la cartella del progetto si leggono fuori dal thread JavaFX.
        Fx.onWhileAlive(ObjectNotes.loading(app.writes(), profile.id(), key), this, NoteDialog::show,
                (d, e) -> Fx.error(I18n.t("notes.title"), e));
    }

    private void show(ObjectNotes.Loaded note) {
        loaded = true;
        seen = note.text();
        text.setText(note.text());
        text.setPromptText(I18n.t("notes.prompt"));
        text.setDisable(false);
        where.setText(whereText(note.project()));
        if (!note.text().isEmpty()) {
            var buttons = dialog.getDialogPane().getButtonTypes();
            buttons.add(buttons.indexOf(ButtonType.CANCEL), remove);
            onPress(remove, this::pressedRemove);
        }
        refreshButtons();
        text.requestFocus();
    }

    /**
     * Apre la finestra della nota di un oggetto.
     *
     * @param node il nodo del navigator, o {@code null} per il database della connessione
     */
    public static void show(AppContext app, ConnectionProfile profile, MetaNode node) {
        Optional<NoteKey> key = node == null ? Optional.of(NoteKey.database()) : NoteKey.of(node);
        if (key.isEmpty()) {
            return;
        }
        NoteDialog d = new NoteDialog(app, profile, key.get(), node);
        d.dialog.showAndWait();
    }

    /** Apre la finestra senza aspettare: per le prove. */
    public static NoteDialog open(AppContext app, ConnectionProfile profile, MetaNode node) {
        NoteDialog d = new NoteDialog(app, profile, node == null ? NoteKey.database()
                : NoteKey.of(node).orElseThrow(), node);
        d.dialog.show();
        return d;
    }

    /** Il pulsante non chiude la finestra: la chiude il salvataggio riuscito, così un rifiuto non perde la bozza. */
    private void onPress(ButtonType type, Runnable action) {
        Node b = dialog.getDialogPane().lookupButton(type);
        if (b != null) {
            b.addEventFilter(ActionEvent.ACTION, e -> {
                e.consume();
                action.run();
            });
        }
    }

    private void pressedSave() {
        if (NoteBook.clean(text.getText()).equals(NoteBook.clean(seen))) {
            // Niente da salvare: ciò che c'è nel file, anche arrivato dopo, resta.
            dialog.close();
            return;
        }
        store(text.getText(), () -> { });
    }

    private void pressedRemove() {
        if (Fx.confirm(I18n.t("notes.title"), I18n.t("notes.removeConfirm", key.label().isEmpty()
                ? profile.name() : key.label()))) {
            store("", () -> { });
        }
    }

    private void pressedComment() {
        String markdown = text.getText();
        Optional<String> sql = plugin.flatMap(p -> commentSql(p, node, markdown));
        store(markdown, () -> sql.ifPresent(statement -> proposeComment(app, profile, node, statement)));
    }

    /** Salva e chiude; se la nota nel file è un'altra chiede prima, se non riesce la finestra resta com'è. */
    private void store(String markdown, Runnable then) {
        busy(true);
        Fx.on(ObjectNotes.saving(app.writes(), profile.id(), key, markdown, seen), saved -> {
            dialog.close();
            then.run();
        }, e -> {
            busy(false);
            if (e instanceof ObjectNotes.Changed changed) {
                if (dialog.isShowing() && replaces(changed.current())) {
                    seen = changed.current();
                    store(markdown, then);
                }
            } else {
                Fx.error(I18n.t("notes.title"), e);
            }
        });
    }

    /** Mostra la nota arrivata intanto e chiede se sostituirla; di norma si torna alla bozza. */
    private boolean replaces(String current) {
        ButtonType replace = new ButtonType(I18n.t("notes.replace"), ButtonBar.ButtonData.OTHER);
        ButtonType back = new ButtonType(I18n.t("notes.keepEditing"), ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert alert = new Alert(Alert.AlertType.WARNING, "", replace, back);
        alert.initOwner(dialog.getDialogPane().getScene().getWindow());
        alert.setTitle(I18n.t("notes.title"));
        alert.setHeaderText(I18n.t(current.isEmpty() ? "notes.changedRemoved" : "notes.changed"));
        if (!current.isEmpty()) {
            TextArea there = A11y.name(new TextArea(current), I18n.t("notes.changedText"));
            there.setEditable(false);
            there.setWrapText(true);
            there.setPrefRowCount(8);
            alert.getDialogPane().setContent(there);
        }
        alert.setResizable(true);
        ((Button) alert.getDialogPane().lookupButton(back)).setDefaultButton(true);
        return alert.showAndWait().filter(replace::equals).isPresent();
    }

    private void busy(boolean on) {
        saving = on;
        text.setEditable(!on);
        refreshButtons();
    }

    /** Mostra l'SQL del commento; parte solo con «Esegui». */
    private static void proposeComment(AppContext app, ConnectionProfile profile, MetaNode node, String sql) {
        SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(I18n.t("notes.commentTitle"),
                I18n.t("notes.commentHeader", node.qualifiedName()), sql), null, () -> { });
    }

    private boolean commentable() {
        return node != null && plugin.flatMap(p -> commentSql(p, node, "x")).isPresent();
    }

    private void refreshButtons() {
        Node s = dialog.getDialogPane().lookupButton(save);
        if (s != null) {
            s.setDisable(!loaded || saving);
        }
        Node c = dialog.getDialogPane().lookupButton(comment);
        if (c != null) {
            c.setDisable(!loaded || saving || text.getText().isBlank());
        }
        Node r = dialog.getDialogPane().lookupButton(remove);
        if (r != null) {
            r.setDisable(saving);
        }
    }

    private static String whereText(Optional<Path> project) {
        if (project.isPresent()) {
            return I18n.t("notes.whereProject", project.get().resolve(NoteBook.PROJECT_FILE));
        }
        return I18n.t("notes.whereLocal");
    }

    /**
     * L'istruzione che scrive la nota come commento del database, nel suo
     * dialetto: il testo diventa semplice, senza i segni del Markdown.
     *
     * @return vuoto se il database, o quel tipo di oggetto, non ha commenti
     */
    static Optional<String> commentSql(DatabasePlugin plugin, MetaNode node, String markdown) {
        String plain = NoteText.plain(markdown);
        if (node == null) {
            return Optional.empty();
        }
        return switch (node.kind()) {
            case COLUMN -> node.table() == null || node.table().isBlank() ? Optional.empty()
                    : plugin.columnCommentSql(new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(),
                            null, null, "", false), node.name(), plain);
            case TABLE, VIEW, MATERIALIZED_VIEW, SCHEMA -> plugin.commentSql(node, plain);
            default -> Optional.empty();
        };
    }

    // ------------------------------------------------------------------ per le prove

    /** Il campo del testo. */
    public TextArea textArea() {
        return text;
    }

    /** Il testo che dice dove si salva la nota. */
    public String where() {
        return where.getText();
    }

    /** Vero se la finestra propone di scrivere la nota come commento. */
    public boolean offersComment() {
        return dialog.getDialogPane().getButtonTypes().contains(comment);
    }

    /** Vero finché la finestra è aperta. */
    public boolean showing() {
        return dialog.isShowing();
    }

    /** Salva e chiude, come «Salva». */
    public void pressSave() {
        if (dialog.getDialogPane().lookupButton(save) instanceof Button b) {
            b.fire();
        }
    }

    /** La finestra, per lo screenshot. */
    public javafx.stage.Window window() {
        return dialog.getDialogPane().getScene().getWindow();
    }
}

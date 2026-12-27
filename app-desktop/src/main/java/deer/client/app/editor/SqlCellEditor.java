package deer.client.app.editor;

import deer.client.app.ExplanationTexts;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.widgets.CompletionItem;
import deer.client.app.widgets.CompletionPopup;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.Completion;
import deer.client.sqltools.SqlCompleter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/**
 * L'editor SQL compatto delle celle di un notebook: lo stesso
 * {@link CodeArea} dell'editor SQL, con l'evidenziazione del dialetto della
 * connessione ({@link SqlHighlighter}), i numeri di riga e il
 * completamento di parole chiave, funzioni, tabelle e colonne
 * ({@link SqlCompleter} sul catalogo della connessione, come l'editor).
 * Ctrl+Spazio apre i completamenti; Ctrl+Invio esegue la cella.
 */
public final class SqlCellEditor {
    private final AppContext app;
    private final Supplier<Optional<ConnectionProfile>> profile;
    private final CodeArea code = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sqlCode"));
    private final CompletionPopup completion = new CompletionPopup(code);
    private CatalogCache catalog;
    private SqlCompleter completer;
    private String completerDialect;
    private Runnable onRun = () -> {};

    /**
     * @param profile la connessione scelta adesso dalla cella, se c'è
     */
    public SqlCellEditor(AppContext app, Supplier<Optional<ConnectionProfile>> profile, String text) {
        this.app = app;
        this.profile = profile;
        code.getStyleClass().addAll("sql-editor", "notebook-sql");
        code.setParagraphGraphicFactory(LineNumberFactory.get(code));
        code.replaceText(text == null ? "" : text);
        code.multiPlainChanges().successionEnds(Duration.ofMillis(120)).subscribe(ignore -> highlight());
        completion.setProvider(this::completions);
        completion.setPending(() -> catalog != null && catalog.pending());
        completion.setAwaitingTables(() -> catalog != null && catalog.awaitingTables());
        completion.setAutoActivation(app.settings().editor().autoCompletion(), Duration.ofMillis(250));
        completion.setFirstCharPosition(
                caret -> code.getLength() <= deer.client.sqltools.TablePosition.STATEMENT_LIMIT
                        && deer.client.sqltools.TablePosition.matches(
                                deer.client.sql.ScriptModel.of(code.getText(), flavor()), caret));
        KeyCombination space = new KeyCodeCombination(KeyCode.SPACE, KeyCombination.CONTROL_DOWN);
        KeyCombination run = new KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN);
        code.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (completion.isShowing() || e.isConsumed()) {
                return;
            }
            if (space.match(e)) {
                completion.show();
                e.consume();
            } else if (run.match(e)) {
                onRun.run();
                e.consume();
            }
        });
        highlight();
    }

    /** L'area del codice. */
    public CodeArea area() {
        return code;
    }

    /** Il testo. */
    public String text() {
        return code.getText();
    }

    /** Che cosa fa Ctrl+Invio. */
    public void setOnRun(Runnable run) {
        this.onRun = run == null ? () -> {} : run;
    }

    /** La connessione è cambiata, o si è aperta: dialetto e catalogo nuovi. */
    public void connectionChanged() {
        Optional<ConnectionProfile> p = profile.get();
        if (catalog != null && (p.isEmpty() || !catalog.profile().id().equals(p.get().id()))) {
            catalog = null;
        }
        CatalogCache c = catalog();
        if (c != null) {
            c.prime();
        }
        highlight();
    }

    /** Apre il popup dei completamenti, come Ctrl+Spazio. */
    public void complete() {
        completion.show();
    }

    /** Le proposte alla posizione data, come le darebbe il popup: per le prove. */
    public List<CompletionItem> completionsAt(int caret) {
        return completions(caret);
    }

    private Optional<DatabasePlugin> plugin() {
        return profile.get().flatMap(p -> app.plugins().byId(p.driverId()));
    }

    private SqlFlavor flavor() {
        return plugin().map(DatabasePlugin::flavor).orElse(SqlFlavor.STANDARD);
    }

    private void highlight() {
        String text = code.getText();
        if (text.length() > 500_000) {
            return;
        }
        code.setStyleSpans(0, SqlHighlighter.highlight(text, flavor()));
    }

    private CatalogCache catalog() {
        Optional<ConnectionProfile> p = profile.get();
        if (p.isEmpty()) {
            return null;
        }
        if (catalog == null) {
            catalog = new CatalogCache(app, p.get(), () -> Platform.runLater(completion::reload), completion::reload);
        }
        return catalog;
    }

    private List<CompletionItem> completions(int caret) {
        CatalogCache c = catalog();
        if (c != null) {
            c.prime();
        }
        String dialect = plugin().map(DatabasePlugin::id).orElse(null);
        if (completer == null || (dialect == null ? completerDialect != null : !dialect.equals(completerDialect))) {
            completer = new SqlCompleter(ExplanationTexts.texts(
                    plugin().map(DatabasePlugin::sqlFunctions).orElse(java.util.Map.of())));
            completerDialect = dialect;
        }
        List<Completion> found = completer.complete(code.getText(), caret, flavor(),
                c == null ? deer.client.sqltools.CatalogView.EMPTY : c);
        List<CompletionItem> out = new ArrayList<>(Math.min(found.size(), 200));
        for (Completion x : found) {
            if (out.size() >= 200) {
                break;
            }
            out.add(new CompletionItem(x.label(), x.insertText(), x.kind().name().toLowerCase(Locale.ROOT),
                    x.detail() == null ? "" : x.detail(), x.replaceStart(), x.replaceEnd()));
        }
        return out;
    }
}

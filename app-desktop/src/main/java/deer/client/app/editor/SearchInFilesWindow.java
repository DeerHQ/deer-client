package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.ScriptSearch;
import deer.client.app.ui.A11y;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.regex.PatternSyntaxException;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * La ricerca negli script della cartella degli script: un testo o
 * un'espressione regolare, maiuscole, parole intere; l'elenco dei risultati
 * con file, riga e testo; Invio o doppio clic aprono il file alla riga. La
 * ricerca gira in un thread a parte e si annulla con una nuova.
 */
public final class SearchInFilesWindow {
    private final AppContext app;
    private final BiConsumer<Path, Integer> open;
    private final TextField query = new TextField();
    private final CheckBox caseSensitive = new CheckBox(I18n.t("searchFiles.case"));
    private final CheckBox regex = new CheckBox(I18n.t("searchFiles.regex"));
    private final CheckBox word = new CheckBox(I18n.t("searchFiles.word"));
    private final ListView<ScriptSearch.Hit> hits = A11y.name(new ListView<>(), I18n.t("searchFiles.results"));
    private final Label status = new Label();
    private AtomicBoolean cancelled = new AtomicBoolean();
    private Path folder;
    private Stage stage;

    private SearchInFilesWindow(AppContext app, BiConsumer<Path, Integer> open) {
        this.app = app;
        this.open = open;
    }

    /**
     * Apre la finestra.
     *
     * @param app il contesto, per la cartella degli script
     * @param open apre un file alla riga (da 1)
     * @return la finestra
     */
    public static SearchInFilesWindow show(AppContext app, BiConsumer<Path, Integer> open) {
        SearchInFilesWindow w = new SearchInFilesWindow(app, open);
        w.build();
        return w;
    }

    private void build() {
        folder = app.scriptsFolder();
        A11y.name(query, I18n.t("searchFiles.query"));
        query.setPromptText(I18n.t("searchFiles.hint"));
        HBox.setHgrow(query, Priority.ALWAYS);
        Button search = new Button(I18n.t("searchFiles.search"));
        search.setDefaultButton(true);
        search.setOnAction(e -> search());
        HBox top = new HBox(8, query, search);
        top.setAlignment(Pos.CENTER_LEFT);
        HBox options = new HBox(12, caseSensitive, regex, word);
        Label where = new Label(I18n.t("searchFiles.folder", folder));
        where.getStyleClass().add("tool-status");
        VBox header = new VBox(6, top, options, where);
        header.setPadding(new Insets(8));
        hits.setPlaceholder(new Label(I18n.t("searchFiles.none")));
        hits.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(ScriptSearch.Hit h, boolean empty) {
                super.updateItem(h, empty);
                if (empty || h == null) {
                    setText(null);
                    return;
                }
                Path rel = h.file().startsWith(folder) ? folder.relativize(h.file()) : h.file();
                setText(rel + ":" + h.line() + "   " + h.preview());
            }
        });
        hits.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                openSelected();
            }
        });
        hits.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected();
            }
        });
        status.getStyleClass().add("tool-status");
        status.setPadding(new Insets(4, 8, 4, 8));
        BorderPane root = new BorderPane(hits, header, null, status, null);
        root.getStyleClass().add("search-files-window");
        stage = WritingWindows.open(I18n.t("searchFiles.title"), root, 820, 560);
        query.requestFocus();
    }

    /** Cerca il testo scritto. */
    void search() {
        cancelled.set(true);
        AtomicBoolean mine = new AtomicBoolean();
        cancelled = mine;
        ScriptSearch.Query q = new ScriptSearch.Query(query.getText(), caseSensitive.isSelected(),
                regex.isSelected(), word.isSelected());
        if (q.text().isEmpty()) {
            hits.getItems().clear();
            status.setText("");
            return;
        }
        try {
            ScriptSearch.pattern(q);
        } catch (PatternSyntaxException e) {
            status.setText(I18n.t("searchFiles.badRegex", e.getDescription()));
            return;
        }
        status.setText(I18n.t("searchFiles.searching"));
        Path where = folder;
        CompletableFuture<ScriptSearch.Result> work = CompletableFuture.supplyAsync(() -> {
            try {
                return ScriptSearch.search(where, q, mine::get);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background());
        Fx.on(work, r -> {
            if (mine.get()) {
                return;
            }
            hits.getItems().setAll(r.hits());
            status.setText(r.truncated() ? I18n.t("searchFiles.truncated", r.hits().size(), r.files())
                    : I18n.t("searchFiles.summary", r.hits().size(), r.files()));
            if (!r.hits().isEmpty()) {
                hits.getSelectionModel().selectFirst();
            }
        }, e -> status.setText(Fx.message(e)));
    }

    private void openSelected() {
        ScriptSearch.Hit h = hits.getSelectionModel().getSelectedItem();
        if (h != null) {
            open.accept(h.file(), h.line());
        }
    }

    /**
     * Cerca un testo, come se lo si fosse scritto: serve alle prove.
     *
     * @param text il testo
     */
    public void searchFor(String text) {
        query.setText(text);
        search();
    }

    /** @return i risultati mostrati */
    public java.util.List<ScriptSearch.Hit> results() {
        return java.util.List.copyOf(hits.getItems());
    }

    /** Apre il risultato selezionato, come Invio: serve alle prove. */
    public void openFirst() {
        hits.getSelectionModel().selectFirst();
        openSelected();
    }

    /** @return la finestra */
    public Stage stage() {
        return stage;
    }
}

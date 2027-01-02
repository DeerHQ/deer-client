package deer.client.app.editor;

import deer.client.app.shell.ScriptFiles;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.PlainCodeArea;
import deer.client.history.QueryHistory;
import deer.client.sqltools.diff.LineDiff;
import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/**
 * Il confronto affiancato del testo dell'editor con un'altra versione: il
 * file salvato, un altro editor aperto o una voce della cronologia. Le righe
 * tolte, aggiunte e cambiate hanno un colore; le due parti scorrono insieme;
 * «Prossima differenza» porta alla successiva.
 */
final class ScriptDiffWindow {
    /** Una versione con cui confrontare. */
    record Source(String label, Supplier<CompletableFuture<String>> text) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final CodeArea left = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("writing.diff.left"));
    private final CodeArea right = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("writing.diff.right"));
    private final Label summary = new Label();
    private final ComboBox<Source> source = new ComboBox<>();
    private final SqlEditorTab tab;
    private List<Integer> changes = List.of();
    private LineDiff.Result result;
    private Stage stage;

    private ScriptDiffWindow(SqlEditorTab tab) {
        this.tab = tab;
    }

    /**
     * Apre il confronto per un editor.
     *
     * @param app il contesto, per la cronologia
     * @param tab l'editor
     * @return la finestra
     */
    static ScriptDiffWindow show(AppContext app, SqlEditorTab tab) {
        ScriptDiffWindow w = new ScriptDiffWindow(tab);
        w.open(sources(app, tab));
        // Le voci della cronologia si leggono fuori dal thread JavaFX e si aggiungono quando arrivano.
        // La lettura aspetta il suo turno: la finestra, chiusa nel frattempo, non resta in memoria.
        app.history().ifPresent(h -> Fx.onWhileAlive(
                CompletableFuture.supplyAsync(() -> historySources(h), app.background()), w,
                ScriptDiffWindow::addSources, (open, e) -> org.slf4j.LoggerFactory.getLogger(ScriptDiffWindow.class)
                        .warn("Cronologia: {}", e.getMessage())));
        return w;
    }

    /** Il confronto con una sola versione scelta altrove. */
    static void show(SqlEditorTab tab, Source source) {
        new ScriptDiffWindow(tab).open(List.of(source));
    }

    static List<Source> sources(AppContext app, SqlEditorTab tab) {
        List<Source> out = new ArrayList<>();
        Path file = tab.file();
        if (file != null) {
            out.add(new Source(I18n.t("writing.diff.saved", file.getFileName()), () -> CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            return ScriptFiles.read(file);
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }, app.background())));
        }
        if (tab.getTabPane() != null) {
            for (Tab t : tab.getTabPane().getTabs()) {
                if (t instanceof SqlEditorTab other && other != tab) {
                    String text = other.code().getText();
                    out.add(new Source(I18n.t("writing.diff.tab", other.editorTitle()),
                            () -> CompletableFuture.completedFuture(text)));
                }
            }
        }
        return out;
    }

    /** Le ultime trenta voci della cronologia come testi da confrontare. Legge il file: non sul thread JavaFX. */
    static List<Source> historySources(QueryHistory h) {
        List<Source> out = new ArrayList<>();
        try {
            DateTimeFormatter f = DateTimeFormatter.ofPattern("dd/MM HH:mm").withZone(ZoneId.systemDefault());
            for (QueryHistory.Entry e : h.recent(30, null)) {
                String first = e.sql().strip().lines().findFirst().orElse("");
                if (first.length() > 60) {
                    first = first.substring(0, 59) + "…";
                }
                String sql = e.sql();
                out.add(new Source(I18n.t("writing.diff.history", f.format(e.executedAt()), first),
                        () -> CompletableFuture.completedFuture(sql)));
            }
        } catch (java.sql.SQLException e) {
            throw new java.util.concurrent.CompletionException(e);
        }
        return out;
    }

    private void open(List<Source> sources) {
        for (CodeArea a : List.of(left, right)) {
            a.setEditable(false);
            a.getStyleClass().addAll("sql-editor", "sql-diff");
            a.setParagraphGraphicFactory(LineNumberFactory.get(a));
        }
        VirtualizedScrollPane<CodeArea> l = new VirtualizedScrollPane<>(left);
        VirtualizedScrollPane<CodeArea> r = new VirtualizedScrollPane<>(right);
        l.estimatedScrollYProperty().bindBidirectional(r.estimatedScrollYProperty());
        SplitPane split = new SplitPane(l, r);
        source.getItems().setAll(sources);
        source.setPromptText(I18n.t("writing.diff.choose"));
        source.valueProperty().addListener((o, a, b) -> load(b));
        Button next = new Button(I18n.t("writing.diff.next"));
        next.setOnAction(e -> nextChange());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label editorLabel = new Label(I18n.t("writing.diff.editor", tab.editorTitle()));
        HBox top = new HBox(8, new Label(I18n.t("writing.diff.with")), source, next, spacer, editorLabel);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(6));
        summary.getStyleClass().add("tool-status");
        summary.setPadding(new Insets(4, 6, 4, 6));
        BorderPane root = new BorderPane(split, top, null, summary, null);
        root.getStyleClass().add("sql-diff-window");
        stage = WritingWindows.open(I18n.t("writing.diff.title", tab.editorTitle()), root, 1100, 700);
        if (!sources.isEmpty()) {
            source.getSelectionModel().selectFirst();
        } else {
            summary.setText(I18n.t("writing.diff.noSources"));
        }
    }

    /** Aggiunge le versioni arrivate dopo l'apertura; se prima non ce n'erano, sceglie la prima. */
    private void addSources(List<Source> more) {
        if (more.isEmpty()) {
            return;
        }
        boolean none = source.getItems().isEmpty();
        source.getItems().addAll(more);
        if (none) {
            source.getSelectionModel().selectFirst();
        }
    }

    private void load(Source s) {
        if (s == null) {
            return;
        }
        summary.setText(I18n.t("writing.diff.loading"));
        String mine = tab.code().getText();
        Fx.on(s.text().get(), other -> show(other, mine), e -> summary.setText(Fx.message(e)));
    }

    /**
     * Mostra il confronto: a sinistra l'altra versione, a destra l'editor.
     *
     * @param other l'altra versione
     * @param mine il testo dell'editor
     */
    void show(String other, String mine) {
        result = LineDiff.compare(other, mine);
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        List<String> leftStyles = new ArrayList<>();
        List<String> rightStyles = new ArrayList<>();
        List<Integer> marks = new ArrayList<>();
        LineDiff.Kind previous = LineDiff.Kind.EQUAL;
        int row = 0;
        for (LineDiff.Row r : result.rows()) {
            if (row > 0) {
                a.append('\n');
                b.append('\n');
            }
            a.append(r.leftLine() < 0 ? "" : r.left());
            b.append(r.rightLine() < 0 ? "" : r.right());
            switch (r.kind()) {
                case EQUAL -> {
                    leftStyles.add("");
                    rightStyles.add("");
                }
                case DELETED -> {
                    leftStyles.add("diff-deleted");
                    rightStyles.add("diff-filler");
                }
                case INSERTED -> {
                    leftStyles.add("diff-filler");
                    rightStyles.add("diff-inserted");
                }
                case CHANGED -> {
                    leftStyles.add("diff-changed");
                    rightStyles.add("diff-changed");
                }
            }
            if (r.kind() != LineDiff.Kind.EQUAL && previous == LineDiff.Kind.EQUAL) {
                marks.add(row);
            }
            previous = r.kind();
            row++;
        }
        left.replaceText(a.toString());
        right.replaceText(b.toString());
        paint(left, leftStyles);
        paint(right, rightStyles);
        deer.client.app.ui.DiffMarks.apply(left);
        deer.client.app.ui.DiffMarks.apply(right);
        changes = List.copyOf(marks);
        summary.setText(result.same() ? I18n.t("writing.diff.same")
                : I18n.t("writing.diff.summary", result.deleted(), result.inserted(), changes.size()));
    }

    private static void paint(CodeArea area, List<String> styles) {
        for (int i = 0; i < styles.size() && i < area.getParagraphs().size(); i++) {
            if (!styles.get(i).isEmpty()) {
                area.setParagraphStyle(i, List.of(styles.get(i)));
            }
        }
    }

    private void nextChange() {
        if (changes.isEmpty()) {
            return;
        }
        int current = right.getCurrentParagraph();
        int target = changes.stream().filter(c -> c > current).findFirst().orElse(changes.getFirst());
        right.moveTo(target, 0);
        right.showParagraphAtTop(Math.max(0, target - 3));
        left.showParagraphAtTop(Math.max(0, target - 3));
    }

    /** @return l'ultimo confronto mostrato */
    LineDiff.Result result() {
        return result;
    }

    /** @return le versioni tra cui scegliere */
    List<Source> sources() {
        return List.copyOf(source.getItems());
    }

    /** @return la finestra */
    Stage stage() {
        return stage;
    }
}

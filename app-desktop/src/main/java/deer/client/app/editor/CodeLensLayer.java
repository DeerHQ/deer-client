package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.sqleditor.ScriptVariables;
import deer.client.history.QueryHistory;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Scene;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.model.TwoDimensional;

/**
 * Il suggerimento in linea «▶ Esegui · Spiega · ultimo: 120 ms, 42 righe»,
 * in fondo alla prima riga dell'istruzione su cui sta il cursore o su cui
 * passa il mouse: le altre istruzioni restano pulite. Sta in uno strato
 * sopra l'editor, allineato al testo, e non sposta le righe. L'ultima
 * esecuzione viene dalla cronologia, cercata per l'impronta del testo
 * dell'istruzione.
 */
final class CodeLensLayer {
    private static final int MAX_STATEMENTS = 2000;
    /** Lo spazio fra la fine della riga e il suggerimento. */
    private static final double GAP = 12;

    private final AppContext app;
    private final CodeArea code;
    private final EditorScript script;
    private final Supplier<Optional<String>> connectionId;
    private final UnaryOperator<List<SqlStatement>> asWritten;
    private final IntConsumer run;
    private final IntConsumer explain;
    private final Pane layer = new Pane();
    private final Map<Integer, SqlStatement> byLine = new HashMap<>();
    /** Le istruzioni in ordine, con la riga dove comincia ciascuna. */
    private final List<Map.Entry<Integer, SqlStatement>> ordered = new ArrayList<>();
    private final javafx.animation.PauseTransition leave = new javafx.animation.PauseTransition(
            javafx.util.Duration.millis(250));
    private SqlStatement hovered;
    private final Map<String, Optional<QueryHistory.LastRun>> stats = new ConcurrentHashMap<>();
    private final Set<String> asked = ConcurrentHashMap.newKeySet();
    private boolean enabled;
    private boolean placing;
    /** La scena di cui si aspetta il layout, o {@code null} se le posizioni sono buone. */
    private Scene waiting;
    private int layoutsLeft;
    private final Runnable afterLayout = this::afterLayout;
    /** I collegamenti già costruiti, per istruzione: finché non cambiano si spostano e basta. */
    private final Map<SqlStatement, Lens> lenses = new HashMap<>();

    /** Un collegamento costruito, con l'impronta dell'istruzione e l'ultima esecuzione che mostra. */
    private record Lens(HBox box, String key, Optional<QueryHistory.LastRun> last) {}

    /**
     * @param app il contesto, per la cronologia
     * @param code l'editor
     * @param script le istruzioni del testo, divise una volta per tutti
     * @param connectionId la connessione dell'editor, per l'ultima esecuzione
     * @param asWritten le istruzioni con gli a capo con cui si eseguono e stanno nella cronologia: dentro un
     *     valore contano, e l'editor li mostra tutti uguali
     * @param run esegue l'istruzione che comincia a questa posizione
     * @param explain mostra il piano dell'istruzione che comincia a questa posizione
     */
    CodeLensLayer(AppContext app, CodeArea code, EditorScript script, Supplier<Optional<String>> connectionId,
            UnaryOperator<List<SqlStatement>> asWritten, IntConsumer run, IntConsumer explain) {
        this.app = app;
        this.code = code;
        this.script = script;
        this.connectionId = connectionId;
        this.asWritten = asWritten;
        this.run = run;
        this.explain = explain;
        layer.getStyleClass().add("sql-lens-layer");
        layer.setPickOnBounds(false);
        layer.setManaged(false);
        code.estimatedScrollYProperty().addListener((o, a, b) -> place());
        code.getVisibleParagraphs().addListener((javafx.collections.ListChangeListener<Object>) c -> place());
        code.widthProperty().addListener((o, a, b) -> place());
        code.heightProperty().addListener((o, a, b) -> place());
        code.caretPositionProperty().addListener((o, a, b) -> place());
        code.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_MOVED, e -> {
            leave.stop();
            SqlStatement at = null;
            if (enabled && !ordered.isEmpty()) {
                try {
                    at = statementAt(code.hit(e.getX(), e.getY()).getInsertionIndex());
                } catch (RuntimeException ex) {
                    at = null;
                }
            }
            if (at != hovered) {
                hovered = at;
                place();
            }
        });
        // Uscendo dall'editor il suggerimento resta un momento: il tempo di arrivarci sopra con il mouse.
        code.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_EXITED, e -> leave.playFromStart());
        leave.setOnFinished(e -> {
            if (hovered != null && layer.getChildren().stream().noneMatch(javafx.scene.Node::isHover)) {
                hovered = null;
                place();
            }
        });
    }

    /** L'istruzione che contiene la posizione, la stessa che si esegue da lì, o {@code null}. */
    private SqlStatement statementAt(int offset) {
        SqlStatement found = null;
        for (Map.Entry<Integer, SqlStatement> e : ordered) {
            SqlStatement s = e.getValue();
            if (s.start() > offset) {
                break;
            }
            if (offset <= s.end() + 1) {
                // Tra due istruzioni attaccate vale la seconda, come in ScriptModel.statementAt.
                found = s;
            }
        }
        return found;
    }

    /** @return lo strato da mettere sopra l'editor */
    Pane layer() {
        return layer;
    }

    /** @return vero se le righe sopra le istruzioni sono accese */
    boolean enabled() {
        return enabled;
    }

    /**
     * Accende o spegne le righe.
     *
     * @param on vero per accenderle
     */
    void setEnabled(boolean on) {
        enabled = on;
        refresh();
    }

    /**
     * @param line il paragrafo
     * @return vero se sul paragrafo comincia un'istruzione con il suggerimento
     */
    boolean hasLens(int line) {
        return byLine.containsKey(line);
    }

    /** Fino a questa lunghezza le istruzioni si cercano subito; oltre, in background. */
    static final int SYNC_LIMIT = 100_000;

    /** Cresce a ogni richiesta: un risultato vecchio non si usa. */
    private long generation;

    /**
     * Ricalcola dove cominciano le istruzioni: dopo una modifica al testo. Le
     * istruzioni vengono dal modello condiviso dell'editor; su un testo lungo
     * il conto delle righe gira in background.
     */
    void refresh() {
        long gen = ++generation;
        if (!enabled || code.getLength() >= 2_000_000) {
            show(Map.of());
            return;
        }
        script.request(model -> {
            if (gen != generation) {
                return;
            }
            String text = model.text();
            List<SqlStatement> all = model.statements();
            if (text.length() <= SYNC_LIMIT) {
                show(statements(text, all, model.flavor()));
                return;
            }
            try {
                app.background().execute(() -> {
                    Map<Integer, SqlStatement> next = statements(text, all, model.flavor());
                    javafx.application.Platform.runLater(() -> {
                        if (gen == generation) {
                            show(next);
                        }
                    });
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                // L'applicazione si sta chiudendo.
            }
        });
    }

    /** Le istruzioni per paragrafo (riga), dalla prima riga SQL di ognuna. Funzione pura. */
    static Map<Integer, SqlStatement> statements(String text, SqlFlavor flavor) {
        return statements(text, new SqlScriptSplitter(flavor).split(text), flavor);
    }

    /** Come {@link #statements(String, SqlFlavor)}, con le istruzioni già divise. Funzione pura. */
    static Map<Integer, SqlStatement> statements(String text, List<SqlStatement> all, SqlFlavor flavor) {
        Map<Integer, SqlStatement> next = new HashMap<>();
        int line = 0;
        int counted = 0;
        for (SqlStatement s : all) {
            if (next.size() >= MAX_STATEMENTS) {
                break;
            }
            Optional<SqlStatement> sql = sqlPart(text, s, flavor);
            if (sql.isEmpty()) {
                continue;
            }
            int at = Math.min(sql.get().start(), text.length());
            for (; counted < at; counted++) {
                if (text.charAt(counted) == '\n') {
                    line++;
                }
            }
            next.putIfAbsent(line, sql.get());
        }
        return next;
    }

    private void show(Map<Integer, SqlStatement> next) {
        // Posizioni dell'editor, testo come si esegue: l'impronta deve essere quella della cronologia.
        List<Integer> lines = next.keySet().stream().sorted().toList();
        List<SqlStatement> written = next.isEmpty() ? List.of() : asWritten.apply(lines.stream().map(next::get).toList());
        byLine.clear();
        ordered.clear();
        for (int i = 0; i < lines.size(); i++) {
            byLine.put(lines.get(i), written.get(i));
            ordered.add(Map.entry(lines.get(i), written.get(i)));
        }
        hovered = null;
        ask(written.stream().map(SqlStatement::text).toList());
        place();
    }

    /**
     * La parte SQL di un'istruzione, senza le righe dei comandi ({@code @set}...)
     * e dei commenti che la precedono.
     */
    static Optional<SqlStatement> sqlPart(String text, SqlStatement s, SqlFlavor flavor) {
        int end = Math.min(s.end(), text.length());
        int at = s.start();
        int code = ScriptVariables.codeStart(text, at, flavor);
        while (code < end && text.charAt(code) == '@') {
            int lineEnd = text.indexOf('\n', code);
            at = lineEnd < 0 ? end : lineEnd + 1;
            code = ScriptVariables.codeStart(text, at, flavor);
        }
        if (code >= end) {
            return Optional.empty();
        }
        // Un commento a blocco dopo l'ultimo comando resta: si esegue con l'istruzione, e l'impronta lo conta.
        while (at < code && (Character.isWhitespace(text.charAt(at)) || text.startsWith("--", at))) {
            at = text.startsWith("--", at) ? text.indexOf('\n', at) : at + 1;
        }
        String body = text.substring(at, end).strip();
        return Optional.of(new SqlStatement(body, at, at + body.length()));
    }

    private final deer.client.app.ui.Paced again = new deer.client.app.ui.Paced(this::refresh, () -> 500);

    /**
     * Un'istruzione è stata eseguita: la sua ultima esecuzione va riletta.
     *
     * @param sql il testo eseguito
     */
    void executed(String sql) {
        String key = QueryHistory.hash(sql);
        stats.remove(key);
        asked.remove(key);
        // Uno script ne esegue migliaia di seguito, e ogni giro rilegge le istruzioni di tutto il testo.
        again.request();
    }

    /**
     * Chiede alla storia l'ultima esecuzione delle istruzioni non ancora
     * chieste. Impronta e lettura stanno in background: su uno script lungo
     * sono migliaia. Il lavoro non tiene in memoria l'editor: la
     * cronologia risponde a uno alla volta, e con il disco lento una scheda
     * chiusa resterebbe viva finché non tocca a lei.
     */
    private void ask(List<String> sqls) {
        Optional<QueryHistory> history = app.history();
        if (history.isEmpty() || sqls.isEmpty()) {
            return;
        }
        String connection = connectionId.get().orElse(null);
        java.lang.ref.WeakReference<CodeLensLayer> self = new java.lang.ref.WeakReference<>(this);
        Set<String> asked = this.asked;
        Map<String, Optional<QueryHistory.LastRun>> stats = this.stats;
        try {
            app.background().execute(() -> {
                boolean found = false;
                for (String sql : sqls) {
                    if (self.refersTo(null)) {
                        // L'editor non c'è più: nessuno leggerebbe le risposte.
                        return;
                    }
                    String key = QueryHistory.hash(sql);
                    if (!asked.add(key)) {
                        continue;
                    }
                    Optional<QueryHistory.LastRun> last;
                    try {
                        last = history.get().lastRun(connection, sql);
                    } catch (java.sql.SQLException | RuntimeException e) {
                        last = Optional.empty();
                    }
                    stats.put(key, last);
                    found |= last.isPresent();
                }
                CodeLensLayer lens = self.get();
                if (found && lens != null) {
                    Platform.runLater(lens::place);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // L'applicazione si sta chiudendo.
        }
    }

    /** Mette i collegamenti sopra i paragrafi visibili che cominciano un'istruzione. */
    private void place() {
        if (placing) {
            return;
        }
        placing = true;
        Platform.runLater(() -> {
            placing = false;
            layout();
        });
    }

    /**
     * Il testo cambia misura (lo zoom): i collegamenti
     * spariscono, così non ricevono i clic destinati al testo, e tornano al loro
     * posto quando l'editor è stato impaginato di nuovo.
     */
    void invalidate() {
        Scene scene = layer.getScene();
        if (scene == null) {
            return;
        }
        layer.setVisible(false);
        if (waiting != null) {
            waiting.removePostLayoutPulseListener(afterLayout);
        }
        waiting = scene;
        // Due giri: nel primo cambiano gli stili, nel secondo l'editor ha rimisurato le righe.
        layoutsLeft = 2;
        scene.addPostLayoutPulseListener(afterLayout);
        Platform.requestNextPulse();
    }

    private void afterLayout() {
        if (--layoutsLeft > 0) {
            Platform.requestNextPulse();
            return;
        }
        waiting.removePostLayoutPulseListener(afterLayout);
        waiting = null;
        Platform.runLater(() -> {
            if (waiting == null) {
                layout();
                layer.setVisible(true);
            }
        });
    }

    private void layout() {
        // A ogni movimento del cursore: i collegamenti già costruiti si riusano e si spostano. Rifarli
        // a ogni tasto costava nodi nuovi, un giro di CSS e uno di layout.
        List<javafx.scene.Node> wanted = new ArrayList<>();
        Set<SqlStatement> placed = new java.util.HashSet<>();
        try {
            collect(wanted, placed);
        } finally {
            lenses.keySet().retainAll(placed);
            if (!layer.getChildren().equals(wanted)) {
                layer.getChildren().setAll(wanted);
            }
        }
    }

    private void collect(List<javafx.scene.Node> wanted, Set<SqlStatement> placed) {
        if (!enabled || byLine.isEmpty() || layer.getScene() == null) {
            return;
        }
        Set<SqlStatement> shown = new java.util.LinkedHashSet<>();
        SqlStatement atCaret = statementAt(code.getCaretPosition());
        if (atCaret != null) {
            shown.add(atCaret);
        }
        if (hovered != null) {
            shown.add(hovered);
        }
        // Lo strato non ha dimensioni sue: i limiti sono quelli dell'editor.
        Bounds area = code.localToScreen(code.getBoundsInLocal());
        area = area == null ? null : layer.screenToLocal(area);
        if (area == null) {
            return;
        }
        for (SqlStatement s : shown) {
            int line;
            try {
                line = code.offsetToPosition(s.start(), TwoDimensional.Bias.Forward).getMajor();
            } catch (RuntimeException e) {
                continue;
            }
            int length = code.getParagraph(line).length();
            if (length == 0) {
                continue;
            }
            // In fondo alla prima riga dell'istruzione, alla sua altezza: un suggerimento in linea.
            int end = code.getAbsolutePosition(line, length);
            Optional<Bounds> b;
            try {
                b = code.getCharacterBoundsOnScreen(end - 1, end);
            } catch (RuntimeException e) {
                continue;
            }
            if (b.isEmpty()) {
                continue;
            }
            Point2D at = layer.screenToLocal(b.get().getMaxX(), b.get().getMinY());
            if (at == null || at.getY() < area.getMinY() - 2 || at.getY() > area.getMaxY() - b.get().getHeight()) {
                continue;
            }
            Lens known = lenses.get(s);
            String key = known == null ? QueryHistory.hash(s.text()) : known.key();
            Optional<QueryHistory.LastRun> last = stats.getOrDefault(key, Optional.empty());
            if (known == null || !known.last().equals(last)) {
                known = new Lens(lens(s, last), key, last);
                lenses.put(s, known);
                // Fuori dalla scena, o prima del CSS, misura zero: finiva mezza riga più in basso.
                layer.getChildren().add(known.box());
                known.box().applyCss();
            }
            HBox lens = known.box();
            double w = lens.prefWidth(-1);
            double h = lens.prefHeight(-1);
            double x = Math.min(at.getX() + GAP, Math.max(area.getMinX(), area.getMaxX() - w - 16));
            boolean over = x < at.getX() + GAP;
            if (over != lens.getStyleClass().contains("sql-lens-over")) {
                if (over) {
                    lens.getStyleClass().add("sql-lens-over");
                } else {
                    lens.getStyleClass().remove("sql-lens-over");
                }
            }
            // In verticale al centro della riga intera (il paragrafo), non del solo carattere.
            double top = at.getY();
            double height = b.get().getHeight();
            Optional<Integer> visible = code.allParToVisibleParIndex(line);
            if (visible.isPresent()) {
                try {
                    Bounds pb = layer.screenToLocal(code.getVisibleParagraphBoundsOnScreen(visible.get()));
                    if (pb != null && pb.getHeight() < height * 2.5) {
                        top = pb.getMinY();
                        height = pb.getHeight();
                    }
                } catch (RuntimeException e) {
                    // Il paragrafo non è più visibile: resta l'altezza del carattere.
                }
            }
            lens.resizeRelocate(x, top + (height - h) / 2, w, h);
            wanted.add(lens);
            placed.add(s);
        }
    }

    private HBox lens(SqlStatement s, Optional<QueryHistory.LastRun> last) {
        Hyperlink runLink = new Hyperlink("▶ " + I18n.t("writing.lens.run"));
        runLink.getStyleClass().add("sql-lens-run");
        runLink.setOnAction(e -> run.accept(s.start()));
        Hyperlink explainLink = new Hyperlink(I18n.t("writing.lens.explain"));
        explainLink.setOnAction(e -> explain.accept(s.start()));
        HBox box = new HBox(2, runLink, separator(), explainLink);
        last.ifPresent(l -> {
            Label info = new Label(l.rows() >= 0 ? I18n.t("writing.lens.last", l.durationMillis(), l.rows())
                    : I18n.t("writing.lens.lastNoRows", l.durationMillis()));
            info.getStyleClass().add("sql-lens-info");
            box.getChildren().addAll(separator(), info);
        });
        box.getStyleClass().add("sql-lens");
        return box;
    }

    private static Label separator() {
        Label l = new Label("·");
        l.getStyleClass().add("sql-lens-info");
        return l;
    }
}

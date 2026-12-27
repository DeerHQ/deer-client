package deer.client.app.features;

import com.sun.javafx.scene.control.behavior.ListCellBehavior;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleAttribute;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il risultato come testo a colonne fisse ({@link TextTable}), a spaziatura
 * fissa e in sola lettura, con la larghezza massima delle colonne regolabile
 * e un pulsante per copiare tutto.
 *
 * <p>Il testo è una lista di righe ({@link ListView}): si disegnano solo le
 * righe in vista, e una pagina nuova costa le sue righe, non tutto il testo.
 * Prima era una {@code TextArea}, che rifà il layout di tutto il suo testo a
 * ogni cambiamento: 2 s fermi con 50.000 righe. Si scelgono righe
 * intere, e {@code Ctrl+C} ne copia il testo.
 *
 * <p>Le righe nuove, in fondo o in mezzo (un ordinamento acceso), entrano nella
 * lista una volta per fotogramma: quando le pagine arrivano una dietro
 * l'altra, tra un fotogramma e il successivo ce ne stanno più d'una, e la
 * lista cambia una volta sola ({@link TextLines}). Le righe scelte e
 * quella col fuoco restano le stesse. {@link #text()} comprende sempre anche
 * quelle in attesa.
 *
 * <p>Il testo intero (un risultato mostrato da capo, una colonna che si
 * allarga, la larghezza massima che cambia) di un risultato grande si scrive
 * fuori dal thread JavaFX, e la lista si sostituisce in un colpo solo quando è
 * pronto. Intanto restano le righe di prima, se sono ancora tutte tra
 * quelle da mostrare; altrimenti la lista è vuota. Chi chiede il testo
 * ({@link #text()}, {@link #selectedText()}) aspetta quello intero. Una
 * formattazione superata si ferma. Se una fallisce la lista resta vuota, con
 * l'errore accanto al conteggio: si riprova alle righe nuove e a chi chiede il
 * testo. «Copia» e {@code Ctrl+C} invece non aspettano: mentre si formatta,
 * il testo da copiare si scrive a parte e va negli appunti quando è pronto;
 * vale l'ultima copia chiesta, e quella di prima si ferma. Se intanto il
 * testo negli appunti è cambiato, la copia in ritardo non lo sovrascrive.
 * Anche «Copia» di un testo grande già scritto si prepara a parte, ma senza
 * quel confronto.
 * Accanto al conteggio si legge come va.
 *
 * <p>Le righe date a questa vista non si copiano e si leggono anche da un
 * altro thread: chi le dà non le cambia più.
 */
public final class TextResultsView extends BorderPane {
    private static final Logger LOG = LoggerFactory.getLogger(TextResultsView.class);
    /** Fino a queste celle il testo si scrive subito, sul thread JavaFX: costa meno di un fotogramma. */
    private static final int DIRECT_CELLS = 20_000;
    /** L'altezza delle righe prima che il carattere sia noto. */
    private static final double ROW_HEIGHT = 18;

    private final TextLines lines = new TextLines();
    private final ListView<String> list = new ListView<>(lines);
    private final LineSelection selection = new LineSelection(lines, this::focusLine,
            () -> list.getFocusModel().getFocusedIndex(), this::anchorLine);
    private final Spinner<Integer> maxWidth = new Spinner<>(4, 1000, TextTable.DEFAULT_MAX_WIDTH, 5);
    private final Label info = new Label();
    /** Come va la copia scritta a parte: in corso, fatta o lasciata. */
    private final Label copyState = new Label();
    private List<ColumnInfo> columns = List.of();
    private final List<List<Object>> rows = new ArrayList<>();
    /** Le righe il cui testo è nella lista o in attesa del fotogramma: mentre si formatta sono meno di «rows». */
    private final List<List<Object>> listed = new ArrayList<>();
    /** Le colonne del testo mostrato. */
    private List<ColumnInfo> listedColumns = List.of();
    /** La formattazione in corso fuori dal thread JavaFX, o null. Una superata non si guarda più. */
    private CompletableFuture<Formatted> job;
    /** Dice a {@code job} che il suo testo non serve più. */
    private AtomicBoolean stopJob;
    /** Vero se l'ultima formattazione fuori dal thread JavaFX è fallita: la lista è vuota. */
    private boolean failed;
    /** Chi ha scritto il testo mostrato: sa le larghezze delle colonne, per aggiungere righe. */
    private TextTable.Appender written;
    /** Le righe di testo prima di quelle dei dati: intestazione e linea sotto, se ci sono colonne. */
    private int headerLines;
    /** Righe di testo già scritte, da mettere nella lista al prossimo fotogramma. */
    private final PendingLines pending = new PendingLines();
    /** Quante copie sono state chieste: una scritta a parte vale solo se è ancora l'ultima. */
    private int copies;
    /** Dice alla copia che si sta scrivendo a parte che non serve più; null se non ce n'è una. */
    private AtomicBoolean stopCopy;
    private final AnimationTimer addPending = new AnimationTimer() {
        @Override
        public void handle(long now) {
            flush();
        }
    };

    /** Una vista vuota. */
    public TextResultsView() {
        getStyleClass().add("text-results");
        list.getStyleClass().add("text-results-area");
        list.setAccessibleText(I18n.t("access.textResults"));
        list.setSelectionModel(selection);
        list.setFixedCellSize(ROW_HEIGHT);
        list.setCellFactory(v -> new TextLine());
        KeyCombination copyKey = new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN);
        list.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (copyKey.match(e)) {
                copySelected();
                e.consume();
            }
        });
        maxWidth.setEditable(true);
        maxWidth.setPrefWidth(80);
        maxWidth.valueProperty().addListener((o, a, b) -> render());
        info.getStyleClass().add("muted");
        copyState.getStyleClass().addAll("muted", "copy-state");
        Button copy = FeatureSupport.button(I18n.t("features.copy"), null, this::copyAll);
        deer.client.app.ui.Icons.with(copy, deer.client.app.ui.Icon.COPY);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(8, new Label(I18n.t("features.text.maxWidth")), maxWidth, info, copyState, spacer, copy);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 6, 4, 6));
        bar.getStyleClass().add("feature-toolbar");
        setTop(bar);
        setCenter(list);
    }

    /**
     * Una riga di testo. L'altezza fissa delle righe segue il carattere, che
     * cambia con lo zoom dei risultati: una riga non si taglia.
     */
    private final class TextLine extends ListCell<String> {
        TextLine() {
            fontProperty().addListener((o, a, font) -> {
                Text sample = new Text("Àg|");
                sample.setFont(font);
                double height = Math.ceil(sample.getLayoutBounds().getHeight()) + 2;
                if (height != list.getFixedCellSize()) {
                    // Fuori dal calcolo degli stili in corso, che sta disegnando le righe.
                    Platform.runLater(() -> list.setFixedCellSize(height));
                }
            });
        }

        @Override
        protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            setText(empty ? null : item);
        }
    }

    /** «Copia»: tutto il testo, senza fermare la finestra se non è ancora scritto o se è grande. */
    private void copyAll() {
        newCopy();
        if (job != null || failed) {
            copyLater(Formatted::lines);
        } else if (small(rows.size())) {
            copy(this::text);
        } else {
            flush();
            List<String> ready = new ArrayList<>(lines);
            // Le righe sono già scritte, si uniscono soltanto. Il testo negli appunti non si confronta:
            // rileggerne uno grande ferma la finestra, e qui l'attesa è breve.
            copyLater(stop -> joined(ready), () -> true);
        }
    }

    /** {@code Ctrl+C}: il testo delle righe scelte, senza fermare la finestra se si sta riscrivendo. */
    private void copySelected() {
        newCopy();
        flush();
        List<Integer> chosen = chosen();
        if (job == null || chosen.isEmpty()) {
            copy(this::selectedText);
        } else {
            // Quali righe si sono scelte si guarda adesso, sul testo che si vede.
            Picked picked = picked(chosen);
            copyLater(picked::in);
        }
    }

    /** Una copia chiesta supera quella che si sta ancora scrivendo, e la ferma. */
    private void newCopy() {
        copies++;
        if (stopCopy != null) {
            stopCopy.set(true);
            stopCopy = null;
        }
        copyState.setText("");
    }

    /**
     * Scrive a parte il testo delle righe di adesso, ne prende {@code part} e lo
     * mette negli appunti quando è pronto, se intanto non si è chiesta un'altra
     * copia e il testo negli appunti è ancora quello di quando si è chiesta. La
     * formattazione mostrata non si tocca.
     */
    private void copyLater(Function<Formatted, List<String>> part) {
        String before = Clipboard.getSystemClipboard().getString();
        TextTable.Appender writer = writer();
        List<List<Object>> snapshot = new ArrayList<>(rows);
        copyLater(stop -> joined(part.apply(Formatted.of(writer, snapshot, stop))),
                () -> Objects.equals(before, Clipboard.getSystemClipboard().getString()));
    }

    /** Prepara il testo fuori dal thread JavaFX e lo mette negli appunti, se allora {@code allowed} è vero. */
    private void copyLater(Function<BooleanSupplier, String> work, BooleanSupplier allowed) {
        int ticket = copies;
        AtomicBoolean stop = new AtomicBoolean();
        stopCopy = stop;
        copyState.setText(I18n.t("features.text.copying"));
        CompletableFuture.supplyAsync(() -> work.apply(stop::get))
                .whenComplete((text, failure) -> Platform.runLater(() -> {
                    if (ticket != copies) {
                        return;
                    }
                    stopCopy = null;
                    if (failure != null) {
                        copyState.setText("");
                        logFailure(failure);
                        Fx.error(I18n.t("features.copy"), failure);
                    } else if (!allowed.getAsBoolean()) {
                        copyState.setText(I18n.t("features.text.copyDropped"));
                    } else {
                        copyState.setText(copy(() -> text) ? I18n.t("features.text.copied") : "");
                    }
                }));
    }

    /** Copia negli appunti il testo chiesto; se non si riesce a scriverlo lo dice, e torna falso. */
    private boolean copy(Supplier<String> text) {
        try {
            FeatureSupport.copy(text.get());
            return true;
        } catch (RuntimeException | OutOfMemoryError e) {
            logFailure(e);
            Fx.error(I18n.t("features.copy"), e);
            return false;
        }
    }

    /** Solo il tipo dell'errore: il messaggio di un driver può contenere valori delle righe. */
    private static void logFailure(Throwable failure) {
        LOG.warn("Testo del risultato non scritto: {}", Fx.unwrap(failure).getClass().getName());
    }

    /** Mostra un risultato. */
    public void setData(List<ColumnInfo> newColumns, List<List<Object>> newRows) {
        // L'esito di una copia del risultato di prima non si tiene; una ancora in corso resta detta.
        if (stopCopy == null) {
            copyState.setText("");
        }
        columns = List.copyOf(newColumns);
        rows.clear();
        rows.addAll(newRows);
        render();
    }

    /**
     * Righe in più in fondo a quelle mostrate: una pagina appena caricata. Se
     * nessun valore è più largo della sua colonna le righe nuove si
     * aggiungono in fondo, e chi legge resta dov'è; altrimenti tutte le righe
     * cambiano larghezza e il testo si riscrive, come con {@link #setData}.
     */
    public void appendRows(List<List<Object>> more) {
        int[] at = new int[more.size()];
        for (int i = 0; i < at.length; i++) {
            at[i] = rows.size() + i;
        }
        insertRows(at, more);
    }

    /**
     * Righe nuove in mezzo a quelle mostrate: una pagina con un ordinamento
     * acceso. {@code at[i]} è la posizione di {@code added.get(i)}
     * tra le righe mostrate dopo l'aggiunta, in ordine crescente. Se nessun
     * valore è più largo della sua colonna si scrivono le sole righe nuove;
     * altrimenti il testo si riscrive.
     */
    public void insertRows(int[] at, List<List<Object>> added) {
        // Mentre si formatta, «written» non si tocca: le righe nuove si aggiungono quando il testo arriva.
        List<String> text = job != null || written == null ? null : written.appendLines(added);
        insertAt(rows, at, added);
        if (job != null) {
            showFormatting();
            return;
        }
        if (text == null) {
            render();
            return;
        }
        insertAt(listed, at, added);
        info.setText(I18n.t("features.text.rows", rows.size()));
        if (!text.isEmpty()) {
            int[] where = new int[at.length];
            for (int i = 0; i < at.length; i++) {
                where[i] = headerLines + at[i];
            }
            pending.add(where, text);
            addPending.start();
        }
    }

    /**
     * Mette {@code added.get(i)} alla posizione {@code at[i]} della lista che ne
     * risulta ({@code at} è crescente), spostando ogni elemento una volta sola:
     * un {@code add} per riga sposta mezza lista a ogni riga, cioè 200 volte a
     * pagina con un ordinamento.
     */
    static <T> void insertAt(List<T> list, int[] at, List<T> added) {
        int from = list.size() - 1;
        list.addAll(added);
        int next = at.length - 1;
        for (int to = list.size() - 1; next >= 0; to--) {
            list.set(to, to == at[next] ? added.get(next--) : list.get(from--));
        }
    }

    /**
     * Mette nella lista le righe in attesa del fotogramma: le righe scelte si
     * spostano in un passaggio solo ({@link LineSelection}). Il fuoco si
     * rimette a mano: con un cambiamento in più tratti quello di JavaFX si
     * sposta di tutte le righe aggiunte, anche di quelle dopo di lui.
     */
    private void flush() {
        addPending.stop();
        if (pending.isEmpty()) {
            return;
        }
        int[] at = pending.at();
        List<String> added = pending.lines();
        pending.clear();
        int focused = list.getFocusModel().getFocusedIndex();
        boolean inside = at[0] < lines.size();
        selection.insert(at, added);
        if (inside && focused >= 0) {
            list.getFocusModel().focus(PendingLines.shifted(focused, at));
        }
    }

    /** Il fuoco su una riga, detto anche al lettore di schermo come fa JavaFX. */
    private void focusLine(int index) {
        list.getFocusModel().focus(index);
        list.notifyAccessibleAttributeChanged(AccessibleAttribute.FOCUS_ITEM);
    }

    /** La riga da cui parte Maiusc con le frecce o con il clic, segnata dove la cerca la {@code ListView}. */
    private void anchorLine(int index) {
        ListCellBehavior.setAnchor(list, index, false);
    }

    /** Quante righe sono mostrate. */
    public int rowCount() {
        return rows.size();
    }

    /** Vero se le colonne date sono quelle mostrate. */
    public boolean hasColumns(List<ColumnInfo> other) {
        return columns.equals(other);
    }

    /** Cambia la larghezza massima di una colonna. */
    public void setMaxColumnWidth(int width) {
        maxWidth.getValueFactory().setValue(Math.max(4, width));
    }

    /** Vero se il testo intero si sta scrivendo fuori dal thread JavaFX. */
    public boolean formatting() {
        return job != null;
    }

    /** Il testo di tutte le righe, ognuna seguita da un a capo. Se si sta formattando, aspetta. */
    public String text() {
        finish();
        flush();
        return joined(lines);
    }

    /** Il testo delle righe scelte, nell'ordine in cui si vedono. */
    public String selectedText() {
        flush();
        List<Integer> chosen = chosen();
        if (job != null && !chosen.isEmpty()) {
            // Sul testo di prima, mentre quello nuovo si scrive: si aspetta, e si copiano le stesse righe.
            Picked picked = picked(chosen);
            finish();
            return joined(picked.in(new Formatted(written, listed, lines)));
        }
        List<String> out = new ArrayList<>(chosen.size());
        for (int i : chosen) {
            if (i >= 0 && i < lines.size()) {
                out.add(lines.get(i));
            }
        }
        return joined(out);
    }

    private List<Integer> chosen() {
        // Già in ordine: LineSelection le tiene crescenti.
        return new ArrayList<>(selection.getSelectedIndices());
    }

    /** Le righe scelte sul testo mostrato. Quelle di prima ci sono ancora tutte (vedi {@link #render}). */
    private Picked picked(List<Integer> chosen) {
        int header = lines.size() - listed.size();
        List<Integer> heading = new ArrayList<>();
        Set<List<Object>> data = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i : chosen) {
            if (i >= 0 && i < header) {
                heading.add(i);
            } else if (i >= header && i < lines.size()) {
                data.add(listed.get(i - header));
            }
        }
        return new Picked(heading, data);
    }

    /** Le righe scelte di un testo, da ritrovare in quello riscritto: dell'intestazione il posto, delle altre la riga. */
    private record Picked(List<Integer> heading, Set<List<Object>> data) {
        List<String> in(Formatted text) {
            int header = text.lines().size() - text.rows().size();
            List<String> out = new ArrayList<>(heading.size() + data.size());
            for (int i : heading) {
                out.add(text.lines().get(i));
            }
            for (int i = 0; i < text.rows().size(); i++) {
                if (data.contains(text.rows().get(i))) {
                    out.add(text.lines().get(header + i));
                }
            }
            return out;
        }
    }

    private static String joined(List<String> text) {
        StringBuilder sb = new StringBuilder();
        for (String line : text) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** Scrive il testo intero: subito se è piccolo, se no fuori dal thread JavaFX. */
    private void render() {
        flush();
        cancel();
        failed = false;
        TextTable.Appender writer = writer();
        List<List<Object>> snapshot = new ArrayList<>(rows);
        if (small(snapshot.size())) {
            publish(Formatted.of(writer, snapshot));
            return;
        }
        // Il testo di prima resta solo se dice ancora il vero: stesse colonne, e righe che ci sono ancora tutte.
        if (!listedColumns.equals(columns) || !within(listed, snapshot)) {
            listed.clear();
            lines.clear();
        }
        start(stop -> Formatted.of(writer, snapshot, stop));
    }

    /** Il testo di quello in corso non serve più: lo si ferma e non si guarda. */
    private void cancel() {
        if (job != null) {
            stopJob.set(true);
            job = null;
        }
    }

    private boolean small(int rowsToWrite) {
        return (long) rowsToWrite * columns.size() <= DIRECT_CELLS;
    }

    private void start(Function<BooleanSupplier, Formatted> work) {
        AtomicBoolean stop = new AtomicBoolean();
        CompletableFuture<Formatted> started = CompletableFuture.supplyAsync(() -> work.apply(stop::get));
        job = started;
        stopJob = stop;
        showFormatting();
        started.whenComplete((done, failure) -> Platform.runLater(() -> {
            if (job != started) {
                return;
            }
            if (failure == null) {
                accept(done);
            } else {
                fail(failure);
            }
        }));
    }

    /** La formattazione è fallita: niente testo a metà né righe di prima, e l'errore si vede. */
    private void fail(Throwable failure) {
        job = null;
        failed = true;
        written = null;
        addPending.stop();
        pending.clear();
        listed.clear();
        lines.clear();
        logFailure(failure);
        info.setText(Fx.message(failure));
    }

    private void showFormatting() {
        info.setText(I18n.t("features.text.formatting", rows.size()));
    }

    /** Il testo è arrivato: se intanto sono arrivate righe, si aggiungono prima di mostrarlo. */
    private void accept(Formatted done) {
        int missing = rows.size() - done.rows().size();
        if (missing == 0) {
            publish(done);
            return;
        }
        List<List<Object>> snapshot = new ArrayList<>(rows);
        Formatted extended;
        try {
            extended = small(missing) ? done.extend(snapshot, false, () -> false) : null;
        } catch (RuntimeException | OutOfMemoryError e) {
            // Un valore illeggibile arrivato mentre si formattava: come una formattazione fallita.
            fail(e);
            return;
        }
        if (extended != null) {
            publish(extended);
        } else {
            start(stop -> done.extend(snapshot, true, stop));
        }
    }

    /**
     * Aspetta la formattazione in corso, se c'è, e mostra il testo. Se è
     * fallita si riprova qui: se fallisce ancora l'errore arriva a chi chiede.
     */
    private void finish() {
        while (job != null) {
            Formatted done;
            try {
                done = job.join();
            } catch (CompletionException e) {
                fail(e);
                break;
            }
            accept(done);
        }
        if (failed) {
            publish(Formatted.of(writer(), new ArrayList<>(rows)));
        }
    }

    /** Chi scrive il testo delle colonne di adesso, con la larghezza massima di adesso. */
    private TextTable.Appender writer() {
        Integer w = maxWidth.getValue();
        return new TextTable.Appender(columns, w == null ? TextTable.DEFAULT_MAX_WIDTH : w);
    }

    private void publish(Formatted done) {
        job = null;
        failed = false;
        // Le righe in attesa stanno già in «rows», quindi nel testo appena scritto.
        addPending.stop();
        pending.clear();
        written = done.writer();
        listedColumns = columns;
        listed.clear();
        listed.addAll(done.rows());
        headerLines = columns.isEmpty() ? 0 : 2;
        replaceLines(done.lines());
        info.setText(I18n.t("features.text.rows", rows.size()));
    }

    /**
     * Mette nella lista un altro testo. Il fuoco va, come fa JavaFX quando una
     * lista è sostituita, sulla riga con lo stesso testo o sulla prima: qui
     * l'avviso dice righe tolte e righe aggiunte ({@link TextLines#setAll}), e
     * JavaFX lo lascerebbe al numero di prima.
     */
    private void replaceLines(List<String> text) {
        boolean replaced = !lines.isEmpty() && !text.isEmpty();
        lines.setAll(text);
        if (replaced) {
            String focused = list.getFocusModel().getFocusedItem();
            list.getFocusModel().focus(focused == null ? 0 : Math.max(0, lines.indexOf(focused)));
        }
    }

    /** Vero se le righe di {@code some} stanno tutte in {@code all}, nello stesso ordine: le stesse, non uguali. */
    private static boolean within(List<List<Object>> some, List<List<Object>> all) {
        int k = 0;
        for (int i = 0; k < some.size() && i < all.size(); i++) {
            if (all.get(i) == some.get(k)) {
                k++;
            }
        }
        return k == some.size();
    }

    /**
     * Il testo scritto per certe righe: intestazione e linea sotto, poi una
     * riga di testo per riga. Non tocca JavaFX.
     */
    record Formatted(TextTable.Appender writer, List<List<Object>> rows, List<String> lines) {
        static Formatted of(TextTable.Appender writer, List<List<Object>> rows) {
            return of(writer, rows, () -> false);
        }

        /** Come {@link #of(TextTable.Appender, List)}, e si ferma se {@code stop} diventa vero. */
        static Formatted of(TextTable.Appender writer, List<List<Object>> rows, BooleanSupplier stop) {
            return new Formatted(writer, rows, writer.startLines(rows, stop));
        }

        /**
         * Il testo di {@code now}, che ha le righe di prima, nello stesso
         * ordine, e altre in mezzo o in fondo: si scrivono le sole nuove. Se
         * una allarga una colonna si riscrive tutto, o si torna {@code null}
         * se {@code mayRewrite} è falso.
         */
        Formatted extend(List<List<Object>> now, boolean mayRewrite, BooleanSupplier stop) {
            List<List<Object>> added = new ArrayList<>(now.size() - rows.size());
            int k = 0;
            for (List<Object> row : now) {
                if (k < rows.size() && row == rows.get(k)) {
                    k++;
                } else {
                    added.add(row);
                }
            }
            List<String> extra = writer.appendLines(added);
            if (extra == null) {
                return mayRewrite ? of(writer, now, stop) : null;
            }
            int header = lines.size() - rows.size();
            List<String> all = new ArrayList<>(header + now.size());
            all.addAll(lines.subList(0, header));
            int old = 0;
            int fresh = 0;
            for (List<Object> row : now) {
                if (old < rows.size() && row == rows.get(old)) {
                    all.add(lines.get(header + old++));
                } else {
                    all.add(extra.get(fresh++));
                }
            }
            return new Formatted(writer, now, all);
        }
    }
}

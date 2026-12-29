package deer.client.app.widgets;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.IntPredicate;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Popup;
import javafx.stage.Screen;
import org.fxmisc.richtext.CodeArea;

/**
 * Popup di completamento per una {@link CodeArea}. Le proposte arrivano da
 * un provider che riceve la posizione del cursore ({@link #setProvider}): è
 * chiamato sul thread dell'interfaccia a ogni tasto mentre il popup è
 * aperto, quindi deve rispondere in fretta (dati già in memoria).
 *
 * <p>Il popup si apre sotto il cursore. Su e giù scelgono, Invio o Tab
 * inseriscono, Esc chiude, un clic inserisce. Si chiude da solo quando il
 * cursore esce dalla parola che si stava completando, quando l'editor perde
 * il focus o quando il provider non ha più proposte. I tasti si intercettano
 * con un filtro sull'editor installato solo mentre il popup è aperto: le
 * altre scorciatoie non cambiano.
 *
 * <p>Un elenco chiesto mentre il catalogo si sta ancora leggendo
 * ({@link #setPending}) si completa da sé con {@link #reload}, finché l'utente
 * non fa altro: un tasto, un clic o la rotella, il testo o il cursore che
 * cambiano, l'editor che perde il focus. Con i soli schemi e le tabelle in
 * arrivo il popup non si apre subito: aspetta loro, al più tre secondi dalla
 * richiesta.
 */
public final class CompletionPopup {
    private static final double CELL_HEIGHT = 24;
    private static final int VISIBLE_ROWS = 10;
    private static final int CONTEXT = 256;

    private final CodeArea area;
    private final Popup popup = new Popup();
    private final ListView<CompletionItem> list = A11y.name(new ListView<>(), I18n.t("access.completionList"));
    private final EventHandler<KeyEvent> keyFilter = this::onKeyPressed;
    private final PauseTransition autoTimer = new PauseTransition();
    private Function<Integer, List<CompletionItem>> provider = caret -> List.of();
    private boolean filterInstalled;
    private boolean refreshQueued;
    private boolean inserting;
    private boolean autoActivation;
    private int autoActivationChars = 3;
    private IntPredicate firstCharPosition = caret -> false;
    private int anchor;
    private java.util.function.BooleanSupplier pending = () -> false;
    private java.util.function.BooleanSupplier awaitingTables = () -> false;
    /** Vero se un elenco chiesto a catalogo incompleto può ancora aggiornarsi da sé. */
    private boolean waiting;
    /** Vero se a quella richiesta il popup era aperto: se poi è chiuso, lo ha chiuso qualcuno. */
    private boolean waitingShown;
    /** Quanto si aspettano le tabelle prima di mostrare l'elenco che c'è. */
    private final PauseTransition giveUp = new PauseTransition(javafx.util.Duration.seconds(3));
    private boolean gaveUp;
    private javafx.scene.Scene watched;
    private final EventHandler<javafx.event.Event> userActed = this::onUserActed;
    private java.util.function.BooleanSupplier acceptTab = () -> true;
    private java.util.function.BooleanSupplier tabFirst = () -> false;
    private java.util.function.BooleanSupplier acceptEnter = () -> true;

    /** Crea il popup per l'editor {@code area}; non si apre finché non serve. */
    public CompletionPopup(CodeArea area) {
        this.area = area;
        list.getStyleClass().add("completion-list");
        list.setFocusTraversable(false);
        list.setFixedCellSize(CELL_HEIGHT);
        list.setPrefWidth(460);
        list.setCellFactory(v -> new ItemCell());
        popup.getContent().add(list);
        popup.setAutoHide(true);
        popup.setHideOnEscape(false);
        popup.setConsumeAutoHidingEvents(false);
        popup.setOnHidden(e -> removeFilter());
        list.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, userActed);
        list.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, userActed);

        area.caretPositionProperty().addListener((o, a, b) -> {
            stopWaiting();
            queueRefresh();
        });
        // Non textProperty(): un ascoltatore lì costruisce la stringa intera a ogni tasto.
        area.plainTextChanges().subscribe(c -> {
            stopWaiting();
            queueRefresh();
        });
        area.focusedProperty().addListener((o, was, now) -> {
            if (!now) {
                stopWaiting();
                Platform.runLater(() -> {
                    if (!area.isFocused()) {
                        hide();
                    }
                });
            }
        });
        area.addEventHandler(KeyEvent.KEY_TYPED, this::onKeyTyped);
        autoTimer.setOnFinished(e -> autoActivate());
        giveUp.setOnFinished(e -> {
            gaveUp = true;
            reload();
        });
        setAutoActivation(false, java.time.Duration.ofMillis(300));
    }

    /**
     * Imposta chi fornisce le proposte: riceve la posizione del cursore e
     * restituisce le proposte già filtrate per il testo scritto, in ordine.
     */
    public void setProvider(Function<Integer, List<CompletionItem>> provider) {
        this.provider = provider == null ? caret -> List.of() : provider;
    }

    /** Chi dice se le proposte possono ancora crescere senza che l'utente faccia nulla. */
    public void setPending(java.util.function.BooleanSupplier pending) {
        this.pending = pending == null ? () -> false : pending;
    }

    /** Chi dice se le tabelle che l'elenco deve proporre non sono ancora arrivate. */
    public void setAwaitingTables(java.util.function.BooleanSupplier awaiting) {
        this.awaitingTables = awaiting == null ? () -> false : awaiting;
    }

    /**
     * Se un elenco arrivato da sé si può mostrare. Non si apre né si cambia con
     * i soli schemi mentre le tabelle stanno arrivando: la prima riga sarebbe
     * uno schema, che poi cambierebbe posto. Un elenco aperto non si
     * sostituisce se nel nuovo non c'è la riga evidenziata, per esempio perché
     * oltre il limite delle proposte: un Invio inserirebbe un'altra cosa.
     */
    public static boolean presentable(boolean showing, CompletionItem selected, List<CompletionItem> next,
            boolean awaitingTables) {
        if (next.isEmpty() || awaitingTables && next.stream().allMatch(i -> i.kind().equals("schema"))) {
            return false;
        }
        return !showing || selected == null || next.stream().anyMatch(i -> same(i, selected));
    }

    private static boolean same(CompletionItem a, CompletionItem b) {
        return a.label().equals(b.label()) && a.kind().equals(b.kind());
    }

    /**
     * Il catalogo ha caricato altro: se un elenco era stato chiesto prima e
     * l'utente non ha fatto altro, si aggiorna o compare, se
     * {@link #presentable} lo permette. La proposta scelta resta scelta; il
     * fuoco non si sposta e nulla si inserisce da solo.
     */
    public void reload() {
        if (!waiting) {
            return;
        }
        if (waitingShown && !popup.isShowing() || !area.isFocused() || area.getSelection().getLength() > 0
                || area.getScene() == null || area.getScene().getWindow() == null
                || !area.getScene().getWindow().isFocused()) {
            stopWaiting();
            return;
        }
        int caret = area.getCaretPosition();
        List<CompletionItem> items = ask(caret);
        // Dopo la richiesta, come in open(): può far ripartire una lettura fallita.
        boolean more = pending.getAsBoolean();
        // Un elenco che non si può mostrare non chiude quello che si vede.
        if (presentable(popup.isShowing(), list.getSelectionModel().getSelectedItem(), items,
                !gaveUp && awaitingTables.getAsBoolean())) {
            if (!popup.isShowing() || !items.equals(list.getItems())) {
                present(caret, items);
            }
            waitingShown = popup.isShowing();
        }
        if (!more) {
            stopWaiting();
        }
    }

    private void startWaiting() {
        stopWaiting();
        waiting = true;
        gaveUp = false;
        waitingShown = popup.isShowing();
        watched = area.getScene();
        if (watched != null) {
            watched.addEventFilter(KeyEvent.KEY_PRESSED, userActed);
            watched.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, userActed);
            watched.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, userActed);
        }
        // Anche con l'elenco ancora vuoto: gli schemi possono arrivare prima delle tabelle.
        giveUp.playFromStart();
    }

    private void stopWaiting() {
        waiting = false;
        giveUp.stop();
        if (watched != null) {
            watched.removeEventFilter(KeyEvent.KEY_PRESSED, userActed);
            watched.removeEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, userActed);
            watched.removeEventFilter(javafx.scene.input.ScrollEvent.SCROLL, userActed);
            watched = null;
        }
    }

    private void onUserActed(javafx.event.Event e) {
        // Un modificatore da solo (Ctrl lasciato e ripremuto) non è «fare altro».
        if (!(e instanceof KeyEvent k && k.getCode().isModifierKey())) {
            stopWaiting();
        }
    }

    /**
     * Apertura esplicita (per esempio Ctrl+Spazio): chiede le proposte e apre
     * il popup se ce ne sono; se ce n'è una sola la inserisce subito.
     */
    public void show() {
        open(true);
    }

    /** Vero se il popup è aperto. */
    public boolean isShowing() {
        return popup.isShowing();
    }

    /** Chiude il popup. */
    public void hide() {
        stopWaiting();
        autoTimer.stop();
        if (popup.isShowing()) {
            popup.hide();
        }
        removeFilter();
    }

    /**
     * Attiva o spegne l'apertura automatica: dopo {@code delay} senza tasti,
     * se il cursore segue un punto o un identificatore lungo almeno
     * {@link #setAutoActivationChars(int) N} caratteri, o anche uno solo nelle
     * posizioni di {@link #setFirstCharPosition}. Spenta all'inizio.
     */
    public void setAutoActivation(boolean enabled, java.time.Duration delay) {
        autoActivation = enabled;
        long millis = delay == null ? 300 : Math.max(0, delay.toMillis());
        autoTimer.setDuration(javafx.util.Duration.millis(millis));
        if (!enabled) {
            autoTimer.stop();
        }
    }

    /** Quanti caratteri di identificatore servono all'apertura automatica (almeno 1, predefinito 3). */
    public void setAutoActivationChars(int chars) {
        autoActivationChars = Math.max(1, chars);
    }

    /**
     * Dove l'apertura automatica basta un carattere, per esempio al posto del
     * nome di una tabella. Si chiede dopo la pausa, non a ogni tasto, e solo
     * per le parole più corte della soglia.
     */
    public void setFirstCharPosition(IntPredicate position) {
        firstCharPosition = position == null ? caret -> false : position;
    }

    /**
     * Quali tasti accettano la proposta scelta: Tab, Invio o entrambi. Si
     * leggono a ogni tasto, quindi possono seguire le preferenze. Un tasto che
     * non accetta chiude il popup e arriva al testo.
     *
     * @param tab chi dice se Tab accetta
     * @param enter chi dice se Invio accetta
     */
    public void setAcceptKeys(java.util.function.BooleanSupplier tab, java.util.function.BooleanSupplier enter) {
        acceptTab = tab == null ? () -> true : tab;
        acceptEnter = enter == null ? () -> true : enter;
    }

    /** Le proposte mostrate ora (vuota se il popup è chiuso). */
    public List<CompletionItem> items() {
        return isShowing() ? List.copyOf(list.getItems()) : List.of();
    }

    /**
     * Dove sta il cursore sullo schermo. RichTextFX non dà i limiti del
     * cursore mentre lampeggia spento o se l'area non ha il fuoco: allora si
     * usano quelli del carattere prima del cursore (o di quello dopo).
     */
    private Optional<Bounds> caretBounds() {
        Optional<Bounds> b = area.getCaretBounds();
        if (b.isPresent()) {
            return b;
        }
        int caret = area.getCaretPosition();
        int length = area.getLength();
        if (length == 0) {
            return Optional.empty();
        }
        if (caret > 0) {
            Optional<Bounds> before = area.getCharacterBoundsOnScreen(caret - 1, caret);
            if (before.isPresent()) {
                Bounds c = before.get();
                return Optional.of(new javafx.geometry.BoundingBox(c.getMaxX(), c.getMinY(), 1, c.getHeight()));
            }
        }
        return area.getCharacterBoundsOnScreen(Math.min(caret, length - 1), Math.min(caret + 1, length))
                .map(c -> new javafx.geometry.BoundingBox(c.getMinX(), c.getMinY(), 1, c.getHeight()));
    }

    private void open(boolean explicit) {
        int caret = area.getCaretPosition();
        List<CompletionItem> items = ask(caret);
        // Dopo la richiesta, che è ciò che avvia la lettura di quello che manca.
        boolean more = pending.getAsBoolean();
        if (items.isEmpty()) {
            hide();
        } else if (!isShowing() && !presentable(false, null, items, awaitingTables.getAsBoolean())) {
            // Solo schemi e le tabelle in arrivo: l'elenco si apre con loro, con la lettura fallita
            // (il catalogo chiama reload) o, se non arriva niente, con gli schemi dopo l'attesa.
        } else if (explicit && items.size() == 1 && !isShowing() && !more) {
            // Con il catalogo a metà l'unica proposta può non restare l'unica: non si inserisce da sé.
            insert(items.getFirst());
            return;
        } else {
            present(caret, items);
        }
        if (more) {
            startWaiting();
        } else {
            stopWaiting();
        }
    }

    /** Mostra le proposte, aprendo il popup sotto il cursore se è chiuso. */
    private void present(int caret, List<CompletionItem> items) {
        int from = Math.max(0, caret - CONTEXT);
        anchor = from + CompletionWords.identifierStart(area.getText(from, caret), caret - from);
        setItems(items);
        if (!isShowing()) {
            Optional<Bounds> caretBounds = caretBounds();
            if (caretBounds.isEmpty()) {
                return;
            }
            Bounds b = caretBounds.get();
            popup.show(area, b.getMinX(), b.getMaxY() + 2);
            reposition(b);
            installFilter();
        } else {
            caretBounds().ifPresent(this::reposition);
        }
    }

    private List<CompletionItem> ask(int caret) {
        try {
            List<CompletionItem> items = provider.apply(caret);
            return items == null ? List.of() : items;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** Vero se la voce scelta l'ha indicata l'utente con le frecce: Tab inserisce quella, non un modello. */
    private boolean chosen;

    private void setItems(List<CompletionItem> items) {
        // La scelta si tiene solo tra elenchi della stessa apertura: riaperto, si riparte dalla prima riga.
        CompletionItem previous = popup.isShowing() ? list.getSelectionModel().getSelectedItem() : null;
        list.getItems().setAll(items);
        int keep = -1;
        if (previous != null) {
            for (int i = 0; i < items.size(); i++) {
                if (same(items.get(i), previous)) {
                    keep = i;
                    break;
                }
            }
        }
        chosen &= keep >= 0;
        list.getSelectionModel().select(Math.max(0, keep));
        list.scrollTo(Math.max(0, keep - 2));
        list.setPrefHeight(Math.min(items.size(), VISIBLE_ROWS) * CELL_HEIGHT + 4);
    }

    /** Mette il popup sotto il cursore, o sopra se sotto non c'è spazio sullo schermo. */
    private void reposition(Bounds caret) {
        double height = list.getPrefHeight();
        double y = caret.getMaxY() + 2;
        List<Screen> screens = Screen.getScreensForRectangle(caret.getMinX(), caret.getMinY(), 1, 1);
        if (!screens.isEmpty()) {
            Rectangle2D vb = screens.getFirst().getVisualBounds();
            if (y + height > vb.getMaxY() && caret.getMinY() - height - 2 >= vb.getMinY()) {
                y = caret.getMinY() - height - 2;
            }
        }
        popup.setX(caret.getMinX());
        popup.setY(y);
    }

    private void queueRefresh() {
        if (!isShowing() || inserting || refreshQueued) {
            return;
        }
        refreshQueued = true;
        Platform.runLater(() -> {
            refreshQueued = false;
            refresh();
        });
    }

    /** Dopo un tasto: chiude se il cursore è uscito dalla parola, altrimenti richiede le proposte. */
    private void refresh() {
        if (!isShowing()) {
            return;
        }
        int caret = area.getCaretPosition();
        if (caret < anchor || caret - anchor > CONTEXT || anchor > area.getLength()) {
            hide();
            return;
        }
        String word = area.getText(anchor, caret);
        if (!CompletionWords.onlyIdentifier(word, 0, word.length())) {
            hide();
            return;
        }
        List<CompletionItem> items = ask(caret);
        if (items.isEmpty()) {
            hide();
            return;
        }
        setItems(items);
        caretBounds().ifPresent(this::reposition);
    }

    /**
     * Che cosa prova Tab prima di accettare la proposta, per esempio un modello
     * con quell'abbreviazione: se dice vero, il tasto è già servito.
     */
    public void setTabFirst(java.util.function.BooleanSupplier handler) {
        tabFirst = handler;
    }

    private void onKeyPressed(KeyEvent e) {
        if (!isShowing()) {
            return;
        }
        boolean plain = !e.isShortcutDown() && !e.isAltDown() && !e.isControlDown() && !e.isMetaDown();
        switch (e.getCode()) {
            case DOWN -> move(1, e);
            case UP -> move(-1, e);
            case PAGE_DOWN -> move(VISIBLE_ROWS - 1, e);
            case PAGE_UP -> move(-(VISIBLE_ROWS - 1), e);
            case ENTER, TAB -> {
                if (e.getCode() == KeyCode.TAB && plain && !e.isShiftDown() && !chosen && tabFirst.getAsBoolean()) {
                    hide();
                    e.consume();
                    return;
                }
                boolean accepts = e.getCode() == KeyCode.TAB ? acceptTab.getAsBoolean() : acceptEnter.getAsBoolean();
                if (!accepts) {
                    // Il tasto non accetta: chiude il popup e fa il suo lavoro nel testo.
                    hide();
                    return;
                }
                if (plain && !e.isShiftDown()) {
                    // La conferma può arrivare prima dell'aggiornamento accodato dalla digitazione.
                    if (refreshQueued) {
                        refresh();
                    }
                    CompletionItem item = isShowing() ? list.getSelectionModel().getSelectedItem() : null;
                    if (item != null) {
                        insert(item);
                        e.consume();
                    }
                }
            }
            case ESCAPE -> {
                hide();
                e.consume();
            }
            default -> {
                // Gli altri tasti vanno all'editor: il popup si aggiorna dopo.
            }
        }
    }

    private void move(int delta, KeyEvent e) {
        int size = list.getItems().size();
        if (size == 0) {
            return;
        }
        int index = list.getSelectionModel().getSelectedIndex();
        int target;
        if (Math.abs(delta) == 1) {
            target = Math.floorMod(index + delta, size);
        } else {
            target = Math.clamp((long) index + delta, 0, size - 1);
        }
        list.getSelectionModel().select(target);
        chosen = true;
        list.scrollTo(Math.max(0, target - VISIBLE_ROWS / 2));
        e.consume();
    }

    private void insert(CompletionItem item) {
        int length = area.getLength();
        int start = Math.clamp(item.replaceStart(), 0, length);
        int end = Math.clamp(item.replaceEnd(), start, length);
        inserting = true;
        try {
            area.replaceText(start, end, item.insertText());
            area.moveTo(start + item.insertText().length());
            area.requestFollowCaret();
        } finally {
            inserting = false;
        }
        hide();
    }

    private void onKeyTyped(KeyEvent e) {
        if (!autoActivation || isShowing() || e.isShortcutDown() || e.isAltDown() && !e.isControlDown()) {
            return;
        }
        String ch = e.getCharacter();
        if (ch == null || ch.isEmpty()) {
            return;
        }
        char c = ch.charAt(0);
        if (c == '.' || CompletionWords.isIdentifierPart(c)) {
            autoTimer.playFromStart();
        } else {
            autoTimer.stop();
        }
    }

    private void autoActivate() {
        if (!autoActivation || isShowing() || !area.isFocused() || area.getSelection().getLength() > 0) {
            return;
        }
        int caret = area.getCaretPosition();
        int from = Math.max(0, caret - CONTEXT);
        int to = Math.min(area.getLength(), caret + 1);
        String around = area.getText(from, to);
        if (CompletionWords.shouldAutoActivate(around, caret - from, autoActivationChars)
                || CompletionWords.shouldAutoActivate(around, caret - from, 1) && firstCharPosition.test(caret)) {
            open(false);
        }
    }

    private void installFilter() {
        if (!filterInstalled) {
            area.addEventFilter(KeyEvent.KEY_PRESSED, keyFilter);
            filterInstalled = true;
        }
    }

    private void removeFilter() {
        if (filterInstalled) {
            area.removeEventFilter(KeyEvent.KEY_PRESSED, keyFilter);
            filterInstalled = false;
        }
    }

    /** Classe CSS del genere: minuscola, solo lettere, cifre e trattini. */
    static String kindStyle(String kind) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "-");
        return "completion-kind-" + (k.isEmpty() ? "other" : k);
    }

    /** Il simbolo mostrato per il genere. */
    static String kindSymbol(String kind) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        return switch (k) {
            case "table" -> "T";
            case "view" -> "V";
            case "column" -> "C";
            case "keyword" -> "K";
            case "function" -> "ƒ";
            case "schema" -> "S";
            case "snippet" -> "≡";
            case "" -> "•";
            default -> k.substring(0, 1).toUpperCase(Locale.ROOT);
        };
    }

    private final class ItemCell extends ListCell<CompletionItem> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        private final Label icon = new Label();
        private final Label label = new Label();
        private final Label detail = new Label();
        private final HBox box;

        ItemCell() {
            getStyleClass().add("completion-cell");
            icon.setAlignment(Pos.CENTER);
            icon.setMinWidth(18);
            icon.setPrefWidth(18);
            label.getStyleClass().add("completion-label");
            label.setMinWidth(Region.USE_PREF_SIZE);
            detail.getStyleClass().add("completion-detail");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            box = new HBox(6, icon, label, spacer, detail);
            box.setAlignment(Pos.CENTER_LEFT);
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && getItem() != null) {
                    insert(getItem());
                    e.consume();
                }
            });
        }

        @Override
        protected void updateItem(CompletionItem item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                setTooltip(null);
                setAccessibleHelp(null);
                return;
            }
            icon.setText(kindSymbol(item.kind()));
            icon.getStyleClass().setAll("label", "completion-kind", kindStyle(item.kind()));
            label.setText(item.label());
            detail.setText(item.detail());
            setGraphic(box);
            // La nota dell'oggetto, intera: nel dettaglio c'è solo la prima riga.
            if (item.note().isBlank()) {
                setTooltip(null);
                setAccessibleHelp(null);
            } else {
                Tooltip tip = new Tooltip(item.note().strip());
                tip.setWrapText(true);
                tip.setMaxWidth(420);
                tip.getStyleClass().add("note-tooltip");
                setTooltip(tip);
                setAccessibleHelp(item.note().strip());
            }
        }
    }
}

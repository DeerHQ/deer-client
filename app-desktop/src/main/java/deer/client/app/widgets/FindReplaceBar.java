package deer.client.app.widgets;

import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.List;
import java.util.regex.PatternSyntaxException;
import javafx.animation.PauseTransition;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.fxmisc.richtext.CodeArea;

/**
 * Barra trova e sostituisci da mettere sopra una {@link CodeArea}. Nasce
 * nascosta: {@link #showFind()} e {@link #showReplace()} la aprono, Esc la
 * chiude e ridà il focus all'editor. Invio va alla corrispondenza
 * successiva, Shift+Invio alla precedente; la corrispondenza corrente si
 * evidenzia selezionandola nell'editor. La logica sta in {@link TextSearch}.
 */
public final class FindReplaceBar extends VBox {
    private static final PseudoClass ERROR = PseudoClass.getPseudoClass("error");

    private final CodeArea area;
    private final UndoCarets undo;
    private final TextField findField = new TextField();
    private final TextField replaceField = new TextField();
    private final ToggleButton matchCase = new ToggleButton("Aa");
    private final ToggleButton wholeWord = new ToggleButton("ab|");
    private final ToggleButton regex = new ToggleButton(".*");
    private final ToggleButton toggleReplace = new ToggleButton();
    private final Button previous = new Button();
    private final Button next = new Button();
    private final Button replaceOne = new Button();
    private final Button replaceAll = new Button();
    private final Button close = new Button();
    private final Label count = new Label();
    private final HBox replaceRow;
    private final PauseTransition refreshLater = new PauseTransition(Duration.millis(150));
    private List<TextSearch.Match> matches = List.of();
    private int current = -1;
    private int origin;
    private boolean stale = true;
    private boolean selfEditing;

    /** Crea la barra per l'editor {@code area}; resta nascosta finché non la si apre. */
    public FindReplaceBar(CodeArea area) {
        this.area = area;
        this.undo = new UndoCarets(area);
        getStyleClass().add("find-replace-bar");
        setSpacing(4);

        findField.setPromptText(I18n.t("widgets.find.prompt"));
        findField.getStyleClass().add("find-field");
        replaceField.setPromptText(I18n.t("widgets.find.replacePrompt"));
        replaceField.getStyleClass().add("replace-field");
        regex.getStyleClass().add("find-regex");
        HBox.setHgrow(findField, Priority.ALWAYS);
        HBox.setHgrow(replaceField, Priority.ALWAYS);
        findField.setPrefColumnCount(24);
        replaceField.setPrefColumnCount(24);

        matchCase.setTooltip(new Tooltip(I18n.t("widgets.find.matchCase")));
        wholeWord.setTooltip(new Tooltip(I18n.t("widgets.find.wholeWord")));
        regex.setTooltip(new Tooltip(I18n.t("widgets.find.regex")));
        Icons.only(toggleReplace, Icon.REPLACE, I18n.t("widgets.find.toggleReplace"));
        Icons.only(previous, Icon.CHEVRON_UP, I18n.t("widgets.find.previous"));
        Icons.only(next, Icon.CHEVRON_DOWN, I18n.t("widgets.find.next"));
        Icons.only(close, Icon.CLOSE, I18n.t("widgets.find.close"));
        getStyleClass().add("flat-buttons");
        replaceOne.setText(I18n.t("widgets.find.replace"));
        replaceAll.setText(I18n.t("widgets.find.replaceAll"));
        for (var b : List.of(matchCase, wholeWord, regex, toggleReplace)) {
            b.getStyleClass().add("find-option");
        }
        // «Aa», «W» e «.*» sono sigle: il lettore di schermo legge che cosa fanno.
        matchCase.setAccessibleText(I18n.t("widgets.find.matchCase"));
        wholeWord.setAccessibleText(I18n.t("widgets.find.wholeWord"));
        regex.setAccessibleText(I18n.t("widgets.find.regex"));
        findField.setAccessibleText(I18n.t("widgets.find.prompt"));
        replaceField.setAccessibleText(I18n.t("widgets.find.replacePrompt"));
        count.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        count.getStyleClass().add("find-count");
        count.setMinWidth(Region.USE_PREF_SIZE);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.SOMETIMES);
        HBox findRow = new HBox(4, toggleReplace, findField, matchCase, wholeWord, regex, count, previous, next,
                spacer, close);
        findRow.setAlignment(Pos.CENTER_LEFT);
        Region replaceIndent = new Region();
        replaceIndent.minWidthProperty().bind(toggleReplace.widthProperty());
        replaceRow = new HBox(4, replaceIndent, replaceField, replaceOne, replaceAll);
        replaceRow.setAlignment(Pos.CENTER_LEFT);
        getChildren().addAll(findRow, replaceRow);

        toggleReplace.selectedProperty().addListener((o, a, b) -> {
            replaceRow.setVisible(b);
            replaceRow.setManaged(b);
        });
        replaceRow.setVisible(false);
        replaceRow.setManaged(false);
        replaceOne.disableProperty().bind(area.editableProperty().not());
        replaceAll.disableProperty().bind(area.editableProperty().not());

        findField.textProperty().addListener((o, a, b) -> {
            stale = true;
            selectNearest(origin);
        });
        for (var b : List.of(matchCase, wholeWord, regex)) {
            b.selectedProperty().addListener((o, x, y) -> {
                stale = true;
                selectNearest(origin);
            });
        }
        refreshLater.setOnFinished(e -> {
            if (isOpen()) {
                stale = true;
                recompute();
                current = indexOfSelection();
                updateCount();
            }
        });
        // Non textProperty(): costruirebbe la stringa intera a ogni tasto, anche a barra chiusa.
        area.plainTextChanges().subscribe(c -> {
            if (!selfEditing && isOpen()) {
                stale = true;
                refreshLater.playFromStart();
            }
        });

        previous.setOnAction(e -> previous());
        next.setOnAction(e -> next());
        close.setOnAction(e -> hide());
        replaceOne.setOnAction(e -> replace());
        replaceAll.setOnAction(e -> replaceAll());

        findField.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                if (e.isShiftDown()) {
                    previous();
                } else {
                    next();
                }
                e.consume();
            }
        });
        replaceField.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) {
                replace();
                e.consume();
            }
        });
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                hide();
                e.consume();
            }
        });

        setVisible(false);
        setManaged(false);
    }

    /** Apre la barra in modalità trova, col testo selezionato come ricerca se è su una riga. */
    public void showFind() {
        open(false);
    }

    /** Apre la barra con anche il campo sostituisci. */
    public void showReplace() {
        open(true);
    }

    /** Chiude la barra e ridà il focus all'editor, lasciando selezionata la corrispondenza corrente. */
    public void hide() {
        refreshLater.stop();
        setVisible(false);
        setManaged(false);
        area.requestFocus();
    }

    /** Vero se la barra è aperta. */
    public boolean isOpen() {
        return isVisible();
    }

    /** Va alla corrispondenza successiva, ricominciando dall'inizio dopo l'ultima. */
    public void next() {
        if (!recompute()) {
            return;
        }
        int from = area.getSelection().getLength() > 0 ? area.getSelection().getEnd() : area.getCaretPosition();
        if (current >= 0 && current < matches.size() && isSelected(matches.get(current))) {
            from = matches.get(current).end();
        }
        select(TextSearch.indexAtOrAfter(matches, from));
    }

    /** Va alla corrispondenza precedente, ripartendo dall'ultima prima dell'inizio. */
    public void previous() {
        if (!recompute()) {
            return;
        }
        int from = area.getSelection().getLength() > 0 ? area.getSelection().getStart() : area.getCaretPosition();
        select(TextSearch.indexBefore(matches, from));
    }

    /** Sostituisce la corrispondenza corrente (se è selezionata) e passa alla successiva. */
    public void replace() {
        if (!area.isEditable() || !recompute()) {
            return;
        }
        if (current < 0 || current >= matches.size() || !isSelected(matches.get(current))) {
            next();
            return;
        }
        TextSearch.Match m = matches.get(current);
        String replacement;
        try {
            replacement = TextSearch.replacementFor(area.getText(), m, findField.getText(), replaceField.getText(),
                    options());
        } catch (IllegalArgumentException e) {
            showError(I18n.t("widgets.find.invalidReplacement"));
            return;
        }
        selfEditing = true;
        try {
            area.replaceText(m.start(), m.end(), replacement);
        } finally {
            selfEditing = false;
        }
        stale = true;
        if (recompute()) {
            select(TextSearch.indexAtOrAfter(matches, m.start() + replacement.length()));
        } else {
            area.moveTo(m.start() + replacement.length());
            current = -1;
            updateCount();
        }
    }

    /** Sostituisce tutte le corrispondenze in un'unica modifica, annullabile in un passo. */
    public void replaceAll() {
        if (!area.isEditable() || !recompute()) {
            return;
        }
        String text = area.getText();
        TextSearch.ReplaceResult result;
        try {
            result = TextSearch.replaceAll(text, findField.getText(), replaceField.getText(), options());
        } catch (IllegalArgumentException e) {
            showError(I18n.t("widgets.find.invalidReplacement"));
            return;
        }
        if (result.count() == 0) {
            return;
        }
        // Si sostituisce solo il tratto tra la prima e l'ultima corrispondenza:
        // il resto del testo, e con lui gli stili, non cambia. Il tratto lo dice la sostituzione:
        // «matches» si ferma a MAX_MATCHES e può non arrivare all'ultima.
        int first = result.start();
        int lastEnd = result.end();
        String newText = result.text();
        int newEnd = newText.length() - (text.length() - lastEnd);
        int anchor = area.getAnchor();
        int caret = area.getCaretPosition();
        selfEditing = true;
        try {
            // Ripeti rimette il cursore qui, e non in fondo all'ultima sostituzione.
            undo.edit(() -> area.replaceText(first, lastEnd, newText.substring(first, newEnd)),
                    () -> area.selectRange(anchor, caret), () -> area.moveTo(first));
        } finally {
            selfEditing = false;
        }
        area.moveTo(first);
        stale = true;
        recompute();
        current = -1;
        count.setText(I18n.t("widgets.find.replaced", result.count()));
        count.pseudoClassStateChanged(ERROR, false);
    }

    /**
     * Va alla corrispondenza successiva dell'ultima ricerca, anche a barra
     * chiusa (F3). Se non si è ancora cercato nulla apre la barra.
     */
    public void findNext() {
        if (findField.getText().isEmpty()) {
            showFind();
            return;
        }
        stale = true;
        next();
    }

    /**
     * Va alla corrispondenza precedente dell'ultima ricerca, anche a barra
     * chiusa (Shift+F3). Se non si è ancora cercato nulla apre la barra.
     */
    public void findPrevious() {
        if (findField.getText().isEmpty()) {
            showFind();
            return;
        }
        stale = true;
        previous();
    }

    /** Il campo di ricerca, per chi vuole collegarci altro. */
    public TextField findField() {
        return findField;
    }

    private void open(boolean withReplace) {
        String selected = area.getSelectedText();
        if (selected != null && !selected.isEmpty() && selected.indexOf('\n') < 0 && selected.length() <= 200) {
            findField.setText(selected);
        }
        origin = area.getSelection().getLength() > 0 ? area.getSelection().getStart() : area.getCaretPosition();
        toggleReplace.setSelected(withReplace || toggleReplace.isSelected() && isOpen());
        setVisible(true);
        setManaged(true);
        stale = true;
        recompute();
        current = indexOfSelection();
        updateCount();
        findField.requestFocus();
        findField.selectAll();
    }

    private TextSearch.Options options() {
        return new TextSearch.Options(matchCase.isSelected(), wholeWord.isSelected(), regex.isSelected());
    }

    /** Ricalcola le corrispondenze se il testo o la ricerca sono cambiati; falso se non ce ne sono. */
    private boolean recompute() {
        if (stale) {
            stale = false;
            try {
                matches = TextSearch.findAll(area.getText(), findField.getText(), options());
                findField.pseudoClassStateChanged(ERROR, false);
            } catch (PatternSyntaxException e) {
                matches = List.of();
                current = -1;
                showError(I18n.t("widgets.find.invalidRegex"));
                return false;
            }
            if (current >= matches.size()) {
                current = -1;
            }
        }
        return !matches.isEmpty();
    }

    private void selectNearest(int position) {
        if (recompute()) {
            select(TextSearch.indexAtOrAfter(matches, position));
        } else {
            current = -1;
            if (!findField.getPseudoClassStates().contains(ERROR)) {
                updateCount();
            }
        }
    }

    private void select(int index) {
        current = index;
        if (index >= 0) {
            TextSearch.Match m = matches.get(index);
            area.selectRange(m.start(), m.end());
            area.requestFollowCaret();
        }
        updateCount();
    }

    private boolean isSelected(TextSearch.Match m) {
        var sel = area.getSelection();
        return sel.getStart() == m.start() && sel.getEnd() == m.end();
    }

    private int indexOfSelection() {
        var sel = area.getSelection();
        for (int i = 0; i < matches.size(); i++) {
            TextSearch.Match m = matches.get(i);
            if (m.start() == sel.getStart() && m.end() == sel.getEnd()) {
                return i;
            }
            if (m.start() > sel.getStart()) {
                break;
            }
        }
        return -1;
    }

    private void updateCount() {
        count.pseudoClassStateChanged(ERROR, false);
        findField.pseudoClassStateChanged(ERROR, false);
        if (findField.getText().isEmpty()) {
            count.setText("");
        } else if (matches.isEmpty()) {
            count.setText(I18n.t("widgets.find.none"));
            count.pseudoClassStateChanged(ERROR, true);
        } else if (current < 0) {
            count.setText(I18n.t("widgets.find.total", matches.size()));
        } else {
            count.setText(I18n.t("widgets.find.count", current + 1, matches.size()));
        }
    }

    private void showError(String message) {
        count.setText(message);
        count.pseudoClassStateChanged(ERROR, true);
        findField.pseudoClassStateChanged(ERROR, true);
    }
}

package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.widgets.CompletionItem;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Popup;

/**
 * Il completamento e la cronologia di un campo di testo di una riga, con lo
 * stesso aspetto del completamento dell'editor SQL (classi
 * {@code completion-list}, {@code completion-cell}, {@code completion-kind}).
 * Scrivendo una parola si aprono le proposte; Ctrl+Spazio le apre sempre;
 * Giù a popup chiuso apre la cronologia del campo. Invio o Tab inserisce,
 * Esc chiude.
 */
public final class FieldCompletion {
    private static final int VISIBLE_ROWS = 10;
    private static final double CELL_HEIGHT = 24;

    private final TextField field;
    private final Popup popup = new Popup();
    private final ListView<CompletionItem> list = A11y.name(new ListView<>(), I18n.t("access.completionList"));
    private final BiFunction<String, Integer, List<CompletionItem>> provider;
    private final Supplier<List<String>> history;
    private boolean inserting;

    /**
     * @param field il campo
     * @param provider le proposte per il testo e la posizione del cursore
     * @param history le voci della cronologia, la più recente per prima
     */
    public FieldCompletion(TextField field, BiFunction<String, Integer, List<CompletionItem>> provider,
            Supplier<List<String>> history) {
        this.field = field;
        this.provider = provider;
        this.history = history;
        list.getStyleClass().add("completion-list");
        list.setFocusTraversable(false);
        list.setFixedCellSize(CELL_HEIGHT);
        list.setPrefWidth(360);
        list.setCellFactory(v -> new Cell());
        popup.getContent().add(list);
        popup.setAutoHide(true);
        popup.setHideOnEscape(false);
        field.addEventFilter(KeyEvent.KEY_PRESSED, this::onKey);
        field.addEventHandler(KeyEvent.KEY_TYPED, e -> {
            String c = e.getCharacter();
            if (!inserting && c != null && !c.isEmpty() && (Character.isLetterOrDigit(c.charAt(0))
                    || c.charAt(0) == '_')) {
                Platform.runLater(() -> showCompletion(false));
            }
        });
        field.focusedProperty().addListener((o, a, b) -> {
            if (!b) {
                hide();
            }
        });
    }

    /** Vero se il popup è aperto. */
    public boolean isShowing() {
        return popup.isShowing();
    }

    /** Le proposte mostrate. */
    public List<CompletionItem> items() {
        return List.copyOf(list.getItems());
    }

    /** Chiude il popup. */
    public void hide() {
        if (popup.isShowing()) {
            popup.hide();
        }
    }

    /** Apre le proposte per la parola sotto il cursore; con {@code always} anche senza una parola iniziata. */
    public void showCompletion(boolean always) {
        String text = field.getText() == null ? "" : field.getText();
        int caret = field.getCaretPosition();
        if (!always && (caret == 0 || !Character.isLetterOrDigit(text.charAt(caret - 1))
                && text.charAt(caret - 1) != '_')) {
            hide();
            return;
        }
        List<CompletionItem> items = provider.apply(text, caret);
        if (!always) {
            // Scrivendo, una proposta uguale alla parola già scritta non serve.
            items = items.stream().filter(i -> !text.substring(i.replaceStart(), i.replaceEnd())
                    .equalsIgnoreCase(i.insertText())).toList();
        }
        open(items);
    }

    /** Apre la cronologia del campo. */
    public void showHistory() {
        String text = field.getText() == null ? "" : field.getText();
        open(history.get().stream().map(h -> new CompletionItem(h, h, "history", "", 0, text.length())).toList());
    }

    private void open(List<CompletionItem> items) {
        if (items.isEmpty() || field.getScene() == null) {
            hide();
            return;
        }
        list.getItems().setAll(items);
        list.getSelectionModel().selectFirst();
        list.setPrefHeight(Math.min(items.size(), VISIBLE_ROWS) * CELL_HEIGHT + 4);
        if (!popup.isShowing()) {
            Bounds b = field.localToScreen(field.getBoundsInLocal());
            if (b != null) {
                popup.show(field, b.getMinX(), b.getMaxY());
            }
        }
    }

    private void onKey(KeyEvent e) {
        if (KeyCombination.keyCombination("Shortcut+Space").match(e)
                || KeyCombination.keyCombination("Ctrl+Space").match(e)) {
            showCompletion(true);
            e.consume();
            return;
        }
        if (!popup.isShowing()) {
            if (e.getCode() == KeyCode.DOWN && !e.isShortcutDown()) {
                showHistory();
                e.consume();
            }
            return;
        }
        switch (e.getCode()) {
            case DOWN -> {
                list.getSelectionModel().selectNext();
                list.scrollTo(list.getSelectionModel().getSelectedIndex());
                e.consume();
            }
            case UP -> {
                list.getSelectionModel().selectPrevious();
                list.scrollTo(list.getSelectionModel().getSelectedIndex());
                e.consume();
            }
            case ENTER, TAB -> {
                CompletionItem item = list.getSelectionModel().getSelectedItem();
                if (item != null) {
                    insert(item);
                    e.consume();
                }
            }
            case ESCAPE -> {
                hide();
                e.consume();
            }
            default -> {
                // Gli altri tasti scrivono nel campo.
            }
        }
    }

    /** Inserisce una proposta al posto del suo intervallo. */
    public void insert(CompletionItem item) {
        String text = field.getText() == null ? "" : field.getText();
        int start = Math.min(item.replaceStart(), text.length());
        int end = Math.min(Math.max(item.replaceEnd(), start), text.length());
        inserting = true;
        try {
            field.setText(text.substring(0, start) + item.insertText() + text.substring(end));
            int caret = start + item.insertText().length();
            if (item.insertText().endsWith("()")) {
                caret--;
            }
            field.positionCaret(caret);
        } finally {
            inserting = false;
        }
        hide();
    }

    private final class Cell extends ListCell<CompletionItem> {
        private final Label icon = new Label();
        private final Label label = new Label();
        private final HBox box;

        Cell() {
            getStyleClass().add("completion-cell");
            A11y.readGraphic(this);
            icon.setAlignment(Pos.CENTER);
            icon.setMinWidth(18);
            label.getStyleClass().add("completion-label");
            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);
            box = new HBox(6, icon, label, spacer);
            box.setAlignment(Pos.CENTER_LEFT);
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && getItem() != null) {
                    insert(getItem());
                }
            });
        }

        @Override
        protected void updateItem(CompletionItem item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) {
                setGraphic(null);
                return;
            }
            icon.setText(switch (item.kind()) {
                case "column" -> "C";
                case "keyword" -> "K";
                case "history" -> "⟲";
                default -> "•";
            });
            icon.getStyleClass().setAll("label", "completion-kind", "completion-kind-" + item.kind());
            label.setText(item.label());
            setGraphic(box);
        }
    }
}

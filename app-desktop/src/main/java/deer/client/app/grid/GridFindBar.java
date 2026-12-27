package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.List;
import java.util.function.IntSupplier;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * La barra «Trova e sostituisci» della griglia, sopra le righe: cerca nelle
 * righe caricate, evidenzia le celle che corrispondono e passa dall'una
 * all'altra; la sostituzione crea modifiche in sospeso, da salvare come le
 * altre. Si apre con Ctrl+F quando la griglia ha il fuoco; Esc la chiude. Se i
 * comandi non ci stanno interi, la sostituzione va su una seconda riga.
 */
public final class GridFindBar extends HBox {

    /** Chi esegue la ricerca nella griglia. */
    public interface Target {
        /** Cerca: evidenzia le corrispondenze e va alla prima; restituisce quante sono. */
        int search(GridFind query);

        /** Va alla corrispondenza successiva ({@code +1}) o precedente ({@code -1}); restituisce la posizione, da 0. */
        int step(int delta);

        /**
         * Sostituisce la corrispondenza corrente; restituisce quante celle sono cambiate.
         *
         * @throws GridFind.InvalidReplacementException se il testo nuovo non vale: non cambia niente
         */
        int replaceCurrent(GridFind query, String replacement);

        /**
         * Sostituisce tutte le corrispondenze; restituisce quante celle sono cambiate.
         *
         * @throws GridFind.InvalidReplacementException se il testo nuovo non vale: non cambia niente
         */
        int replaceAll(GridFind query, String replacement);

        /** La barra si è chiusa: le evidenziazioni si tolgono. */
        void closed();

        /**
         * Righe nuove in fondo a quelle mostrate, da {@code from} in poi: cerca
         * solo lì e lascia la corrispondenza corrente dov'è. Restituisce quante
         * sono ora le corrispondenze, o {@code -1} se le righe già cercate non
         * sono più quelle e bisogna cercare da capo con {@link #search}.
         */
        default int extend(GridFind query, int from) {
            return -1;
        }

        /**
         * Righe nuove in mezzo a quelle mostrate, nelle posizioni {@code at}:
         * cerca solo lì e lascia la corrispondenza corrente sulla sua cella.
         * Restituisce quante sono ora le corrispondenze, o {@code -1} se
         * bisogna cercare da capo con {@link #search}.
         */
        default int insert(GridFind query, int[] at) {
            return -1;
        }

        /** La posizione della corrispondenza corrente, da 0; {@code -1} se non ce ne sono. */
        default int position() {
            return 0;
        }
    }

    private static final double GAP = 6;
    /** Sotto questa larghezza in un campo non si legge più ciò che si scrive. */
    private static final double MIN_FIELD = 96;
    private static final PseudoClass ERROR = PseudoClass.getPseudoClass("error");

    private final Target target;
    private final TextField find = A11y.name(new TextField(), I18n.t("grid.find.text"));
    private final TextField replace = A11y.name(new TextField(), I18n.t("grid.find.replaceWith"));
    private final ToggleButton matchCase = new ToggleButton("Aa");
    private final ToggleButton regex = new ToggleButton(".*");
    private final ToggleButton whole = new ToggleButton("[ ]");
    private final Label status = new Label();
    private final Button replaceOne = new Button(I18n.t("grid.find.replace"));
    private final Button replaceAll = new Button(I18n.t("grid.find.replaceAll"));
    private int count;
    /** Vero se lo stato dice che il testo nuovo non vale, e non quante sono le corrispondenze. */
    private boolean badReplacement;

    public GridFindBar(Target target) {
        super(GAP);
        this.target = target;
        getStyleClass().add("grid-find-bar");
        setAlignment(Pos.TOP_LEFT);
        find.setPromptText(I18n.t("grid.find.text"));
        find.setPrefColumnCount(16);
        replace.setPromptText(I18n.t("grid.find.replaceWith"));
        replace.setPrefColumnCount(12);
        matchCase.setTooltip(new javafx.scene.control.Tooltip(I18n.t("grid.find.matchCase")));
        A11y.name(matchCase, I18n.t("grid.find.matchCase"));
        regex.setTooltip(new javafx.scene.control.Tooltip(I18n.t("grid.find.regex")));
        A11y.name(regex, I18n.t("grid.find.regex"));
        whole.setTooltip(new javafx.scene.control.Tooltip(I18n.t("grid.find.whole")));
        A11y.name(whole, I18n.t("grid.find.whole"));
        Button previous = Icons.only(new Button(), Icon.CHEVRON_UP, I18n.t("grid.find.previous"));
        Button next = Icons.only(new Button(), Icon.CHEVRON_DOWN, I18n.t("grid.find.next"));
        Button close = Icons.only(new Button(), Icon.CLOSE, I18n.t("grid.find.close"));
        status.getStyleClass().add("muted");
        find.textProperty().addListener((o, a, b) -> search());
        matchCase.setOnAction(e -> search());
        regex.setOnAction(e -> search());
        whole.setOnAction(e -> search());
        find.setOnAction(e -> step(1));
        previous.setOnAction(e -> step(-1));
        next.setOnAction(e -> step(1));
        close.setOnAction(e -> close());
        replace.textProperty().addListener((o, a, b) -> {
            if (badReplacement) {
                showPosition();
            }
        });
        replaceOne.setOnAction(e -> change(() -> target.replaceCurrent(query(), replace.getText())));
        replaceAll.setOnAction(e -> change(() -> target.replaceAll(query(), replace.getText())));
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                close();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER && e.isShiftDown() && e.getTarget() == find) {
                step(-1);
                e.consume();
            }
        });
        HBox search = new HBox(GAP, new Label(I18n.t("grid.find.label")), find, matchCase, regex, whole, previous,
                next, statusArea());
        HBox change = new HBox(GAP, replace, replaceOne, replaceAll);
        for (HBox group : List.of(search, change)) {
            group.setAlignment(Pos.CENTER_LEFT);
            for (Node n : group.getChildren()) {
                // I comandi non si accorciano mai: lo spazio che manca lo danno i due campi.
                ((Region) n).setMinWidth(n instanceof TextField ? MIN_FIELD : Region.USE_PREF_SIZE);
            }
        }
        HBox.setHgrow(find, Priority.SOMETIMES);
        HBox.setHgrow(replace, Priority.SOMETIMES);
        TwoGroups groups = new TwoGroups(search, change, GAP);
        HBox.setHgrow(groups, Priority.ALWAYS);
        getChildren().addAll(groups, close);
        setVisible(false);
        setManaged(false);
    }

    /**
     * Lo stato, con il posto del messaggio più lungo già tenuto da etichette che non si vedono: così si legge per
     * intero e la barra non cambia righe quando compare.
     */
    private StackPane statusArea() {
        StackPane area = new StackPane(status);
        area.setAlignment(Pos.CENTER_LEFT);
        for (String key : List.of("grid.find.none", "grid.find.invalid", "widgets.find.invalidReplacement")) {
            Label room = new Label(I18n.t(key));
            room.setVisible(false);
            area.getChildren().add(room);
        }
        return area;
    }

    /** Apre la barra con il fuoco sul testo da cercare, scelto per intero. */
    public void open(String initial) {
        setVisible(true);
        setManaged(true);
        if (initial != null && !initial.isEmpty()) {
            find.setText(initial);
        }
        find.requestFocus();
        find.selectAll();
        search();
    }

    /** Vero se la barra è aperta. */
    public boolean isOpen() {
        return isVisible();
    }

    /** Chiude la barra e toglie le evidenziazioni. */
    public void close() {
        setVisible(false);
        setManaged(false);
        target.closed();
    }

    /** Abilita la sostituzione solo quando la griglia si può modificare. */
    public void setReplaceEnabled(boolean enabled) {
        replace.setDisable(!enabled);
        replaceOne.setDisable(!enabled);
        replaceAll.setDisable(!enabled);
    }

    /** La ricerca scritta nella barra. */
    public GridFind query() {
        return new GridFind(find.getText(), regex.isSelected(), matchCase.isSelected(), whole.isSelected());
    }

    /** Il campo del testo da cercare, per le prove. */
    public TextField findField() {
        return find;
    }

    /** Il campo del testo nuovo, per le prove. */
    public TextField replaceField() {
        return replace;
    }

    /** Il testo dello stato: quante corrispondenze, o il problema. */
    public String status() {
        return status.getText();
    }

    /** Ripete la ricerca: dopo che le righe sono cambiate. */
    public void search() {
        GridFind q = query();
        String problem = q.regex() ? q.problem() : null;
        if (problem != null) {
            count = 0;
            target.search(new GridFind("", false, false, false));
            show(I18n.t("grid.find.invalid"), true);
            return;
        }
        count = target.search(q);
        showPosition(0);
    }

    private void showPosition() {
        showPosition(target.position());
    }

    /** Quante sono le corrispondenze, e quale è quella corrente. */
    private void showPosition(int at) {
        show(query().isEmpty() ? "" : count == 0 ? I18n.t("grid.find.none")
                : I18n.t("grid.find.count", at + 1, count), false);
    }

    private void show(String text, boolean error) {
        badReplacement = false;
        status.setText(text);
        status.pseudoClassStateChanged(ERROR, error);
    }

    /**
     * Una pagina in più in fondo alle righe mostrate, che prima erano
     * {@code from}: si cerca solo nelle righe nuove, invece di rifare la
     * ricerca su tutte a ogni pagina. La corrispondenza corrente resta
     * quella che era, e lo stato ne dice la posizione. Se le righe non sono
     * solo cresciute in fondo ({@code from} negativo), o la ricerca non è
     * quella dell'ultima volta, si cerca da capo come con {@link #search}.
     */
    public void rowsAppended(int from) {
        GridFind q = query();
        if (q.regex() && q.problem() != null) {
            // Già detto che l'espressione non è valida: le righe nuove non cambiano niente.
            return;
        }
        afterPage(from < 0 ? -1 : target.extend(q, from));
    }

    /**
     * Come {@link #rowsAppended}, per una pagina le cui righe sono finite in
     * mezzo alle altre, nelle posizioni {@code at}: c'è un ordinamento.
     */
    public void rowsInserted(int[] at) {
        GridFind q = query();
        if (q.regex() && q.problem() != null) {
            return;
        }
        afterPage(target.insert(q, at));
    }

    /** Lo stato dopo una pagina; con {@code n} negativo si cerca da capo. */
    private void afterPage(int n) {
        if (n < 0) {
            search();
            return;
        }
        count = n;
        showPosition();
    }

    private void step(int delta) {
        if (count == 0) {
            return;
        }
        showPosition(target.step(delta));
    }

    /**
     * Sostituisce e dice quante celle sono cambiate. Con un testo nuovo che non vale lo dice e basta: la cella
     * scelta, le corrispondenze e le modifiche in sospeso restano come sono.
     */
    private void change(IntSupplier replacement) {
        int changed;
        try {
            changed = replacement.getAsInt();
        } catch (GridFind.InvalidReplacementException e) {
            show(I18n.t("widgets.find.invalidReplacement"), true);
            badReplacement = true;
            return;
        }
        search();
        if (changed > 0) {
            show(I18n.t("grid.find.replaced", changed), false);
        }
    }
}

package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.lang.ref.WeakReference;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * «Cerca ovunque», come il doppio Maiusc degli IDE: una sola casella che
 * cerca tra i comandi, le tabelle e le colonne già lette, gli script, la
 * cronologia delle query, i segnalibri e le connessioni. I risultati seguono
 * la corrispondenza, con il titolo del loro gruppo; frecce e Invio li
 * scelgono, Esc chiude.
 */
public final class SearchEverywhere {
    /** Risultati al massimo per gruppo. */
    public static final int PER_GROUP = 8;
    /** La proprietà della finestra che tiene il ridisegno per le letture che arrivano dopo. */
    private static final String ARRIVED = "arrived";

    private static final String WARNING = "warning";
    /** Quante colonne col nome esatto si mostrano al massimo: «dove esiste la colonna…?». */
    private static final int EXACT_COLUMNS = 200;

    private SearchEverywhere() {}

    /** Avvisa, nella finestra aperta, che i risultati non sono tutti. */
    public static void warn(Stage stage, String text) {
        if (stage.getProperties().get(WARNING) instanceof Label label) {
            label.setText(text);
            label.setVisible(true);
            label.setManaged(true);
        }
    }

    /** Che cosa è una cosa trovata: a parità di corrispondenza i comandi vengono per ultimi. */
    public enum Kind { OBJECT, COLUMN, COMMAND }

    /**
     * Una cosa che si può trovare.
     *
     * @param group il gruppo (Comandi, Tabelle…), già nella lingua dell'interfaccia
     * @param label ciò che si cerca e si mostra
     * @param detail un dettaglio mostrato in grigio (connessione, scorciatoia, percorso)
     * @param action che cosa fare quando la si sceglie
     * @param kind che cosa è
     * @param table per una colonna la sua tabella, per cercarla come {@code tabella.colonna}
     */
    public record Item(String group, String label, String detail, Runnable action, Kind kind, String table) {
        /** Un oggetto che non è né una colonna né un comando. */
        public Item(String group, String label, String detail, Runnable action) {
            this(group, label, detail, action, Kind.OBJECT, "");
        }

        public static Item command(String group, String label, String detail, Runnable action) {
            return new Item(group, label, detail, action, Kind.COMMAND, "");
        }

        public static Item column(String group, String label, String detail, String table, Runnable action) {
            return new Item(group, label, detail, action, Kind.COLUMN, table);
        }
    }

    /** Una riga dell'elenco: un titolo di gruppo o un risultato. */
    record Row(String header, Item item) {}

    /*
     * I gradini della corrispondenza, dal peggiore al migliore. Il punteggio è
     * gradino * STEP più una finezza tra 0 e STEP - 1, che ordina solo dentro
     * lo stesso gradino e gruppo.
     */
    private static final int STEP = 1000;
    private static final int LOOSE = 1;
    private static final int CONTAINS = 2;
    private static final int WORD_START = 3;
    private static final int NAME_START = 4;
    private static final int EXACT = 5;

    /**
     * Quanto un testo corrisponde alla ricerca: più alto è meglio, 0 nessuna
     * corrispondenza. Testo uguale, poi inizio del testo, poi inizio di una
     * parola, poi un pezzo qualsiasi, poi tutte le parole cercate, poi le
     * lettere in ordine (anche non vicine). Maiuscole e accenti non contano.
     */
    public static int score(String text, String query) {
        return new Needle(query).score(text);
    }

    /** Per ogni carattere fino a U+1FFF la lettera senza accenti: fatta una volta, a ogni lettera costa poco. */
    private static final char[] BASE = baseLetters();

    private static char[] baseLetters() {
        char[] base = new char[0x2000];
        for (char c = 0; c < base.length; c++) {
            base[c] = c < 0xC0 ? c : Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD).charAt(0);
        }
        return base;
    }

    /** Il testo senza accenti, con le maiuscole di prima. */
    private static String unaccented(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < BASE.length && (BASE[c] != c || combining(c))) {
                StringBuilder out = new StringBuilder(text.length()).append(text, 0, i);
                for (int k = i; k < text.length(); k++) {
                    char d = text.charAt(k);
                    if (!combining(d)) {
                        out.append(d < BASE.length ? BASE[d] : d);
                    }
                }
                return out.toString();
            }
        }
        return text;
    }

    /** Un accento scritto da solo, dopo la sua lettera. */
    private static boolean combining(char c) {
        return c >= 0x300 && c <= 0x36F;
    }

    /** Il testo cercato, preparato una volta sola per tutte le cose tra cui si cerca. */
    private static final class Needle {
        /** Senza spazi ai bordi, accenti e maiuscole; vuoto se non si cerca nulla. */
        private final String text;
        private final String[] words;
        private final boolean spaced;
        /** Se si scrive {@code tabella.colonna}, le due parti; altrimenti {@code null}. */
        private final String table;
        private final Needle column;

        Needle(String query) {
            text = query == null || query.isBlank() ? "" : unaccented(query.strip()).toLowerCase(Locale.ROOT);
            words = text.split("\\s+");
            spaced = text.contains(" ");
            int dot = text.lastIndexOf('.');
            // Con lo schema davanti (schema.tabella.colonna) conta la tabella.
            table = dot > 0 ? text.substring(text.lastIndexOf('.', dot - 1) + 1, dot) : null;
            column = dot > 0 ? new Needle(text.substring(dot + 1)) : null;
        }

        int score(Item item) {
            if (item.kind() != Kind.COLUMN) {
                int label = score(item.label());
                if (text.isEmpty() || label >= CONTAINS * STEP) {
                    return label;
                }
                // Il dettaglio (connessione, percorso) vale meno di qualsiasi nome.
                return Math.max(label, score(item.detail()) > 0 ? LOOSE * STEP : 0);
            }
            // Una colonna compare per il suo nome, mai per la tabella o la connessione in cui sta.
            int name = name(item.label());
            if (column == null) {
                return name;
            }
            String t = unaccented(item.table()).toLowerCase(Locale.ROOT);
            if (!t.startsWith(table)) {
                return name;
            }
            int part = column.text.isEmpty() ? NAME_START * STEP : column.name(item.label());
            return Math.max(name, t.equals(table) || part == 0 ? part : LOOSE * STEP);
        }

        int score(String candidate) {
            if (text.isEmpty()) {
                return 1;
            }
            if (candidate == null) {
                return 0;
            }
            String plain = unaccented(candidate);
            String t = plain.toLowerCase(Locale.ROOT);
            int name = name(plain, t);
            if (name > 0 || spaced) {
                return name;
            }
            int i = 0;
            for (int k = 0; k < t.length() && i < text.length(); k++) {
                if (t.charAt(k) == text.charAt(i)) {
                    i++;
                }
            }
            return i == text.length() ? LOOSE * STEP + 500 - Math.min(t.length(), 499) : 0;
        }

        /** Come {@link #score(String)}, ma solo se il nome contiene il testo o tutte le sue parole. */
        private int name(String candidate) {
            if (text.isEmpty()) {
                return 1;
            }
            String plain = unaccented(candidate);
            return name(plain, plain.toLowerCase(Locale.ROOT));
        }

        /** @param plain il nome senza accenti; {@code t} lo stesso in minuscolo */
        private int name(String plain, String t) {
            if (t.equals(text)) {
                return EXACT * STEP;
            }
            if (t.startsWith(text)) {
                return NAME_START * STEP + STEP - 1 - Math.min(t.length(), 200);
            }
            int first = t.indexOf(text);
            for (int at = first; at > 0; at = t.indexOf(text, at + 1)) {
                // Dopo un segno, anche «_», o alla maiuscola di «OrdiniClienti».
                if (!Character.isLetterOrDigit(t.charAt(at - 1)) || plain.length() == t.length()
                        && Character.isUpperCase(plain.charAt(at)) && Character.isLowerCase(plain.charAt(at - 1))) {
                    return WORD_START * STEP + STEP - 1 - Math.min(at, 200);
                }
            }
            if (first > 0) {
                return CONTAINS * STEP + STEP - 1 - Math.min(first, 200);
            }
            // Tutte le parole della ricerca, in qualsiasi ordine.
            if (words.length > 1) {
                for (String w : words) {
                    if (!t.contains(w)) {
                        return 0;
                    }
                }
                return LOOSE * STEP + 900;
            }
            return 0;
        }
    }

    /**
     * Le migliori cose di un gruppo, già in ordine: punteggio più alto, poi
     * etichetta senza badare alle maiuscole, poi l'ordine di arrivo. Ne tiene
     * al massimo {@code limit}, così un gruppo di ventimila colonne non si
     * ordina per intero a ogni lettera.
     */
    private static final class Best {
        private final int limit;
        private final List<Item> items = new ArrayList<>();
        private final List<Integer> scores = new ArrayList<>();
        /** I comandi, a parità di corrispondenza, vengono dopo gli oggetti. */
        private boolean commands;

        Best(int limit) {
            this.limit = limit;
        }

        void add(Item item, int score) {
            int at = items.size();
            // A parità resta davanti chi è arrivato prima, come in un ordinamento stabile.
            while (at > 0 && before(item, score, at - 1)) {
                at--;
            }
            // Le colonne col nome esatto stanno tutte, fino a un tetto: sono la risposta cercata.
            int cap = item.kind() == Kind.COLUMN && score >= EXACT * STEP ? EXACT_COLUMNS
                    : Math.max(limit, exact());
            if (at >= cap) {
                return;
            }
            if (items.size() >= cap) {
                items.removeLast();
                scores.removeLast();
            }
            items.add(at, item);
            scores.add(at, score);
        }

        private int exact() {
            int n = 0;
            while (n < items.size() && items.get(n).kind() == Kind.COLUMN && scores.get(n) >= EXACT * STEP) {
                n++;
            }
            return n;
        }

        private boolean before(Item item, int score, int other) {
            int s = scores.get(other);
            return score != s ? score > s
                    : String.CASE_INSENSITIVE_ORDER.compare(item.label(), items.get(other).label()) < 0;
        }
    }

    /**
     * I risultati nell'ordine in cui si mostrano: prima per corrispondenza,
     * qualunque sia il gruppo; a parità gli oggetti prima dei comandi, poi i
     * gruppi nell'ordine dato dalle cose. Al massimo {@code perGroup} per
     * gruppo.
     */
    public static List<Item> rank(List<Item> items, String query, int perGroup) {
        Needle needle = new Needle(query);
        Map<String, Best> groups = new LinkedHashMap<>();
        for (Item it : items) {
            Best best = groups.get(it.group());
            if (best == null) {
                best = new Best(perGroup);
                best.commands = it.kind() == Kind.COMMAND;
                groups.put(it.group(), best);
            }
            int s = needle.score(it);
            if (s > 0) {
                best.add(it, s);
            }
        }
        List<Best> ordered = new ArrayList<>(groups.values());
        // Senza testo non c'è corrispondenza da pesare: i gruppi restano come sono stati dati.
        if (!needle.text.isEmpty()) {
            ordered.sort(Comparator.comparing(b -> b.commands));
        }
        List<Item> out = new ArrayList<>();
        for (int step = EXACT; step >= 0; step--) {
            for (Best best : ordered) {
                for (int i = 0; i < best.items.size(); i++) {
                    if (best.scores.get(i) / STEP == step) {
                        out.add(best.items.get(i));
                    }
                }
            }
        }
        return out;
    }

    /** Le righe dell'elenco: i risultati, con un titolo dove cambia il gruppo. */
    static List<Row> rows(List<Item> ranked) {
        List<Row> out = new ArrayList<>();
        String group = null;
        for (Item item : ranked) {
            if (!item.group().equals(group)) {
                group = item.group();
                out.add(new Row(group, null));
            }
            out.add(new Row(null, item));
        }
        return out;
    }

    /**
     * Apre la finestra di ricerca, con cose che arrivano dopo l'apertura.
     *
     * @param items chi dà le cose da cercare: si chiama a ogni lettera, per avere anche ciò che arriva intanto
     * @param arriving le letture in corso: a ogni arrivo si aggiorna la ricerca corrente
     * @return la finestra, per le prove
     */
    public static Stage show(Supplier<List<Item>> items, java.util.concurrent.CompletableFuture<?>... arriving) {
        Stage stage = new Stage(StageStyle.UNDECORATED);
        stage.initOwner(Fx.owner());
        stage.setTitle(I18n.t("everywhere.title"));
        TextField query = new TextField();
        query.setPromptText(I18n.t("everywhere.hint"));
        A11y.name(query, I18n.t("everywhere.title"));
        ObservableList<Row> rows = FXCollections.observableArrayList();
        ListView<Row> list = A11y.name(new ListView<>(rows), I18n.t("everywhere.results"));
        list.setCellFactory(v -> new ListCell<>() {
            private final Label label = new Label();
            private final Label detail = new Label();
            private final HBox box;

            {
                Region spacer = new Region();
                HBox.setHgrow(spacer, Priority.ALWAYS);
                detail.getStyleClass().add("search-detail");
                box = new HBox(8, label, spacer, detail);
            }

            @Override
            protected void updateItem(Row r, boolean empty) {
                super.updateItem(r, empty);
                getStyleClass().remove("search-group-row");
                if (empty || r == null) {
                    setGraphic(null);
                    setText(null);
                    setDisable(false);
                    return;
                }
                if (r.header() != null) {
                    Label h = new Label(r.header().toUpperCase(I18n.locale()));
                    h.getStyleClass().add("search-group");
                    setGraphic(h);
                    setDisable(true);
                    getStyleClass().add("search-group-row");
                    return;
                }
                setDisable(false);
                label.setText(r.item().label());
                detail.setText(r.item().detail() == null ? "" : r.item().detail());
                setGraphic(box);
            }
        });
        Label empty = new Label(I18n.t("everywhere.none"));
        list.setPlaceholder(empty);
        Runnable update = () -> {
            rows.setAll(rows(rank(items.get(), query.getText(), PER_GROUP)));
            selectNext(list, -1, 1);
        };
        // Arrivano altre cose a testo invariato: la scelta resta sulla stessa voce, o Invio ne aprirebbe un'altra.
        Runnable arrived = () -> {
            List<Row> before = List.copyOf(rows);
            int chosen = list.getSelectionModel().getSelectedIndex();
            rows.setAll(rows(rank(items.get(), query.getText(), PER_GROUP)));
            int now = indexOfChosen(before, chosen, rows);
            selectNext(list, now < 0 ? -1 : now - 1, 1);
        };
        query.textProperty().addListener((o, a, b) -> update.run());
        Runnable run = () -> {
            Row r = list.getSelectionModel().getSelectedItem();
            if (r != null && r.item() != null) {
                stage.close();
                r.item().action().run();
            }
        };
        query.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            switch (e.getCode()) {
                case DOWN -> {
                    selectNext(list, list.getSelectionModel().getSelectedIndex(), 1);
                    e.consume();
                }
                case UP -> {
                    selectNext(list, list.getSelectionModel().getSelectedIndex(), -1);
                    e.consume();
                }
                case ENTER -> {
                    run.run();
                    e.consume();
                }
                case ESCAPE -> {
                    stage.close();
                    e.consume();
                }
                default -> { }
            }
        });
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() >= 1) {
                run.run();
            }
        });
        Label historyPreview = new Label(I18n.t("everywhere.historyPreview", I18n.t("history.title")));
        historyPreview.getStyleClass().add("muted");
        historyPreview.setWrapText(true);
        historyPreview.setMinHeight(Region.USE_PREF_SIZE);
        query.setAccessibleHelp(historyPreview.getText());
        Label warning = new Label();
        warning.getStyleClass().add("muted");
        warning.setWrapText(true);
        warning.setMinHeight(Region.USE_PREF_SIZE);
        warning.setVisible(false);
        warning.setManaged(false);
        stage.getProperties().put(WARNING, warning);
        VBox root = new VBox(8, query, list, warning, historyPreview);
        root.getStyleClass().add("search-everywhere");
        VBox.setVgrow(list, Priority.ALWAYS);
        Scene scene = new Scene(root, 640, 440);
        stage.setScene(scene);
        stage.focusedProperty().addListener((o, a, focused) -> {
            if (!focused) {
                stage.close();
            }
        });
        update.run();
        stage.show();
        stage.getProperties().put(ARRIVED, arrived);
        for (var source : arriving) {
            redrawOnArrival(source, stage);
        }
        if (Fx.owner() != null) {
            stage.setX(Fx.owner().getX() + (Fx.owner().getWidth() - stage.getWidth()) / 2);
            stage.setY(Fx.owner().getY() + 90);
        }
        query.requestFocus();
        return stage;
    }

    /**
     * Ridisegna quando la lettura arriva, se la finestra è ancora aperta. Statico, con un riferimento
     * debole: cronologia e preferite si leggono una alla volta, e la finestra chiusa non deve
     * restare in memoria ad aspettare il turno. Il ridisegno lo tiene la finestra stessa.
     */
    private static void redrawOnArrival(java.util.concurrent.CompletableFuture<?> source, Stage stage) {
        WeakReference<Stage> window = new WeakReference<>(stage);
        source.whenComplete((done, failure) -> javafx.application.Platform.runLater(() -> {
            Stage open = window.get();
            if (open != null && open.isShowing() && open.getProperties().get(ARRIVED) instanceof Runnable redraw) {
                redraw.run();
            }
        }));
    }

    /**
     * Dove si trova, nelle righe nuove, la voce scelta tra quelle di prima.
     * Le cose si rifanno a ogni ricerca, quindi si riconosce da gruppo,
     * etichetta e dettaglio; tra più voci uguali conta quale era.
     *
     * @return l'indice nelle righe nuove, -1 se non c'era una scelta o la voce non c'è più
     */
    static int indexOfChosen(List<Row> before, int chosen, List<Row> after) {
        Item item = chosen < 0 || chosen >= before.size() ? null : before.get(chosen).item();
        if (item == null) {
            return -1;
        }
        int same = 0;
        for (int i = 0; i < chosen; i++) {
            if (sameEntry(before.get(i).item(), item)) {
                same++;
            }
        }
        int last = -1;
        for (int i = 0; i < after.size(); i++) {
            if (sameEntry(after.get(i).item(), item)) {
                last = i;
                if (same-- == 0) {
                    break;
                }
            }
        }
        return last;
    }

    private static boolean sameEntry(Item a, Item b) {
        return a != null && a.group().equals(b.group()) && a.label().equals(b.label())
                && Objects.equals(a.detail(), b.detail());
    }

    /** Seleziona la prossima riga che è un risultato, saltando i titoli. */
    private static void selectNext(ListView<Row> list, int from, int step) {
        int n = list.getItems().size();
        for (int i = from + step; i >= 0 && i < n; i += step) {
            if (list.getItems().get(i).item() != null) {
                list.getSelectionModel().select(i);
                list.scrollTo(Math.max(0, i - 1));
                return;
            }
        }
    }

    /**
     * Riconosce il doppio Maiusc: due pressioni di Maiusc da solo entro
     * {@code windowMillis}, senza altri tasti in mezzo.
     */
    public static final class DoubleShift {
        private final long windowMillis;
        private long last = -1;
        private boolean other;

        public DoubleShift(long windowMillis) {
            this.windowMillis = windowMillis;
        }

        /**
         * Un tasto lasciato.
         *
         * @return vero se completa il doppio Maiusc
         */
        public boolean released(KeyCode code, long nowMillis) {
            if (code != KeyCode.SHIFT) {
                last = -1;
                return false;
            }
            if (last >= 0 && !other && nowMillis - last <= windowMillis) {
                last = -1;
                return true;
            }
            last = nowMillis;
            other = false;
            return false;
        }

        /** Un tasto premuto: se non è Maiusc, interrompe la sequenza. */
        public void pressed(KeyCode code) {
            if (code != KeyCode.SHIFT) {
                other = true;
                last = -1;
            }
        }
    }
}

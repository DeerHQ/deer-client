package deer.client.app.nosql;

import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.nosql.CommandRisk;
import deer.client.db.nosql.ConsoleReply;
import deer.client.db.nosql.KeyEdit;
import deer.client.db.nosql.KeyInfo;
import deer.client.db.nosql.KeyType;
import deer.client.db.nosql.KeyValue;
import deer.client.db.nosql.KeyValueDialect;
import deer.client.db.nosql.KeyValueStore;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.ScanPage;
import deer.client.db.nosql.WriteGate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Lo spazio di lavoro di un archivio chiave-valore: le chiavi per modello,
 * lette a pagine con la scansione incrementale (mai l'elenco intero in un
 * colpo), con quante ne sono state trovate; l'editor del valore per ogni
 * tipo (stringa, hash, lista, insieme, insieme ordinato, flusso) con la
 * scadenza; la console dei comandi. Ogni scrittura si mostra e si conferma;
 * i comandi pericolosi chiedono due conferme; in sola lettura si rifiuta.
 */
public final class KeyValueWorkspace extends NoSqlTab {
    /** Chiavi chieste al server per pagina della scansione. */
    static final int SCAN_BATCH = 500;
    /** Elementi letti al massimo da un valore. */
    static final int VALUE_LIMIT = 1_000;

    private final KeyValueStore store;
    private final KeyValueDialect dialect;
    private final TextField pattern = A11y.name(new TextField("*"), I18n.t("nosql.kv.pattern"));
    private final ListView<ScannedKey> keys = A11y.name(new ListView<>(), I18n.t("nosql.kv.keys"));
    private final Label found = new Label();
    private final Button more = new Button(I18n.t("nosql.kv.more"));
    private final Set<ScannedKey> scanned = new LinkedHashSet<>();
    private String cursor = "";
    private boolean scanDone = true;
    private String scanPattern = "*";
    private boolean needsScan;

    private final Label keyTitle = new Label();
    private final Label keyMeta = new Label();
    private final TextField ttl = A11y.name(new TextField(), I18n.t("nosql.kv.ttlSeconds"));
    private final BorderPane valuePane = new BorderPane();
    private final TextArea text = A11y.name(new TextArea(), I18n.t("nosql.kv.text"));
    private final TableView<Row> rows = A11y.name(new TableView<>(), I18n.t("nosql.kv.elements"));
    private final TextField first = new TextField();
    /** Il valore da scrivere, su più righe: un campo di una riga sola toglierebbe gli a capo. */
    private final TextArea input = new TextArea();
    /** Vero se il testo della riga scelta non sta nell'area com'è, e quindi non vi è stato copiato. */
    private boolean inexact;
    private final HBox rowEditor = new HBox(6);
    private final TextArea console = Fx.noIdleCaret(A11y.name(new TextArea(), I18n.t("nosql.kv.consoleOutput")));
    private final TextField command = A11y.name(new TextField(), I18n.t("nosql.kv.command"));
    private final TabPane pages = new TabPane();
    private KeyInfo current;
    private KeyValue value;
    private long keyRequest;

    /** Il nome testuale della chiave, oppure i suoi byte in esadecimale. */
    private record ScannedKey(String name, boolean binary) {
        @Override
        public String toString() {
            return binary ? I18n.t("nosql.kv.binary") + " · 0x" + name : name;
        }
    }

    /** Una riga di un valore a più elementi: campo o posizione, valore, terza colonna (punteggio). */
    public record Row(String key, String value, String extra, boolean binaryName) {
        public Row(String key, String value, String extra) {
            this(key, value, extra, false);
        }
    }

    KeyValueWorkspace(ConnectionProfile profile, NoSqlPlugin plugin, KeyValueStore store, NoSqlConfirm confirm) {
        super(profile, plugin, store, confirm);
        this.store = store;
        this.dialect = store.dialect();
        setGraphic(Icons.get(Icon.DATABASE));
        setContent(build());
        work(store::serverVersion, v -> keyMeta.setText(v));
        scan(true);
    }

    private Node build() {
        Label header = new Label();
        bindHeader(header, "");
        header.getStyleClass().add("muted");
        pattern.setOnAction(e -> scan(true));
        Button scan = Icons.only(new Button(), Icon.SEARCH, I18n.t("nosql.kv.scan"));
        scan.setOnAction(e -> scan(true));
        more.setOnAction(e -> scan(false));
        more.setDisable(true);
        HBox patternRow = new HBox(6, pattern, scan);
        HBox.setHgrow(pattern, Priority.ALWAYS);
        found.getStyleClass().add("muted");
        found.setWrapText(true);
        keys.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null) {
                if (b.binary()) {
                    showBinaryKey(b);
                } else {
                    openKey(b.name());
                }
            }
        });
        keys.setCellFactory(view -> new ListCell<>() {
            @Override
            protected void updateItem(ScannedKey item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.toString());
                setGraphic(!empty && item != null && item.binary() ? Icons.get(Icon.LOCK) : null);
            }
        });
        keys.setPlaceholder(new Label(I18n.t("nosql.kv.noKeys")));
        Button add = writer(I18n.t("nosql.kv.newKey"), Icon.ADD, this::newKeyDialog);
        HBox moreRow = new HBox(6, more, add);
        VBox left = new VBox(6, header, new Label(I18n.t("nosql.kv.pattern")), patternRow, found, keys, moreRow);
        VBox.setVgrow(keys, Priority.ALWAYS);
        left.setPadding(new Insets(6));

        keyTitle.getStyleClass().add("section-title");
        keyMeta.getStyleClass().add("muted");
        ttl.setPromptText(I18n.t("nosql.kv.ttlHint"));
        ttl.setPrefColumnCount(8);
        FlowPane keyBar = new FlowPane(6, 6, new Label(I18n.t("nosql.kv.ttl")), ttl,
                writer(I18n.t("nosql.kv.setTtl"), Icon.HISTORY, this::applyTtl),
                writer(I18n.t("nosql.kv.persist"), Icon.CLOSE, () -> edit(new KeyEdit.Expire(key(), -1))),
                writer(I18n.t("nosql.kv.rename"), Icon.EDIT, this::renameDialog),
                writer(I18n.t("nosql.kv.delete"), Icon.TRASH, () -> edit(new KeyEdit.Delete(key()))));
        keyBar.disableProperty().bind(keys.getSelectionModel().selectedItemProperty()
                .map(ScannedKey::binary).orElse(false));
        keyBar.setAlignment(Pos.CENTER_LEFT);
        keyBar.getChildren().forEach(n -> ((javafx.scene.layout.Region) n).setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE));
        text.getStyleClass().add("feature-code");
        text.setWrapText(true);
        rows.setPlaceholder(new Label(I18n.t("nosql.kv.empty")));
        rows.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        rowEditor.setAlignment(Pos.CENTER_LEFT);
        input.setPrefRowCount(2);
        input.setPrefColumnCount(12);
        input.setWrapText(true);
        HBox.setHgrow(input, Priority.ALWAYS);
        first.textProperty().addListener((o, a, name) -> {
            if (!input.isEditable()) {
                // Iniziando un campo nuovo non portare con sé il testo che ha perso caratteri.
                input.clear();
                input.setEditable(true);
                status.setText("");
            }
        });
        rows.getSelectionModel().selectedItemProperty().addListener((o, a, r) -> {
            if (r != null) {
                if (value instanceof KeyValue.Hash) {
                    showHashField(r);
                } else if (value instanceof KeyValue.Scored) {
                    first.setText(r.extra());
                    showElement(r);
                } else if (!(value instanceof KeyValue.Stream)) {
                    showElement(r);
                }
            }
        });
        VBox valueTop = new VBox(4, keyTitle, keyMeta, keyBar);
        valueTop.setPadding(new Insets(6));
        valueTop.getStyleClass().add("feature-toolbar");
        valuePane.setTop(valueTop);
        valuePane.setCenter(new Label(I18n.t("nosql.kv.chooseKey")));
        BorderPane.setMargin(rowEditor, new Insets(6));

        console.setEditable(false);
        console.getStyleClass().add("feature-code");
        command.setPromptText(I18n.t("nosql.kv.commandHint"));
        command.setOnAction(e -> runConsole(command.getText()));
        Button run = Icons.with(new Button(I18n.t("nosql.kv.run")), Icon.RUN);
        run.setOnAction(e -> runConsole(command.getText()));
        HBox commandRow = new HBox(6, command, run);
        HBox.setHgrow(command, Priority.ALWAYS);
        Label consoleHelp = new Label(I18n.t("nosql.kv.consoleHelp"));
        consoleHelp.getStyleClass().add("muted");
        consoleHelp.setWrapText(true);
        VBox consolePage = new VBox(6, consoleHelp, console, commandRow);
        VBox.setVgrow(console, Priority.ALWAYS);
        consolePage.setPadding(new Insets(6));

        pages.getTabs().setAll(List.of(new javafx.scene.control.Tab(I18n.t("nosql.kv.value"), valuePane),
                new javafx.scene.control.Tab(I18n.t("nosql.kv.console"), consolePage)));
        pages.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        A11y.name(pages, I18n.t("nosql.kv.pages"));
        BorderPane right = new BorderPane(pages, null, null, status, null);
        BorderPane.setMargin(status, new Insets(4, 6, 4, 6));
        SplitPane split = new SplitPane(left, right);
        split.setDividerPositions(0.28);
        return split;
    }

    private Button writer(String label, Icon icon, Runnable action) {
        Button b = Icons.with(new Button(label), icon);
        b.setOnAction(e -> action.run());
        b.disableProperty().bind(locked);
        return b;
    }

    // ------------------------------------------------------------ chiavi

    /** Cerca le chiavi del modello: da capo, o la pagina dopo. */
    public void scan(boolean restart) {
        if (restart) {
            scanned.clear();
            keys.getItems().clear();
            cursor = "";
            scanPattern = pattern.getLength() == 0 ? "*" : pattern.getText();
            needsScan = false;
        }
        String open = restart && value != null ? key() : "";
        String p = scanPattern;
        String from = cursor;
        work(() -> {
            // Una pagina «utile»: si continua finché non arrivano abbastanza chiavi o la scansione finisce.
            List<ScannedKey> got = new ArrayList<>();
            String c = from;
            ScanPage page;
            int rounds = 0;
            do {
                page = store.scan(p, c, SCAN_BATCH);
                page.keys().forEach(k -> got.add(new ScannedKey(k, false)));
                page.binaryKeys().forEach(k -> got.add(new ScannedKey(k, true)));
                c = page.cursor();
                rounds++;
            } while (!page.done() && got.size() < SCAN_BATCH && rounds < 20);
            long size = store.size();
            KeyInfo opened = open.isEmpty() ? null : store.describe(open);
            return new Object[] {got, page, size, opened};
        }, r -> {
            @SuppressWarnings("unchecked")
            List<ScannedKey> got = (List<ScannedKey>) r[0];
            ScanPage page = (ScanPage) r[1];
            cursor = page.cursor();
            scanDone = page.done();
            for (ScannedKey k : got) {
                addKey(k);
            }
            more.setDisable(scanDone);
            showCount((Long) r[2], false);
            if (r[3] instanceof KeyInfo info && info.type() == KeyType.NONE && info.key().equals(key())) {
                showGone(info);
            }
        });
    }

    /** La chiave aperta è scaduta o cancellata: il valore vecchio non resta lì come se si potesse aggiornare. */
    private void showGone(KeyInfo info) {
        boolean unsaved = value instanceof KeyValue.Text t && text.isEditable() && !t.value().equals(text.getText());
        current = info;
        if (unsaved) {
            // Il testo scritto e non salvato resta, da copiare: salvarlo si rifiuta.
            keyMeta.setText(I18n.t("nosql.kv.missing"));
            ttl.clear();
        } else {
            value = null;
            showValue();
        }
    }

    /** Vero se la modifica, su una chiave che non c'è più, la rifarebbe da capo e senza scadenza. */
    private static boolean creates(KeyEdit e) {
        return switch (e) {
            case KeyEdit.SetText x -> true;
            case KeyEdit.HashPut x -> true;
            case KeyEdit.ListPush x -> true;
            case KeyEdit.SetAdd x -> true;
            case KeyEdit.ZAdd x -> true;
            case KeyEdit.StreamAdd x -> true;
            default -> false;
        };
    }

    private void addKey(ScannedKey key) {
        if (scanned.add(key)) {
            keys.getItems().add(key);
        }
    }

    private void removeKey(String key) {
        ScannedKey entry = new ScannedKey(key, false);
        keys.getItems().remove(entry);
        scanned.remove(entry);
    }

    /**
     * Subito dopo una ricerca i due numeri possono differire, perché altri client scrivono intanto: si mostrano.
     * Dopo una modifica una differenza vuol dire invece che l'elenco non è più quello del database.
     */
    private void showCount(long dbSize, boolean edited) {
        boolean differs = dbSize < scanned.size()
                || scanDone && scanPattern.equals("*") && dbSize != scanned.size();
        if (needsScan || edited && differs) {
            found.setText(I18n.t("nosql.kv.rescan"));
        } else {
            found.setText(I18n.t(scanDone ? "nosql.kv.foundAll" : "nosql.kv.foundSome", scanned.size(), dbSize));
        }
    }

    /** Le chiavi trovate finora. */
    public List<String> keyList() {
        return keys.getItems().stream().map(ScannedKey::toString).toList();
    }

    /** Vero se la scansione è finita. */
    public boolean scanDone() {
        return scanDone;
    }

    /** Il testo del conteggio delle chiavi. */
    public String foundText() {
        return found.getText();
    }

    public void setPattern(String p) {
        pattern.setText(p);
    }

    /** Sceglie una chiave e la apre. */
    public void selectKey(String key) {
        ScannedKey entry = new ScannedKey(key, false);
        addKey(entry);
        keys.getSelectionModel().select(entry);
    }

    private String key() {
        return current == null ? "" : current.key();
    }

    /** Apre una chiave: tipo, scadenza, valore. */
    public void openKey(String key) {
        long request = ++keyRequest;
        work(() -> {
            KeyInfo info = store.describe(key);
            KeyValue v = info.type() == KeyType.NONE ? null : store.read(key, VALUE_LIMIT);
            return new Object[] {info, v};
        }, r -> {
            if (request != keyRequest) {
                return;
            }
            current = (KeyInfo) r[0];
            value = (KeyValue) r[1];
            showValue();
        });
    }

    private void showBinaryKey(ScannedKey key) {
        keyRequest++;
        current = null;
        value = null;
        rows.getItems().clear();
        keyTitle.setText(key.toString());
        keyMeta.setText("");
        ttl.clear();
        Label warning = new Label(I18n.t("nosql.kv.binaryReadOnly"));
        warning.setWrapText(true);
        valuePane.setCenter(warning);
        valuePane.setBottom(null);
    }

    /** La chiave aperta. */
    public Optional<KeyInfo> currentKey() {
        return Optional.ofNullable(current);
    }

    /** Il valore aperto. */
    public Optional<KeyValue> currentValue() {
        return Optional.ofNullable(value);
    }

    /** Le righe mostrate per un valore a più elementi. */
    public List<Row> rowList() {
        return List.copyOf(rows.getItems());
    }

    /** Sceglie la pagina: 0 valore, 1 console. */
    public void showPage(int index) {
        pages.getSelectionModel().select(index);
    }

    private void showValue() {
        keyTitle.setText(current.key());
        String ttlText = current.ttlMillis() == -2 ? I18n.t("nosql.kv.missing")
                : current.expires() ? I18n.t("nosql.kv.expiresIn", (current.ttlMillis() + 999) / 1000)
                : I18n.t("nosql.kv.noExpiry");
        keyMeta.setText(current.typeName() + " · " + (current.length() >= 0
                ? I18n.t("nosql.kv.length", current.length()) + " · " : "") + ttlText);
        ttl.setText(current.expires() ? Long.toString((current.ttlMillis() + 999) / 1000) : "");
        rowEditor.getChildren().clear();
        first.clear();
        inexact = false;
        input.clear();
        input.setEditable(true);
        if (value == null) {
            valuePane.setCenter(new Label(I18n.t("nosql.kv.missing")));
            valuePane.setBottom(null);
            return;
        }
        switch (value) {
            case KeyValue.Text t -> {
                text.setText(t.value());
                boolean exact = t.lossless() && t.value().equals(text.getText());
                text.setEditable(exact);
                if (exact) {
                    rowEditor.getChildren().setAll(action(I18n.t("nosql.kv.save"), () -> {
                        if (t.value().equals(text.getText())) {
                            status.setText(I18n.t("nosql.kv.unchanged"));
                        } else {
                            edit(new KeyEdit.SetText(key(), text.getText()));
                        }
                    }));
                } else {
                    Label warning = new Label(I18n.t("nosql.kv.lossy"));
                    warning.setWrapText(true);
                    rowEditor.getChildren().setAll(warning);
                }
                valuePane.setCenter(text);
            }
            case KeyValue.Hash h -> {
                table(I18n.t("nosql.kv.field"), I18n.t("nosql.kv.fieldValue"),
                        h.binaryFields().isEmpty() ? null : I18n.t("nosql.kv.type"));
                h.fields().forEach((f, v) -> rows.getItems().add(new Row(f, v, "")));
                h.binaryFields().forEach((f, v) -> rows.getItems().add(new Row("0x" + f, v,
                        I18n.t("nosql.kv.binary"), true)));
                editors(I18n.t("nosql.kv.field"), I18n.t("nosql.kv.fieldValue"),
                        action(I18n.t("nosql.kv.put"), this::putHashField),
                        action(I18n.t("nosql.kv.remove"), () -> selectedRow().ifPresent(this::removeHashField)));
            }
            case KeyValue.Items l -> {
                table(I18n.t("nosql.kv.index"), I18n.t("nosql.kv.element"), null);
                for (int i = 0; i < l.items().size(); i++) {
                    rows.getItems().add(new Row(Integer.toString(i), l.items().get(i), ""));
                }
                editors(null, I18n.t("nosql.kv.element"),
                        action(I18n.t("nosql.kv.pushHead"), () -> element().ifPresent(v -> edit(
                                new KeyEdit.ListPush(key(), v, true)))),
                        action(I18n.t("nosql.kv.pushTail"), () -> element().ifPresent(v -> edit(
                                new KeyEdit.ListPush(key(), v, false)))),
                        action(I18n.t("nosql.kv.replace"), () -> selectedRow().ifPresent(r ->
                                element().ifPresent(v -> edit(
                                        new KeyEdit.ListSet(key(), Long.parseLong(r.key()), v))))),
                        action(I18n.t("nosql.kv.remove"), () -> selectedRow().ifPresent(r -> edit(
                                new KeyEdit.ListRemove(key(), Long.parseLong(r.key()), r.value())))));
            }
            case KeyValue.Members s -> {
                table(null, I18n.t("nosql.kv.member"), null);
                s.members().forEach(m -> rows.getItems().add(new Row("", m, "")));
                editors(null, I18n.t("nosql.kv.member"),
                        action(I18n.t("nosql.kv.add"), () -> element().ifPresent(v -> edit(
                                new KeyEdit.SetAdd(key(), v)))),
                        action(I18n.t("nosql.kv.remove"), () -> selectedRow().ifPresent(r -> edit(
                                new KeyEdit.SetRemove(key(), r.value())))));
            }
            case KeyValue.Scored z -> {
                table(null, I18n.t("nosql.kv.member"), I18n.t("nosql.kv.score"));
                z.members().forEach(m -> rows.getItems().add(new Row("", m.member(), score(m.score()))));
                editors(I18n.t("nosql.kv.score"), I18n.t("nosql.kv.member"),
                        action(I18n.t("nosql.kv.add"), () -> parseScore(first.getText()).ifPresent(sc ->
                                element().ifPresent(v -> edit(new KeyEdit.ZAdd(key(), v, sc))))),
                        action(I18n.t("nosql.kv.remove"), () -> selectedRow().ifPresent(r -> edit(
                                new KeyEdit.ZRemove(key(), r.value())))));
            }
            case KeyValue.Stream st -> {
                table(I18n.t("nosql.kv.entryId"), I18n.t("nosql.kv.entryFields"), null);
                st.entries().forEach(e -> rows.getItems().add(new Row(e.id(), fields(e.fields()), "")));
                input.setPromptText(I18n.t("nosql.kv.entryHint"));
                editors(null, I18n.t("nosql.kv.entryFields"),
                        action(I18n.t("nosql.kv.add"), () -> parseFields(input.getText()).ifPresent(f -> edit(
                                new KeyEdit.StreamAdd(key(), f)))),
                        action(I18n.t("nosql.kv.remove"), () -> selectedRow().ifPresent(r -> edit(
                                new KeyEdit.StreamRemove(key(), r.key())))));
            }
            case KeyValue.Unsupported u -> {
                valuePane.setCenter(new Label(I18n.t("nosql.kv.unsupported", u.typeName())));
                valuePane.setBottom(null);
                return;
            }
        }
        if (value.total() > VALUE_LIMIT) {
            status.setText(I18n.t("nosql.kv.partial", VALUE_LIMIT, value.total()));
        }
        valuePane.setBottom(rowEditor);
    }

    private static String score(double s) {
        return s == Math.rint(s) && !Double.isInfinite(s) && Math.abs(s) < 1e15 ? Long.toString((long) s)
                : Double.toString(s);
    }

    private Optional<Double> parseScore(String s) {
        try {
            return Optional.of(Double.parseDouble(s.strip().replace(',', '.')));
        } catch (NumberFormatException e) {
            status.setText(I18n.t("nosql.kv.badScore", s));
            return Optional.empty();
        }
    }

    /** I campi di una voce del flusso scritti come {@code campo=valore, campo=valore}. */
    static Optional<Map<String, String>> fieldsOf(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : text.split(",")) {
            if (part.isBlank()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (eq <= 0) {
                return Optional.empty();
            }
            out.put(part.substring(0, eq).strip(), part.substring(eq + 1).strip());
        }
        return out.isEmpty() ? Optional.empty() : Optional.of(out);
    }

    private Optional<Map<String, String>> parseFields(String text) {
        Optional<Map<String, String>> f = fieldsOf(text);
        if (f.isEmpty()) {
            status.setText(I18n.t("nosql.kv.badFields"));
        }
        return f;
    }

    private static String fields(Map<String, String> f) {
        StringBuilder b = new StringBuilder();
        f.forEach((k, v) -> b.append(b.isEmpty() ? "" : ", ").append(k).append('=').append(v));
        return b.toString();
    }

    private Optional<Row> selectedRow() {
        Row r = rows.getSelectionModel().getSelectedItem();
        if (r == null) {
            status.setText(I18n.t("nosql.kv.chooseRow"));
        }
        return Optional.ofNullable(r);
    }

    /** Sceglie una riga del valore e ne copia i testi nei campi di modifica. */
    public void selectRow(int index) {
        rows.getSelectionModel().select(index);
    }

    /** Scrive nell'editor di una stringa, come farebbe l'utente. */
    void typeText(String s) {
        text.setText(s);
    }

    /** Scrive nei campi di modifica del valore (il primo è campo o punteggio, il secondo il valore). */
    public void setEditFields(String a, String b) {
        first.setText(a);
        input.setText(b);
    }

    /** Preme il pulsante della riga di modifica con questo testo. */
    public void press(String label) {
        rowEditor.getChildren().stream().filter(n -> n instanceof Button b && b.getText().equals(label))
                .map(Button.class::cast).findFirst().ifPresent(Button::fire);
    }

    private void table(String keyTitle, String valueTitle, String extraTitle) {
        List<TableColumn<Row, String>> cols = new ArrayList<>();
        if (keyTitle != null) {
            cols.add(col(keyTitle, Row::key));
        }
        cols.add(col(valueTitle, Row::value));
        if (extraTitle != null) {
            cols.add(col(extraTitle, Row::extra));
        }
        rows.getColumns().setAll(cols);
        rows.getItems().clear();
        valuePane.setCenter(rows);
    }

    private static TableColumn<Row, String> col(String title, java.util.function.Function<Row, String> f) {
        TableColumn<Row, String> c = new TableColumn<>(title);
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(f.apply(d.getValue())));
        return c;
    }

    private void showHashField(Row row) {
        first.setText(row.key());
        input.setText(row.value());
        // Il campo può avere byte che non sono testo; anche l'area di testo
        // può cambiare alcuni caratteri, per esempio CRLF.
        boolean exact = !row.binaryName() && !(value instanceof KeyValue.Hash h && h.lossy().contains(row.key()))
                && row.key().equals(first.getText()) && row.value().equals(input.getText());
        input.setEditable(exact);
        if (!exact) {
            status.setText(I18n.t(row.binaryName() ? "nosql.kv.binaryReadOnly" : "nosql.kv.lossy"));
        }
    }

    private void putHashField() {
        if (!input.isEditable()) {
            Row row = rows.getSelectionModel().getSelectedItem();
            status.setText(I18n.t(row != null && row.binaryName() ? "nosql.kv.binaryReadOnly" : "nosql.kv.lossy"));
            return;
        }
        edit(new KeyEdit.HashPut(key(), first.getText(), input.getText()));
    }

    private void removeHashField(Row row) {
        if (row.binaryName()) {
            status.setText(I18n.t("nosql.kv.binaryReadOnly"));
            return;
        }
        edit(new KeyEdit.HashRemove(key(), row.key()));
    }

    /**
     * Copia nell'area il testo dell'elemento scelto. Se ha perso byte nella lettura o l'area ne cambia i
     * ritorni a capo resta vuota: riscriverlo com'è mostrato cambierebbe il valore sul server.
     */
    private void showElement(Row row) {
        input.setText(row.value());
        inexact = row.value().indexOf('\ufffd') >= 0 || !row.value().equals(input.getText());
        if (inexact) {
            input.clear();
            status.setText(I18n.t("nosql.kv.lossyElement"));
        }
    }

    /** Il valore scritto nell'area; vuoto se è solo quello della riga scelta, che lì non si può copiare. */
    private Optional<String> element() {
        if (inexact && input.getText().isEmpty()) {
            status.setText(I18n.t("nosql.kv.lossyElement"));
            return Optional.empty();
        }
        return Optional.of(input.getText());
    }

    private void editors(String firstLabel, String secondLabel, Button... buttons) {
        A11y.name(first, firstLabel == null ? "" : firstLabel);
        A11y.name(input, secondLabel);
        first.setPromptText(firstLabel);
        if (input.getPromptText() == null || input.getPromptText().isEmpty() || !(value instanceof KeyValue.Stream)) {
            input.setPromptText(secondLabel);
        }
        first.setPrefColumnCount(10);
        if (firstLabel != null) {
            rowEditor.getChildren().add(first);
        }
        rowEditor.getChildren().add(input);
        rowEditor.getChildren().addAll(buttons);
    }

    private Button action(String label, Runnable r) {
        Button b = new Button(label);
        b.setOnAction(e -> r.run());
        b.disableProperty().bind(locked);
        return b;
    }

    // ------------------------------------------------------------ modifiche

    /** Una modifica: si mostra il comando, si conferma, si esegue e si rilegge la chiave. */
    public void edit(KeyEdit e) {
        edit(e, value != null && creates(e) && e.key().equals(key()));
    }

    /**
     * @param opened vero se la modifica parte dal valore aperto: se intanto la chiave è scaduta non si rifà da sola
     */
    private void edit(KeyEdit e, boolean opened) {
        if (e.key().isEmpty()) {
            status.setText(I18n.t("nosql.kv.chooseKey"));
            return;
        }
        List<String> c;
        try {
            c = dialect.render(e);
        } catch (IllegalArgumentException ex) {
            status.setText(Fx.message(ex));
            return;
        }
        String commands = dialect.preview(e);
        // Togliere da una lista sono più comandi: si dice anche a parole quale voce va via.
        String sentence = e instanceof KeyEdit.ListRemove r
                ? I18n.t("nosql.kv.removeAt", r.key(), Long.toString(r.index()), r.value()) : "";
        String shown = sentence.isEmpty() ? commands : sentence;
        String asked = sentence.isEmpty() ? commands : sentence + "\n\n" + commands;
        if (!allowed(WriteGate.decide(CommandRisk.WRITE, readOnly()), c.getFirst(), asked)) {
            return;
        }
        // Può essere scaduta anche mentre si leggeva la conferma: si guarda subito prima di scrivere.
        work(() -> {
            if (opened) {
                KeyInfo now = store.describe(e.key());
                if (now.type() == KeyType.NONE) {
                    return now;
                }
            }
            store.apply(e);
            try {
                return (Object) store.size();
            } catch (DatabaseException unavailable) {
                // Il conteggio può essere vietato anche quando la scrittura è riuscita.
                return -1L;
            }
        }, result -> {
            if (result instanceof KeyInfo gone) {
                removeKey(gone.key());
                if (gone.key().equals(key())) {
                    showGone(gone);
                }
                status.setText(I18n.t("nosql.kv.gone", gone.key()));
                return;
            }
            long size = (Long) result;
            status.setText(I18n.t("nosql.kv.done", shown));
            String target = e instanceof KeyEdit.Rename r ? r.newKey() : e.key();
            if (e instanceof KeyEdit.Rename r) {
                removeKey(r.key());
            }
            if (e instanceof KeyEdit.Delete) {
                removeKey(e.key());
                current = null;
                value = null;
                keyTitle.setText("");
                keyMeta.setText("");
                valuePane.setCenter(new Label(I18n.t("nosql.kv.chooseKey")));
                valuePane.setBottom(null);
            } else {
                // Solo il server sa se il nuovo nome rispetta il filtro della scansione.
                if (!scanPattern.equals("*") && !scanned.contains(new ScannedKey(target, false))) {
                    needsScan = true;
                }
                selectKey(target);
                openKey(target);
            }
            showCount(size, true);
        });
    }

    private void applyTtl() {
        try {
            long s = Long.parseLong(ttl.getText().strip());
            if (s <= 0) {
                throw new NumberFormatException();
            }
            edit(new KeyEdit.Expire(key(), s));
        } catch (NumberFormatException e) {
            status.setText(I18n.t("nosql.kv.badTtl"));
        }
    }

    /** Scrive la scadenza in secondi nel suo campo (per le prove) e la applica. */
    public void setTtl(long seconds) {
        ttl.setText(Long.toString(seconds));
        applyTtl();
    }

    private void renameDialog() {
        if (current == null) {
            return;
        }
        TextInputDialog d = new TextInputDialog(current.key());
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("nosql.kv.rename"));
        d.setHeaderText(I18n.t("nosql.kv.renameHeader", current.key()));
        d.showAndWait().map(String::strip).filter(s -> !s.isEmpty() && !s.equals(current.key()))
                .ifPresent(n -> edit(new KeyEdit.Rename(current.key(), n)));
    }

    private void newKeyDialog() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("nosql.kv.newKey"));
        dialog.setHeaderText(I18n.t("nosql.kv.newKey"));
        ComboBox<KeyType> type = A11y.name(new ComboBox<>(FXCollections.observableArrayList(KeyType.STRING,
                KeyType.HASH, KeyType.LIST, KeyType.SET, KeyType.ZSET, KeyType.STREAM)), I18n.t("nosql.kv.type"));
        type.setValue(KeyType.STRING);
        TextField name = A11y.name(new TextField(), I18n.t("nosql.kv.keyName"));
        TextField a = A11y.name(new TextField(), I18n.t("nosql.kv.firstValue"));
        a.setPromptText(I18n.t("nosql.kv.firstValueHint"));
        GridPane g = new GridPane();
        g.setHgap(6);
        g.setVgap(6);
        g.addRow(0, new Label(I18n.t("nosql.kv.type")), type);
        g.addRow(1, new Label(I18n.t("nosql.kv.keyName")), name);
        g.addRow(2, new Label(I18n.t("nosql.kv.firstValue")), a);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> newKey(type.getValue(),
                name.getText().strip(), a.getText()));
    }

    /**
     * Crea una chiave con il suo primo valore: per un hash e un flusso
     * {@code campo=valore}, per un insieme ordinato {@code membro=punteggio}.
     */
    public void newKey(KeyType type, String name, String firstValue) {
        if (name.isEmpty()) {
            status.setText(I18n.t("nosql.kv.keyName"));
            return;
        }
        Optional<Map<String, String>> pairs = fieldsOf(firstValue);
        Optional<KeyEdit> e = switch (type) {
            case STRING -> Optional.of(new KeyEdit.SetText(name, firstValue));
            case LIST -> Optional.of(new KeyEdit.ListPush(name, firstValue, false));
            case SET -> Optional.of(new KeyEdit.SetAdd(name, firstValue));
            case HASH -> pairs.map(p -> new KeyEdit.HashPut(name, p.keySet().iterator().next(),
                    p.values().iterator().next()));
            case STREAM -> pairs.map(p -> new KeyEdit.StreamAdd(name, p));
            case ZSET -> pairs.flatMap(p -> parseScore(p.values().iterator().next()).map(sc -> (KeyEdit)
                    new KeyEdit.ZAdd(name, p.keySet().iterator().next(), sc)));
            default -> Optional.empty();
        };
        if (e.isEmpty()) {
            status.setText(I18n.t("nosql.kv.badFields"));
            return;
        }
        edit(e.get(), false);
    }

    // ------------------------------------------------------------ console

    /**
     * Esegue una riga della console: i comandi che leggono subito, quelli che
     * scrivono dopo una conferma, quelli pericolosi dopo due; in sola lettura
     * le scritture si rifiutano.
     */
    public void runConsole(String line) {
        List<String> args;
        try {
            args = dialect.tokenize(line);
        } catch (IllegalArgumentException e) {
            append("> " + line, "(error) " + Fx.message(e));
            return;
        }
        if (args.isEmpty()) {
            return;
        }
        String shown = dialect.display(args);
        Optional<String> refused = dialect.unsupported(args);
        if (refused.isPresent()) {
            append("> " + shown, "(error) " + dialect.unsupportedReason(args).map(ExplanationTexts::text)
                    .orElse(refused.get()));
            return;
        }
        CommandRisk risk = dialect.classify(args);
        if (!allowed(WriteGate.decide(risk, readOnly()), args.getFirst().toUpperCase(Locale.ROOT), shown)) {
            append("> " + shown, I18n.t("nosql.kv.notRun"));
            return;
        }
        command.clear();
        work(() -> store.execute(args), (ConsoleReply r) -> {
            append("> " + shown, r.text());
            if (risk != CommandRisk.READ && current != null) {
                openKey(current.key());
            }
        });
    }

    /** Il testo della console. */
    public String consoleText() {
        return console.getText();
    }

    private void append(String in, String out) {
        console.appendText((console.getText().isEmpty() ? "" : "\n") + in + "\n" + out + "\n");
    }
}

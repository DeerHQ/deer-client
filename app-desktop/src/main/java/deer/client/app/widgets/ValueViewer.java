package deer.client.app.widgets;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.WholeButtons;
import deer.client.engine.ValueFormatter;
import deer.client.transfer.PartialFile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.IndexRange;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * Pannello per vedere, e se serve modificare, il valore di una cella: come
 * testo, JSON o XML indentati, dump esadecimale, immagine o pagine di un PDF. La modalità
 * iniziale si sceglie da sola ({@link ValueFormats#detect}); in basso ci
 * sono tipo, lunghezza e dimensione. Un testo lungo si vede una parte per
 * volta ({@link TextPages}), per non fermare la finestra.
 *
 * <p>Se il pannello è modificabile ({@link #setEditable(boolean)}),
 * «Applica» passa il testo scritto a {@link #setOnCommit(Consumer)} e
 * «Imposta NULL» gli passa {@code null}. Il pannello non cambia il valore da
 * solo: chi riceve la modifica, se la accetta, richiama {@link #show}. I
 * valori binari ({@code byte[]} o l'anteprima {@link ValueFormatter.Binary}
 * letta dal database) non si modificano come testo: se sono un'immagine PNG,
 * JPEG o GIF si vedono come immagine, se sono un PDF come pagine ({@link PdfPreview}).
 * Per disegnarli serve il valore intero: se c'è solo l'inizio resta
 * l'esadecimale, e il pannello dice perché.
 *
 * <p>«Salva su file…» scrive il valore su disco (i byte per i binari, il
 * testo in UTF-8 per il resto); «Carica da file…», solo se il pannello è
 * modificabile, legge un file e lo passa a {@link #setOnCommit(Consumer)}:
 * per una colonna binaria come {@code 0x} seguito dalle cifre esadecimali,
 * che l'editor dei dati converte in byte, altrimenti come testo. I file si
 * leggono e si scrivono fuori dal thread JavaFX: un file letto quando la
 * cella scelta è già un'altra ({@link #setTarget}) non si carica, e si dice.
 */
public final class ValueViewer extends BorderPane {
    /** Oltre questi caratteri il testo si mostra troncato e non si modifica. */
    public static final int MAX_TEXT_CHARS = 2_000_000;
    /** Byte mostrati al massimo nel dump esadecimale. */
    public static final int MAX_HEX_BYTES = 1 << 20;
    /** Il file più grande che «Carica da file…» accetta. */
    public static final long MAX_LOAD_BYTES = 16L << 20;
    /** Il PDF o l'immagine più grande che si legge per disegnarlo. */
    public static final int MAX_DRAWN_BYTES = 32 << 20;

    private final Label title = new Label();
    private final Label typeLabel = new Label();
    private final ToggleGroup modes = new ToggleGroup();
    private final Map<ValueMode, ToggleButton> modeButtons = new EnumMap<>(ValueMode.class);
    private final CheckBox wrap = new CheckBox();
    private final TextArea area = A11y.name(new PartArea(), I18n.t("access.valueText"));
    private final ImageView imageView = new ImageView();
    private final JsonTreeView jsonTree = new JsonTreeView();
    private HtmlPreview htmlPreview;
    private PdfPreview pdfPreview;
    private final ScrollPane imageScroll = new ScrollPane(imageView);
    private final StackPane center = new StackPane();
    private final Label info = new Label();
    private final Label problem = new Label();
    private final Button apply = new Button();
    private final Button setNull = new Button();
    private final Button saveFile = new Button();
    private final Button loadFile = new Button();
    private final Button previousPart = new Button();
    private final Button nextPart = new Button();
    private final Label partLabel = new Label();
    private final HBox partBar = new HBox(6, previousPart, partLabel, nextPart);
    private final HBox editButtons;
    private Consumer<String> onCommit;
    private boolean editable;
    private String column = "";
    private String type = "";
    private Object value;
    private String source = "";
    private ValueMode mode = ValueMode.TEXT;
    private boolean dirty;
    private boolean programmatic;
    private boolean truncated;
    /** Il testo nell'area, diviso in parti, e quella che si vede. */
    private TextPages pages = TextPages.of("");
    private int part;
    /** La parte com'è nell'area, con gli a capo che ci sono solo per la visualizzazione. */
    private FoldedText shownPart = pages.shown(0);
    /** Vero se ogni a capo del testo di partenza è {@code \r\n}. */
    private boolean crlf;
    /** Vero se il testo ha caratteri che l'area di testo toglie: modificandolo si perderebbero. */
    private boolean hiddenControls;
    /** Nessuna cella scelta: c'è scritto «Nessun valore», e non anche NULL. */
    private boolean empty = true;
    private Image image;
    /** L'immagine che si sta leggendo fuori dal thread JavaFX, o {@code null}. */
    private ImageReading imageReading;
    /** La lunghezza vera di un binario di cui si ha solo l'anteprima, -1 se il valore è completo. */
    private long binaryLength = -1;
    private Boolean binaryColumn;
    /** Gli strumenti del tipo della colonna (lista, UUID, intervallo…), sotto l'intestazione. */
    private final javafx.scene.layout.VBox header = new javafx.scene.layout.VBox(6);
    private java.util.function.UnaryOperator<String> validator = text -> null;
    private final FileWork files;
    /** Dove finirebbe adesso un valore passato a chi riceve le modifiche. */
    private Supplier<Object> target = () -> "";
    /** La lettura di «Carica da file…» in corso, o {@code null}. */
    private Loading loading;

    /**
     * Una lettura in corso.
     *
     * @param target dove va il valore letto
     * @param file il file
     */
    private record Loading(Object target, Path file) {}

    /** L'area del testo: ciò che si copia non ha gli a capo aggiunti per la visualizzazione. */
    private final class PartArea extends TextArea {
        @Override
        public void cut() {
            // Rifiutata la copia, il testo non si taglia.
            if (!getSelectedText().isEmpty() && deer.client.app.admin.ProtectedRead.confirmLeaving(ValueViewer.this)) {
                super.copy();
                deleteText(getSelection());
            }
        }

        @Override
        public void copy() {
            if (!getSelectedText().isEmpty() && !deer.client.app.admin.ProtectedRead.confirmLeaving(ValueViewer.this)) {
                return;
            }
            if (!shownPart.folded()) {
                super.copy();
                return;
            }
            IndexRange selection = getSelection();
            String text = shownPart.plain(selection.getStart(), selection.getEnd());
            if (!text.isEmpty()) {
                ClipboardContent content = new ClipboardContent();
                content.putString(text);
                Clipboard.getSystemClipboard().setContent(content);
            }
        }
    }

    /** Un'immagine in lettura. Non tiene il pannello, che intanto può sparire. */
    private static final class ImageReading {
        final byte[] bytes;
        volatile boolean unwanted;

        ImageReading(byte[] bytes) {
            this.bytes = bytes;
        }
    }

    /**
     * Crea il pannello vuoto, in sola lettura.
     *
     * @param files come si leggono e si scrivono i file
     */
    public ValueViewer(FileWork files) {
        this.files = files;
        getStyleClass().add("value-viewer");
        title.getStyleClass().add("value-title");
        typeLabel.getStyleClass().add("value-type");
        for (ValueMode m : ValueMode.values()) {
            ToggleButton b = new ToggleButton(modeLabel(m));
            b.setToggleGroup(modes);
            b.setUserData(m);
            b.getStyleClass().add("value-mode");
            modeButtons.put(m, b);
        }
        // «PDF» c'è solo per un PDF, al posto di «Immagine»: sette modi riempiono già il cassetto.
        ToggleButton pdf = modeButtons.get(ValueMode.PDF);
        pdf.visibleProperty().bind(pdf.disableProperty().not());
        pdf.managedProperty().bind(pdf.visibleProperty());
        ToggleButton picture = modeButtons.get(ValueMode.IMAGE);
        picture.visibleProperty().bind(pdf.disableProperty());
        picture.managedProperty().bind(picture.visibleProperty());
        modes.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                modes.selectToggle(old);
            } else if (!programmatic) {
                changeMode((ValueMode) now.getUserData());
            }
        });
        wrap.setText(I18n.t("widgets.value.wrap"));
        wrap.selectedProperty().addListener((o, a, b) -> area.setWrapText(b && mode != ValueMode.HEX));
        wrap.setSelected(true);

        HBox modeBox = new HBox(0, modeButtons.values().toArray(ToggleButton[]::new));
        modeBox.getStyleClass().add("value-modes");
        // Due righe: il nome della colonna sopra, i modi sotto, così restano leggibili anche
        // quando il pannello è stretto; «A capo» scende se accanto ai modi non ci sta.
        modeButtons.values().forEach(m -> m.setMinWidth(Region.USE_PREF_SIZE));
        HBox names = new HBox(8, title, typeLabel);
        names.setAlignment(Pos.CENTER_LEFT);
        header.getChildren().setAll(names, WholeButtons.row(modeBox, wrap));
        header.getStyleClass().add("value-header");
        setTop(header);

        area.getStyleClass().add("value-text");
        area.textProperty().addListener((o, a, b) -> {
            if (programmatic) {
                return;
            }
            shownPart.edited(b);
            if (!dirty) {
                dirty = true;
                updateButtons();
            }
        });
        imageScroll.setFitToWidth(true);
        imageScroll.setFitToHeight(true);
        imageScroll.getStyleClass().add("value-image");
        StackPane.setAlignment(imageView, Pos.CENTER);
        center.getChildren().add(area);
        setCenter(center);

        info.getStyleClass().add("value-info");
        problem.getStyleClass().add("value-problem");
        problem.setWrapText(true);
        // Anche invisibile: fuori dall'impaginazione resterebbe dov'era, vuoto, sopra i pulsanti delle parti.
        problem.visibleProperty().bind(problem.textProperty().isNotEmpty());
        problem.managedProperty().bind(problem.visibleProperty());
        apply.setText(I18n.t("widgets.value.apply"));
        setNull.setText(I18n.t("widgets.value.setNull"));
        apply.setOnAction(e -> commit(editedText()));
        jsonTree.setOnCommit(this::commit);
        setNull.setOnAction(e -> commit(null));
        saveFile.setText(I18n.t("grid.value.saveFile"));
        deer.client.app.ui.Icons.only(saveFile, deer.client.app.ui.Icon.EXPORT, I18n.t("grid.value.saveFile"));
        saveFile.setOnAction(e -> saveToFile());
        loadFile.setText(I18n.t("grid.value.loadFile"));
        deer.client.app.ui.Icons.only(loadFile, deer.client.app.ui.Icon.IMPORT, I18n.t("grid.value.loadFile"));
        loadFile.setOnAction(e -> loadFromFile());
        WholeButtons.keep(java.util.List.of(loadFile, setNull, apply));
        editButtons = new HBox(6, loadFile, setNull, apply);
        previousPart.setText(I18n.t("widgets.value.partPrevious"));
        previousPart.setOnAction(e -> showPart(part - 1));
        nextPart.setText(I18n.t("widgets.value.partNext"));
        nextPart.setOnAction(e -> showPart(part + 1));
        WholeButtons.keep(java.util.List.of(previousPart, nextPart));
        partBar.setAlignment(Pos.CENTER_LEFT);
        partBar.managedProperty().bind(partBar.visibleProperty());
        partBar.setVisible(false);
        // Se il pannello è stretto i pulsanti vanno sotto il tipo e la lunghezza: «Applica» si vede sempre.
        VBox bottom = new VBox(4, partBar, problem, WholeButtons.row(info, saveFile, editButtons));
        bottom.getStyleClass().add("value-footer");
        setBottom(bottom);
        sceneProperty().addListener((o, was, now) -> {
            // Dopo, perché il pannello può solo cambiare posto.
            Platform.runLater(this::sceneChanged);
        });
        clear();
    }

    /**
     * Mostra un valore. {@code value} può essere null (NULL), una stringa,
     * un {@code byte[]} o qualunque oggetto, mostrato con {@code toString}.
     */
    public void show(String columnName, String typeName, Object value) {
        this.column = columnName == null ? "" : columnName;
        this.type = typeName == null ? "" : typeName;
        if (value instanceof ValueFormatter.Binary b) {
            this.value = b.head();
            this.binaryLength = b.length() > b.head().length ? b.length() : -1;
        } else {
            this.value = value;
            this.binaryLength = -1;
        }
        value = this.value;
        this.source = value instanceof byte[] ? "" : ValueFormats.toText(value);
        this.dirty = false;
        this.image = null;
        this.empty = false;
        title.setText(column);
        int dimension = dimension(type, source);
        typeLabel.setText(dimension > 0 ? type + " · " + I18n.t("widgets.value.dimension", dimension) : type);
        ValueMode detected = ValueFormats.detect(type, value);
        if (binaryLength >= 0 && (detected == ValueMode.IMAGE || detected == ValueMode.PDF)) {
            // Di un'immagine o di un PDF a metà non si disegna niente.
            detected = ValueMode.HEX;
        }
        modeButtons.get(ValueMode.IMAGE).setDisable(detected != ValueMode.IMAGE);
        modeButtons.get(ValueMode.PDF).setDisable(detected != ValueMode.PDF);
        setModeSilently(keepChosenMode(detected, value));
        render();
    }

    /**
     * L'albero JSON e l'anteprima HTML, scelti dall'utente, restano scelti
     * passando a un valore dello stesso genere: dopo «Applica» l'albero non
     * torna al testo indentato.
     */
    private ValueMode keepChosenMode(ValueMode detected, Object value) {
        if (mode == ValueMode.TREE && detected == ValueMode.JSON) {
            return ValueMode.TREE;
        }
        if (mode == ValueMode.HTML && !(value instanceof byte[]) && value != null
                && (detected == ValueMode.TEXT || detected == ValueMode.XML)) {
            return ValueMode.HTML;
        }
        return detected;
    }

    /**
     * Dice se la colonna è binaria, per «Carica da file…»; {@code null} per
     * dedurlo dal valore e dal nome del tipo.
     */
    public void setBinaryColumn(Boolean binary) {
        this.binaryColumn = binary;
    }

    /** Svuota il pannello. */
    public void clear() {
        binaryLength = -1;
        column = "";
        type = "";
        value = null;
        source = "";
        dirty = false;
        image = null;
        empty = true;
        title.setText(I18n.t("widgets.value.empty"));
        typeLabel.setText("");
        modeButtons.get(ValueMode.IMAGE).setDisable(true);
        modeButtons.get(ValueMode.PDF).setDisable(true);
        setModeSilently(ValueMode.TEXT);
        render();
        info.setText("");
        setNull.setDisable(true);
        apply.setDisable(true);
        saveFile.setDisable(true);
    }

    /** Quanti numeri ha un vettore scritto come {@code [a,b,c]}; 0 se non è un vettore. */
    private static int dimension(String type, String text) {
        String t = text == null ? "" : text.strip();
        if (!type.toLowerCase(java.util.Locale.ROOT).contains("vector") || !t.startsWith("[") || !t.endsWith("]")
                || t.length() < 3) {
            return 0;
        }
        return (int) t.chars().filter(c -> c == ',').count() + 1;
    }

    /**
     * Mostra un avviso al posto di un valore che non c'è ancora o che non si è
     * potuto leggere, come un LOB letto su richiesta: niente da modificare, da
     * applicare o da salvare su file finché il valore non arriva con {@link #show}.
     */
    public void showNotice(String columnName, String typeName, String message) {
        clear();
        empty = false;
        column = columnName == null ? "" : columnName;
        type = typeName == null ? "" : typeName;
        title.setText(column);
        typeLabel.setText(type);
        area.setPromptText(message == null ? "" : message);
        setEditable(false);
    }

    /** Rende il valore modificabile (solo testo, JSON e XML; mai i binari). */
    public void setEditable(boolean editable) {
        this.editable = editable;
        updateButtons();
    }

    /** Un avviso sotto il valore mostrato, fino al prossimo. */
    public void setProblem(String text) {
        problem.setText(text == null ? "" : text);
    }

    /** Porta il cursore nel testo del valore. */
    public void focusText() {
        area.requestFocus();
    }

    /** Vero se il pannello accetta modifiche. */
    public boolean isEditable() {
        return editable;
    }

    /** Chi riceve il nuovo valore: il testo da «Applica», {@code null} da «Imposta NULL». */
    public void setOnCommit(Consumer<String> onCommit) {
        this.onCommit = onCommit;
    }

    /**
     * Dice dove finirebbe adesso un valore passato a {@link #setOnCommit}, per
     * esempio la cella scelta: un file letto per un'altra destinazione non si
     * carica. Due destinazioni si confrontano con {@code equals}.
     */
    public void setTarget(Supplier<Object> target) {
        this.target = target;
    }

    /** Cambia modalità, come i pulsanti in alto. Immagine e PDF si scelgono solo se il valore lo è. */
    public void setMode(ValueMode mode) {
        if (modeButtons.get(mode).isDisable()) {
            return;
        }
        modes.selectToggle(modeButtons.get(mode));
    }

    /** La modalità corrente. */
    public ValueMode getMode() {
        return mode;
    }

    /** A capo automatico nel testo. */
    public void setWrapText(boolean wrapText) {
        wrap.setSelected(wrapText);
    }

    /** Vero se il testo è stato modificato e non ancora applicato. */
    public boolean isDirty() {
        return dirty;
    }

    private static String modeLabel(ValueMode m) {
        return switch (m) {
            case TEXT -> I18n.t("widgets.value.modeText");
            case JSON -> "JSON";
            case XML -> "XML";
            case HEX -> "Hex";
            case IMAGE -> I18n.t("widgets.value.modeImage");
            case PDF -> "PDF";
            case TREE -> I18n.t("widgets.value.modeTree");
            case HTML -> "HTML";
        };
    }

    private void setModeSilently(ValueMode m) {
        programmatic = true;
        try {
            mode = m;
            modes.selectToggle(modeButtons.get(m));
        } finally {
            programmatic = false;
        }
    }

    private void changeMode(ValueMode m) {
        if (dirty && isTextMode(mode)) {
            // Le modifiche non applicate passano alla nuova modalità.
            source = editedText();
        }
        mode = m;
        render();
    }

    private static boolean isTextMode(ValueMode m) {
        return m == ValueMode.TEXT || m == ValueMode.JSON || m == ValueMode.XML;
    }

    private String sourceText() {
        if (value instanceof byte[] b && !dirty) {
            return new String(b, StandardCharsets.UTF_8);
        }
        return source;
    }

    /**
     * Il testo scritto nell'area, con gli a capo del valore di partenza:
     * l'area toglie i ritorni a capo, e «Applica» cambierebbe ogni riga.
     */
    private String editedText() {
        String text = pages.with(part, shownPart.plain());
        return crlf ? text.replace("\r\n", "\n").replace("\n", "\r\n") : text;
    }

    /** Guarda che cosa del testo di partenza l'area non terrebbe. */
    private void checkControls() {
        String s = isTextMode(mode) ? sourceText() : "";
        if (s.length() > MAX_TEXT_CHARS) {
            s = "";
        }
        String rest = s.replace("\r\n", "");
        crlf = rest.length() < s.length() && rest.indexOf('\n') < 0;
        hiddenControls = (crlf ? rest : s).chars().anyMatch(c -> c < 0x20 && c != '\n' && c != '\t' || c == 0x7F);
    }

    private void render() {
        problem.setText("");
        truncated = false;
        partBar.setVisible(false);
        checkControls();
        area.setPromptText(!empty && value == null && !dirty ? "NULL" : "");
        if (mode != ValueMode.PDF && pdfPreview != null) {
            pdfPreview.close();
        }
        if (imageReading != null && (mode != ValueMode.IMAGE || imageReading.bytes != value)) {
            imageReading.unwanted = true;
            imageReading = null;
        }
        switch (mode) {
            case TEXT -> showText(sourceText());
            case JSON -> {
                String s = sourceText();
                try {
                    showText(s.length() > MAX_TEXT_CHARS ? s : JsonFormatter.prettyPrint(s.strip(), 2));
                } catch (JsonFormatter.JsonException e) {
                    showText(s);
                    problem.setText(I18n.t("widgets.value.invalidJson", e.getMessage()));
                }
            }
            case XML -> {
                String s = sourceText();
                try {
                    showText(s.length() > MAX_TEXT_CHARS ? s : XmlFormatter.format(s, 2));
                } catch (IllegalArgumentException e) {
                    showText(s);
                    problem.setText(I18n.t("widgets.value.invalidXml", String.valueOf(e.getMessage())));
                }
            }
            case HEX -> {
                byte[] bytes = value instanceof byte[] b && !dirty ? b : sourceText().getBytes(StandardCharsets.UTF_8);
                showText(HexDump.dump(bytes, MAX_HEX_BYTES));
                truncated = bytes.length > MAX_HEX_BYTES;
            }
            case IMAGE -> showImage();
            case PDF -> showPdf();
            case TREE -> showTree();
            case HTML -> showHtml();
        }
        if (binaryLength >= 0 && problem.getText().isEmpty() && value instanceof byte[] b
                && ValueFormats.isDrawable(b)) {
            problem.setText(binaryLength > MAX_DRAWN_BYTES
                    ? I18n.t("widgets.value.tooLargeToDraw", ValueFormats.humanSize(MAX_DRAWN_BYTES, I18n.locale()))
                    : I18n.t("grid.value.onlyStart"));
        }
        updateInfo();
        updateButtons();
    }

    private void showText(String text) {
        String shown = text;
        if (shown.length() > MAX_TEXT_CHARS) {
            shown = shown.substring(0, MAX_TEXT_CHARS);
            truncated = true;
            problem.setText(I18n.t("widgets.value.truncated", MAX_TEXT_CHARS));
        }
        pages = TextPages.of(shown);
        fillArea(0);
        area.setWrapText(wrap.isSelected() && mode != ValueMode.HEX);
        area.getStyleClass().remove("value-hex");
        if (mode == ValueMode.HEX) {
            area.getStyleClass().add("value-hex");
        }
        center.getChildren().setAll(area);
        partBar.setVisible(pages.count() > 1);
    }

    /** Mette nell'area la parte {@code i} del testo. */
    private void fillArea(int i) {
        part = i;
        shownPart = pages.shown(i);
        programmatic = true;
        try {
            area.setText(shownPart.text());
            area.positionCaret(0);
            area.setScrollTop(0);
        } finally {
            programmatic = false;
        }
        partLabel.setText(I18n.t("widgets.value.part", i + 1, pages.count()));
        previousPart.setDisable(i == 0);
        nextPart.setDisable(i == pages.count() - 1);
    }

    /** Passa a un'altra parte, senza perdere ciò che si è scritto in questa. */
    private void showPart(int i) {
        if (dirty && isTextMode(mode)) {
            String edited = shownPart.plain();
            pages = TextPages.of(pages.with(part, crlf ? edited.replace("\n", "\r\n") : edited));
        }
        fillArea(Math.max(0, Math.min(i, pages.count() - 1)));
        if (problem.getText().equals(I18n.t("widgets.value.folded"))) {
            problem.setText("");
        }
        updateButtons();
    }

    private void showTree() {
        if (!jsonTree.show(sourceText().length() > MAX_TEXT_CHARS ? "" : sourceText())) {
            problem.setText(jsonTree.problem());
        }
        jsonTree.setEditable(editable && !loadingHere() && !(value instanceof byte[]));
        center.getChildren().setAll(jsonTree);
    }

    private void showHtml() {
        if (htmlPreview == null) {
            htmlPreview = new HtmlPreview();
        }
        htmlPreview.show(sourceText());
        center.getChildren().setAll(htmlPreview);
    }

    private void showPdf() {
        if (pdfPreview == null) {
            pdfPreview = new PdfPreview();
            pdfPreview.setOnUnreadable(kind -> {
                modeButtons.get(ValueMode.PDF).setDisable(true);
                setModeSilently(ValueMode.HEX);
                render();
                problem.setText(PdfPreview.problem(kind) + " " + I18n.t("widgets.pdf.hex"));
            });
        }
        center.getChildren().setAll(pdfPreview);
        pdfPreview.show((byte[]) value);
    }

    /** Pannello o scheda chiusi: il PDF si lascia andare, e si riapre se il pannello torna. */
    private void sceneChanged() {
        if (pdfPreview == null) {
            return;
        }
        if (getScene() == null) {
            pdfPreview.close();
        } else if (mode == ValueMode.PDF) {
            pdfPreview.show((byte[]) value);
        }
    }

    /** Le pagine del PDF, {@code null} finché non se n'è mai mostrato uno. */
    public PdfPreview pdfPreview() {
        return pdfPreview;
    }

    /** L'albero JSON del pannello. */
    public JsonTreeView jsonTree() {
        return jsonTree;
    }

    /** L'anteprima HTML, {@code null} finché non si è mai mostrata. */
    public HtmlPreview htmlPreview() {
        return htmlPreview;
    }

    private void showImage() {
        if (image == null && value instanceof byte[] b) {
            loadImage(b);
            return;
        }
        if (image == null || image.isError()) {
            setModeSilently(ValueMode.HEX);
            render();
            problem.setText(I18n.t("widgets.value.imageError"));
            return;
        }
        imageView.setImage(image);
        imageView.setPreserveRatio(true);
        imageView.setSmooth(true);
        imageView.fitWidthProperty().unbind();
        imageView.setFitWidth(0);
        imageView.setFitHeight(0);
        StackPane holder = new StackPane(imageView);
        holder.getStyleClass().add("value-image-holder");
        imageScroll.setContent(holder);
        center.getChildren().setAll(imageScroll);
    }

    /** Un'immagine si legge fuori dal thread JavaFX; se intanto il valore cambia, si lascia perdere. */
    private void loadImage(byte[] bytes) {
        showText("");
        area.setPromptText(I18n.t("grid.lob.loading"));
        if (imageReading != null) {
            return;
        }
        ImageReading asked = new ImageReading(bytes);
        imageReading = asked;
        Fx.onWhileAlive(PreviewThread.run(() -> ImagePreview.read(bytes, () -> asked.unwanted), () -> asked.unwanted),
                this, (viewer, read) -> viewer.imageLoaded(asked, read),
                (viewer, e) -> viewer.imageLoaded(asked, null));
    }

    private void imageLoaded(ImageReading asked, Image read) {
        if (imageReading != asked) {
            return;
        }
        imageReading = null;
        if (read == null || read.isError()) {
            modeButtons.get(ValueMode.IMAGE).setDisable(true);
            setModeSilently(ValueMode.HEX);
            render();
            problem.setText(I18n.t("widgets.value.imageError"));
            return;
        }
        image = read;
        render();
    }

    private void updateInfo() {
        if (loadingHere()) {
            info.setText(I18n.t("grid.value.loading", loading.file().getFileName()));
            return;
        }
        if (value == null && !dirty) {
            info.setText(column.isEmpty() && type.isEmpty() ? "" : "NULL");
            return;
        }
        String size;
        if (value instanceof byte[] b && !dirty) {
            long length = binaryLength >= 0 ? binaryLength : b.length;
            size = I18n.t("widgets.value.bytes", ValueFormats.humanSize(length, I18n.locale()), length);
            if (binaryLength >= 0) {
                size += " · " + I18n.t("grid.value.preview", b.length);
            }
            String format = ValueFormats.imageFormat(b);
            if (format != null) {
                size += " · " + format;
                if (image != null && !image.isError()) {
                    size += " " + (int) image.getWidth() + "×" + (int) image.getHeight();
                }
            }
            if (ValueFormats.isPdf(b)) {
                size += " · PDF";
            }
        } else {
            String s = source;
            size = I18n.t("widgets.value.chars", s.length(),
                    ValueFormats.humanSize(utf8Length(s), I18n.locale()));
        }
        info.setText(size);
    }

    private void updateButtons() {
        // Mentre arriva un file per questa cella il valore non si cambia: il file prenderebbe il suo posto.
        boolean open = editable && !loadingHere();
        boolean canEdit = open && !(value instanceof byte[]) && isTextMode(mode) && !truncated && !hiddenControls;
        if (hiddenControls && open && problem.getText().isEmpty()) {
            problem.setText(I18n.t("widgets.value.controls"));
        }
        if (shownPart.folded() && problem.getText().isEmpty()) {
            problem.setText(I18n.t("widgets.value.folded"));
        }
        area.setEditable(canEdit);
        jsonTree.setEditable(open && !(value instanceof byte[]));
        loadFile.setDisable(!open);
        editButtons.setVisible(editable);
        editButtons.setManaged(editable);
        apply.setDisable(!canEdit || !dirty);
        setNull.setDisable(!open || value == null && !dirty);
        saveFile.setDisable(value == null && !dirty || column.isEmpty() && type.isEmpty());
    }

    /** Vero se si sta leggendo un file per il valore mostrato. */
    private boolean loadingHere() {
        return loading != null && loading.target().equals(target.get());
    }

    /** Vero se la colonna mostrata è binaria. */
    private boolean binary() {
        if (binaryColumn != null) {
            return binaryColumn;
        }
        String t = type.toLowerCase(Locale.ROOT);
        return value instanceof byte[] || t.contains("blob") || t.contains("binary") || t.contains("bytea")
                || t.equals("image") || t.contains("raw");
    }

    private void saveToFile() {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(this)) {
            return;
        }
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle(I18n.t("grid.value.saveFile"));
        String ext = value instanceof byte[] b && ValueFormats.imageFormat(b) != null
                ? "." + ValueFormats.imageFormat(b).toLowerCase(Locale.ROOT)
                : value instanceof byte[] p ? ValueFormats.isPdf(p) ? ".pdf" : ".bin" : ".txt";
        chooser.setInitialFileName((column.isEmpty() ? "valore" : column) + ext);
        java.io.File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene() == null ? Fx.owner() : getScene().getWindow());
        if (file == null) {
            return;
        }
        if (binaryLength >= 0 && !dirty && !Fx.confirm(I18n.t("grid.value.saveFile"),
                I18n.t("grid.value.partial", ((byte[]) value).length, binaryLength))) {
            return;
        }
        if (!dirty && ValueFormatter.isPreview(value) && !Fx.confirm(I18n.t("grid.value.saveFile"),
                I18n.t("grid.value.partialText", ValueFormatter.LOB_PREVIEW))) {
            return;
        }
        saveTo(file.toPath());
    }

    /** Scrive sul file il valore mostrato adesso; un errore si mostra. */
    public CompletableFuture<Void> saveTo(Path file) {
        byte[] bytes = value instanceof byte[] b && !dirty ? b : null;
        String text = bytes != null ? null : dirty && isTextMode(mode) ? editedText() : source;
        CompletableFuture<Void> saved = files.run(I18n.t("grid.value.saveFile"), file, null, () -> {
            write(file, bytes != null ? bytes : text.getBytes(StandardCharsets.UTF_8));
            return null;
        });
        Fx.on(saved, done -> { }, e -> Fx.error(I18n.t("grid.value.saveFile"), e));
        return saved;
    }

    private static void write(Path file, byte[] bytes) throws IOException {
        PartialFile part = PartialFile.of(file);
        try {
            Files.write(part.path(), bytes);
        } catch (IOException e) {
            part.discard();
            throw e;
        }
        part.keep();
    }

    private void loadFromFile() {
        if (!editable) {
            return;
        }
        javafx.stage.FileChooser chooser = new javafx.stage.FileChooser();
        chooser.setTitle(I18n.t("grid.value.loadFile"));
        java.io.File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, getScene() == null ? Fx.owner() : getScene().getWindow());
        if (file != null) {
            loadFrom(file.toPath());
        }
    }

    /** Legge il file e, se la destinazione è ancora quella di adesso, lo passa a chi riceve le modifiche. */
    public void loadFrom(Path file) {
        if (!editable) {
            return;
        }
        Loading asked = new Loading(target.get(), file);
        loading = asked;
        updateInfo();
        updateButtons();
        boolean binary = binary();
        CompletableFuture<String> read = files.run(I18n.t("grid.value.loadFile"), file, () -> { },
                () -> read(file, binary));
        Fx.onWhileAlive(read, this, (viewer, text) -> viewer.loaded(asked, text, null),
                (viewer, e) -> viewer.loaded(asked, null, e));
    }

    /** Il file come testo da passare a chi riceve le modifiche, o {@code null} se è troppo grande. */
    private static String read(Path file, boolean binary) throws IOException {
        if (Files.size(file) > MAX_LOAD_BYTES) {
            return null;
        }
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes((int) MAX_LOAD_BYTES + 1);
        }
        if (bytes.length > MAX_LOAD_BYTES) {
            return null;
        }
        return binary ? "0x" + HexFormat.of().formatHex(bytes) : utf8(bytes);
    }

    /**
     * Il testo di un file in UTF-8. Una sequenza non valida si segnala invece di
     * diventare U+FFFD, che salvato altererebbe il dato senza avviso;
     * un U+FFFD scritto davvero nel file resta.
     */
    static String utf8(byte[] bytes) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
    }

    private void loaded(Loading asked, String text, Throwable error) {
        if (loading == asked) {
            loading = null;
            updateInfo();
            updateButtons();
        }
        if (error instanceof CharacterCodingException) {
            Fx.error(I18n.t("grid.value.loadFile"), I18n.t("grid.value.notUtf8", asked.file().getFileName()));
        } else if (error != null) {
            Fx.error(I18n.t("grid.value.loadFile"), error);
        } else if (text == null) {
            Fx.error(I18n.t("grid.value.loadFile"), I18n.t("grid.value.tooLarge",
                    ValueFormats.humanSize(MAX_LOAD_BYTES, I18n.locale())));
        } else if (!editable || !asked.target().equals(target.get())) {
            Fx.info(I18n.t("grid.value.loadFile"), I18n.t("grid.value.loadStale", asked.file().getFileName()));
        } else {
            commit(text);
        }
    }

    /**
     * Mette sotto l'intestazione gli strumenti del tipo della colonna, come
     * la scelta tra i valori di un tipo enumerato; {@code null} li toglie.
     */
    public void setTypeTools(javafx.scene.Node tools) {
        if (header.getChildren().size() > 2) {
            header.getChildren().remove(2, header.getChildren().size());
        }
        if (tools != null) {
            header.getChildren().add(tools);
        }
    }

    /**
     * Chi controlla il testo prima di «Applica»: restituisce il problema da
     * mostrare, o {@code null} se il testo va bene (per esempio un JSON
     * valido); {@code null} accetta tutto.
     */
    public void setValidator(java.util.function.UnaryOperator<String> validator) {
        this.validator = validator == null ? text -> null : validator;
    }

    private void commit(String newValue) {
        String invalid = newValue == null ? null : validator.apply(newValue);
        if (invalid != null) {
            problem.setText(invalid);
            return;
        }
        if (onCommit != null) {
            dirty = false;
            if (newValue != null) {
                source = newValue;
            }
            onCommit.accept(newValue);
            updateButtons();
        }
    }

    private static long utf8Length(String s) {
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                n++;
            } else if (c < 0x800) {
                n += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                n += 4;
                i++;
            } else {
                n += 3;
            }
        }
        return n;
    }
}

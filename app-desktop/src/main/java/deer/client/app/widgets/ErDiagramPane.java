package deer.client.app.widgets;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.WholeButtons;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.control.ToolBar;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.FileChooser;

/**
 * Il diagramma ER con la sua barra: zoom −/+, adatta, 100%, disposizione
 * automatica, aggiungi una nota, esporta in PNG, SVG o PDF e un campo per cercare una tabella, che la
 * seleziona e la centra (Invio passa alla successiva).
 */
public final class ErDiagramPane extends BorderPane {
    private final ErDiagramView view = new ErDiagramView();
    private final TextField search = new TextField();
    private final Label searchInfo = new Label();
    private final Label zoomLabel = new Label();
    private List<ErTable> results = List.of();
    private int resultIndex = -1;
    private String exportName = "diagramma";
    private final javafx.scene.control.ComboBox<ErNotation> notation = new javafx.scene.control.ComboBox<>();
    private final ToolBar bar;
    private final FileWork files;

    /** Crea il pannello con un diagramma vuoto. */
    public ErDiagramPane(FileWork files) {
        this.files = files;
        getStyleClass().add("er-diagram-pane");
        Button zoomOut = Icons.only(button("", I18n.t("widgets.er.zoomOut"), view::zoomOut), Icon.ZOOM_OUT,
                I18n.t("widgets.er.zoomOut"));
        Button zoomIn = Icons.only(button("", I18n.t("widgets.er.zoomIn"), view::zoomIn), Icon.ZOOM_IN,
                I18n.t("widgets.er.zoomIn"));
        Button fit = Icons.with(button(I18n.t("widgets.er.fit"), I18n.t("widgets.er.fitTip"), view::fit), Icon.FIT);
        // Non «100%»: accanto c'è lo zoom di adesso, scritto così.
        Button actual = button("1:1", I18n.t("widgets.er.reset"), view::reset);
        actual.setAccessibleText(I18n.t("widgets.er.reset"));
        // Senza icona, stretto resterebbe solo «…».
        actual.setMinWidth(Region.USE_PREF_SIZE);
        Button relayout = Icons.with(button(I18n.t("widgets.er.autoLayout"), I18n.t("widgets.er.autoLayoutTip"),
                view::relayout), Icon.LAYOUT);
        Button note = Icons.with(button(I18n.t("widgets.er.addNote"), I18n.t("widgets.er.addNoteTip"),
                view::promptNewNote), Icon.EDIT);
        Button png = Icons.with(button(I18n.t("widgets.er.exportPng"), I18n.t("widgets.er.exportPngTip"),
                this::exportPng), Icon.EXPORT);
        Button svg = Icons.with(button(I18n.t("widgets.er.exportSvg"), I18n.t("widgets.er.exportSvgTip"),
                this::exportSvg), Icon.EXPORT);
        Button pdf = Icons.with(button(I18n.t("widgets.er.exportPdf"), I18n.t("widgets.er.exportPdfTip"),
                this::exportPdf), Icon.EXPORT);
        Button print = button(I18n.t("menu.printPlanShort"), I18n.t("widgets.er.printTip"), this::print);
        Button graphml = Icons.with(button(I18n.t("widgets.er.exportGraphml"),
                I18n.t("widgets.er.exportGraphmlTip"), this::exportGraphml), Icon.EXPORT);
        notation.getItems().setAll(ErNotation.values());
        notation.setValue(ErNotation.CROWS_FOOT);
        notation.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ErNotation n) {
                return n == null ? "" : switch (n) {
                    case CROWS_FOOT -> I18n.t("widgets.er.notationCrowsFoot");
                    case IDEF1X -> I18n.t("widgets.er.notationIdef1x");
                };
            }

            @Override
            public ErNotation fromString(String s) {
                return null;
            }
        });
        notation.setTooltip(new Tooltip(I18n.t("widgets.er.notationTip")));
        notation.valueProperty().addListener((o, a, b) -> view.setNotation(b));
        zoomLabel.getStyleClass().add("er-zoom-label");
        zoomLabel.setMinWidth(44);
        zoomLabel.setAlignment(Pos.CENTER);
        view.zoomProperty().addListener((o, a, b) -> updateZoomLabel());
        updateZoomLabel();

        search.setPromptText(I18n.t("widgets.er.search"));
        search.setPrefColumnCount(16);
        // Se la barra è stretta si accorcia la casella, non esce ciò che la segue.
        search.setMinWidth(60);
        searchInfo.getStyleClass().add("er-search-info");
        searchInfo.setMinWidth(Region.USE_PREF_SIZE);
        search.textProperty().addListener((o, a, b) -> {
            results = view.findTables(b);
            resultIndex = -1;
            if (!results.isEmpty()) {
                showResult(0);
            } else {
                searchInfo.setText(b == null || b.isBlank() ? "" : I18n.t("widgets.er.notFound"));
            }
        });
        search.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && !results.isEmpty()) {
                int next = e.isShiftDown() ? resultIndex - 1 : resultIndex + 1;
                showResult(Math.floorMod(next, results.size()));
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                search.clear();
                view.requestFocus();
                e.consume();
            }
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        bar = new ToolBar(zoomOut, zoomLabel, zoomIn, fit, actual, new Separator(), relayout, note,
                new Separator(), notation, png, svg, pdf, print, graphml, spacer, searchInfo, search);
        WholeButtons.keep(bar.getItems());
        bar.getStyleClass().add("er-toolbar");
        setTop(bar);
        setCenter(view);
    }

    /**
     * Il diagramma prima della barra: adattandosi alla vista cambia la percentuale,
     * che così entra nello stesso fotogramma. Nel successivo la finestra aspetterebbe
     * ferma la fine del disegno di uno schema grande.
     */
    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        view.layout();
    }

    /**
     * Aggiunge controlli alla barra, prima del campo di ricerca: serve a chi
     * usa il pannello per azioni sue, come la modalità di modifica.
     */
    public void addToolbarItems(javafx.scene.Node... items) {
        int at = bar.getItems().indexOf(searchInfo) - 1;
        WholeButtons.keep(List.of(items));
        bar.getItems().addAll(Math.max(0, at), List.of(items));
    }

    /** La scelta della notazione, per provarla e salvarla. */
    public javafx.scene.control.ComboBox<ErNotation> notationChoice() {
        return notation;
    }

    /** Il diagramma, per impostare callback e leggere le posizioni. */
    public ErDiagramView getView() {
        return view;
    }

    /** Mostra un nuovo modello. */
    public void setModel(ErModel model) {
        search.clear();
        view.setModel(model);
    }

    /** Doppio clic su una tabella. */
    public void setOnOpenTable(Consumer<ErTable> action) {
        view.setOnOpenTable(action);
    }

    /** Nome proposto per i file esportati, senza estensione (per esempio lo schema). */
    public void setExportName(String name) {
        exportName = name == null || name.isBlank() ? "diagramma" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private void showResult(int index) {
        resultIndex = index;
        ErTable t = results.get(index);
        view.select(t.id());
        view.centerOn(t.id());
        searchInfo.setText(I18n.t("widgets.er.found", index + 1, results.size()));
    }

    private void updateZoomLabel() {
        zoomLabel.setText(Math.round(view.getZoom() * 100) + "%");
    }

    private static Button button(String text, String tooltip, Runnable action) {
        Button b = new Button(text);
        b.setTooltip(new Tooltip(tooltip));
        b.setOnAction(e -> action.run());
        return b;
    }

    private File choose(String extension, String description) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("widgets.er.exportTitle"));
        chooser.setInitialFileName(exportName + "." + extension);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(description, "*." + extension));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, getScene() == null ? null : getScene().getWindow());
        if (f != null && !f.getName().toLowerCase(java.util.Locale.ROOT).endsWith("." + extension)) {
            f = new File(f.getParentFile(), f.getName() + "." + extension);
        }
        return f;
    }

    private void exportPng() {
        File f = choose("png", I18n.t("widgets.er.pngFiles"));
        if (f == null) {
            return;
        }
        exportPngTo(f.toPath());
    }

    private void exportGraphml() {
        File f = choose("graphml", I18n.t("widgets.er.graphmlFiles"));
        if (f == null) {
            return;
        }
        ErModel model = view.getModel();
        var positions = view.getPositions();
        var sizes = view.getSizes();
        var notes = view.getNotes();
        export(f.toPath(), () -> ErExport.graphml(model, positions, sizes, notes).getBytes(StandardCharsets.UTF_8));
    }

    /** Anteprima e stampa del diagramma, su una o più pagine. */
    private void print() {
        Supplier<String> svg = view.svg();
        String header = exportName + " · " + java.time.LocalDateTime.now().format(
                java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT));
        String pageWord = I18n.t("print.page");
        deer.client.app.print.PrintDialog.show(java.util.concurrent.ForkJoinPool.commonPool(), java.util.List.of(),
                true, options -> deer.client.app.print.DiagramPages.pages(ErPdf.fromSvg(svg.get()), header, pageWord,
                        options));
    }

    private void exportPdf() {
        File f = choose("pdf", I18n.t("widgets.er.pdfFiles"));
        if (f == null) {
            return;
        }
        Supplier<String> svg = view.svg();
        // Si scrive solo dopo aver detto che cosa non si leggerà: il file di prima resta se si annulla.
        Fx.on(CompletableFuture.supplyAsync(() -> ErPdf.convert(svg.get())), pdf -> {
            if (pdf.missing().isEmpty() || Fx.confirm(I18n.t("widgets.er.exportTitle"),
                    I18n.t("widgets.er.pdfMissing", pdf.missing()))) {
                export(f.toPath(), pdf::bytes);
            }
        }, e -> Fx.error(I18n.t("widgets.er.exportError"), e));
    }

    private void exportSvg() {
        File f = choose("svg", I18n.t("widgets.er.svgFiles"));
        if (f == null) {
            return;
        }
        Supplier<String> svg = view.svg();
        export(f.toPath(), () -> svg.get().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Fotografa il diagramma e lo salva in PNG. Va chiamato sul thread JavaFX,
     * che fa la foto un pezzo alla volta; comprimerla e scriverla, che per uno
     * schema grande costa di più, si fa fuori. Il turno del file si
     * prende subito, così la chiusura dell'app aspetta anche la foto.
     */
    public void exportPngTo(Path file) {
        var photo = view.photo();
        save(file, () -> {
            PngWriter.write(photo.join(), file);
            return file;
        });
    }

    /** Il contenuto si prepara e si scrive fuori dal thread JavaFX: non deve leggere la vista. */
    private void export(Path file, Supplier<byte[]> content) {
        save(file, () -> Files.write(file, content.get()));
    }

    private void save(Path file, FileTurns.Step<Path> step) {
        Fx.on(files.run(I18n.t("widgets.er.exportTitle"), file, null, step), done -> { },
                e -> Fx.error(I18n.t("widgets.er.exportError"), e));
    }
}
